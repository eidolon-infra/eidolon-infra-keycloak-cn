#!/usr/bin/env bash
# Build the Keycloak image (Dockerfile) on a Kubernetes cluster's BuildKit, running the SPI unit tests on the way.
#
#   scripts/cluster-build.sh            build and test only
#   IMAGE=<registry>/<project>/keycloak-cn:<tag> PUSH_AUTH=<docker config.json> scripts/cluster-build.sh
#                                       also push, and print <image>@<digest>
#
# Everything about the cluster comes from the caller, nothing from this repository:
#   KUBECONFIG       a reachable cluster (kubectl)
#   BUILD_NAMESPACE  namespace for the temporary build pod
#   BUILDKIT_ADDR    buildkitd address as seen from that namespace, e.g. tcp://buildkitd.<ns>.svc:1234
#   BUILDCTL_IMAGE   image with buildctl, e.g. moby/buildkit:<version>-rootless
#   CA_CONFIGMAP     optional ConfigMap with ca.crt, trusted for the registry
#   PLATFORMS        optional, default: the architectures of the cluster's nodes
#   MAVEN_MIRROR, NPM_REGISTRY  optional package mirrors, passed as build arguments
#   TARGET           optional Dockerfile target, e.g. e2e (the image plus the test CAPTCHA generator)
# The push credentials reach the pod as a Secret and never appear on a command line. The pod and the
# Secret are deleted afterwards. The full build log, including the test results, is written to LOG.
set -euo pipefail
: "${BUILD_NAMESPACE:?}" "${BUILDKIT_ADDR:?}" "${BUILDCTL_IMAGE:?}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LOG="${LOG:-$(mktemp -t keycloak-cn-build.XXXXXX).log}"
if [[ -n "${IMAGE:-}" ]]; then [[ -r "${PUSH_AUTH:-}" ]] || { echo "IMAGE needs PUSH_AUTH" >&2; exit 2; }; fi
platforms="${PLATFORMS:-$(kubectl get nodes -o jsonpath='{range .items[*]}linux/{.status.nodeInfo.architecture}{"\n"}{end}' | sort -u | paste -sd, -)}"

ns="$BUILD_NAMESPACE" pod="keycloak-cn-build-$(date +%s)"
cleanup() {
  kubectl delete pod -n "$ns" "$pod" --ignore-not-found --wait=false >/dev/null 2>&1 || true
  kubectl delete secret -n "$ns" "$pod" --ignore-not-found >/dev/null 2>&1 || true
}
trap cleanup EXIT
auth_volume="" auth_mount="" ca_volume="" ca_mount="" docker_config=/tmp/docker
if [[ -n "${IMAGE:-}" ]]; then
  kubectl create secret generic -n "$ns" "$pod" --from-file=config.json="$PUSH_AUTH" >/dev/null
  auth_volume="{name: docker, secret: {secretName: $pod}}"
  auth_mount="{name: docker, mountPath: /docker}"
  docker_config=/docker
fi
if [[ -n "${CA_CONFIGMAP:-}" ]]; then
  ca_volume="{name: ca, configMap: {name: $CA_CONFIGMAP}}"
  ca_mount="{name: ca, mountPath: /etc/extra-ca}"
fi
kubectl apply -f - >/dev/null <<YAML
apiVersion: v1
kind: Pod
metadata: {name: $pod, namespace: $ns, labels: {app.kubernetes.io/name: keycloak-cn-build}}
spec:
  restartPolicy: Never
  automountServiceAccountToken: false
  securityContext: {runAsUser: 1000, runAsGroup: 1000}
  containers:
    - name: buildctl
      image: $BUILDCTL_IMAGE
      command: [sleep, "3600"]
      env:
        - {name: DOCKER_CONFIG, value: $docker_config}
        - {name: SSL_CERT_DIR, value: "/etc/ssl/certs:/etc/extra-ca"}
      volumeMounts: [${auth_mount:+$auth_mount}${auth_mount:+${ca_mount:+, }}${ca_mount}]
  volumes: [${auth_volume}${auth_volume:+${ca_volume:+, }}${ca_volume}]
YAML
kubectl wait -n "$ns" "pod/$pod" --for=condition=Ready --timeout=300s >/dev/null

rev="$(git -C "$ROOT" rev-parse --short=12 HEAD)"
[[ -z "$(git -C "$ROOT" status --porcelain)" ]] || rev="$rev-dirty"
echo "sending the work tree at $rev"
(cd "$ROOT" && git ls-files -z -co --exclude-standard | tar --null -T - -czf -) |
  kubectl exec -i -n "$ns" "$pod" -c buildctl -- sh -c 'mkdir -p /tmp/ctx && tar -xzf - -C /tmp/ctx'

output="type=image"
[[ -n "${IMAGE:-}" ]] && output="type=image,name=$IMAGE,push=true"
echo "building for $platforms${IMAGE:+, pushing $IMAGE}; log: $LOG"
status=0
kubectl exec -n "$ns" "$pod" -c buildctl -- buildctl --addr="$BUILDKIT_ADDR" build \
  --frontend=dockerfile.v0 --local=context=/tmp/ctx --local=dockerfile=/tmp/ctx --opt platform="$platforms" \
  ${TARGET:+--opt target="$TARGET"} \
  ${MAVEN_MIRROR:+--opt build-arg:MAVEN_MIRROR="$MAVEN_MIRROR"} ${NPM_REGISTRY:+--opt build-arg:NPM_REGISTRY="$NPM_REGISTRY"} \
  --output="$output" --metadata-file=/tmp/md.json --progress=plain > "$LOG" 2>&1 || status=$?

# Surefire's summary lines: one per test class and the module total.
grep -E 'Tests run: [0-9]+, Failures' "$LOG" | sed -E 's/^#[0-9]+ [0-9.]+ //' | tail -n 30 || true
if (( status != 0 )); then tail -n 40 "$LOG" >&2; echo "build failed (exit $status); full log: $LOG" >&2; exit "$status"; fi
if [[ -n "${IMAGE:-}" ]]; then
  digest="$(kubectl exec -n "$ns" "$pod" -c buildctl -- cat /tmp/md.json | sed -nE 's/.*"containerimage.digest": *"(sha256:[0-9a-f]{64})".*/\1/p')"
  [[ $digest == sha256:* ]] || { echo "no image digest in the build metadata" >&2; exit 1; }
  echo "pushed $IMAGE@$digest"
fi
echo "build and tests passed"
