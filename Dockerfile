ARG PROVIDER_SOURCE=compiled
FROM --platform=$BUILDPLATFORM node:24-bookworm-slim AS node
FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21 AS compiled
# Optional package mirrors, for build sites that cannot reach Maven Central or the npm registry directly.
ARG MAVEN_MIRROR
ARG NPM_REGISTRY
WORKDIR /workspace
COPY --from=node /usr/local/ /usr/local/
RUN if [ -n "$MAVEN_MIRROR" ]; then \
      printf '<settings><mirrors><mirror><id>build-mirror</id><mirrorOf>*</mirrorOf><url>%s</url></mirror></mirrors></settings>\n' \
        "$MAVEN_MIRROR" > /usr/share/maven/conf/settings.xml; \
    fi \
    && if [ -n "$NPM_REGISTRY" ]; then npm config set --global registry "$NPM_REGISTRY"; fi
COPY pom.xml LICENSE ./
COPY spi/pom.xml spi/
COPY theme/pom.xml theme/
COPY spi/src spi/src
# The unit tests run here: a failing test fails the image build.
RUN --mount=type=cache,target=/root/.m2 mvn -pl spi -am -B -ntp verify \
    && cp spi/target/keycloak-cn-spi.jar /
WORKDIR /workspace/theme
COPY theme/package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY theme/ ./
RUN npm run typecheck
RUN --mount=type=cache,target=/root/.m2 KEYCLOAKIFY_USE_DEFAULT_MAVEN_REPO=true npm run build-keycloak-theme \
    && cp dist_keycloak/keycloak-cn-theme.jar /

FROM ${PROVIDER_SOURCE} AS providers

# Test-only CAPTCHA generator (tests/e2e): with KC_CN_TEST_CAPTCHA_HMAC_KEY a test can compute each answer.
FROM compiled AS captcha-fixture
COPY tests/e2e/captcha-provider /fixture
RUN javac --release 21 -cp /keycloak-cn-spi.jar -d /fixture/classes /fixture/FixtureCaptchaGenerator.java \
    && jar --create --file /captcha-fixture.jar -C /fixture/classes . -C /fixture META-INF

FROM quay.io/keycloak/keycloak:26.8.3@sha256:d4b6ba7b426d96b94d4b47d631d6eaa435c86a4857785491522aec92c51bc222 AS optimized
ENV LIQUIBASE_ANALYTICS_ENABLED=false
COPY --from=providers --chown=keycloak:keycloak /keycloak-cn-spi.jar /keycloak-cn-theme.jar /opt/keycloak/providers/
RUN /opt/keycloak/bin/kc.sh build --db=postgres --health-enabled=true

# --target e2e: the same image plus the test CAPTCHA generator, for end-to-end tests only.
FROM optimized AS optimized-e2e
COPY --from=captcha-fixture --chown=keycloak:keycloak /captcha-fixture.jar /opt/keycloak/providers/
RUN /opt/keycloak/bin/kc.sh build --db=postgres --health-enabled=true

FROM quay.io/keycloak/keycloak:26.8.3@sha256:d4b6ba7b426d96b94d4b47d631d6eaa435c86a4857785491522aec92c51bc222 AS e2e
ENV LIQUIBASE_ANALYTICS_ENABLED=false
COPY --from=optimized-e2e /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
CMD ["start", "--optimized"]

FROM quay.io/keycloak/keycloak:26.8.3@sha256:d4b6ba7b426d96b94d4b47d631d6eaa435c86a4857785491522aec92c51bc222
ENV LIQUIBASE_ANALYTICS_ENABLED=false
COPY --from=optimized /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
CMD ["start", "--optimized"]
