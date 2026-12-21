# Keycloak CN

> Eidolon 维护的 fork：只留密码与短信登录、图形验证码、签名 Webhook 发短信和微信／钉钉／企业微信身份源，其余已删除，见 [安全审查](docs/security-review-2026-12.md)。

面向中国大陆部署的 Keycloak 26.8.3 扩展。提供中文登录主题、手机号短信认证、离线图形验证码，以及微信开放平台、钉钉、企业微信和飞书登录。

Keycloak CN extends Keycloak 26.8.3 with an offline Chinese login theme, mainland China phone verification, SMS delivery through a signed webhook, and identity brokering for WeChat, DingTalk, WeCom, and Feishu. Licensed under Apache-2.0.

| 功能 | 默认行为 |
| --- | --- |
| 中文白标主题 | 左侧本地 SVG，右侧登录表单。支持系统深色模式和移动端横幅 |
| 密码与短信登录 | 登录页内切换保留已填内容，无网络请求或页面刷新。短信网关需单独配置 |
| 图形验证码 | 服务端生成 PNG，默认有效 180 秒，提交后单次消费 |
| 短信验证码 | 默认有效 300 秒，最多试错 5 次，同一手机号每 60 秒可发一次 |
| 发信网关 | 签名 Webhook（只此一种，地址和密钥只从环境变量读） |
| 手机号与账号 | 手机号关联须唯一且已验证，自助注册默认关闭 |
| 第三方登录 | 微信、钉钉、企微 SPI；飞书使用 Keycloak 原生 OAuth v2 |

## Docker 本地体验

```sh
docker compose up --build -d
docker compose logs -f keycloak-cn
```

[示例 Realm 账号中心](http://localhost:8080/realms/cn-example/account/) 可用 `demo` 和 `keycloak-local-demo` 登录。[管理后台](http://localhost:8080/admin/) 使用 `admin` 和 `keycloak-local-admin`。这组公开凭据用于回环地址上的本地体验。正式部署请配置独立凭据、TLS 和公开主机名。

Compose 导入 [中文示例 Realm](examples/realm-cn-example.json)。`docker compose down` 停止服务，数据库卷默认保留，启动导入只创建尚不存在的 Realm。可通过 `DEMO_PORT` 修改本地端口。

## 独立 JAR 安装

**生产导入前务必移除 `realm-cn-example.json` 中的 `users` 示例测试账号段。** 该段会创建带有公开口令的启用账号。

1. 取本仓库 CI 产出的 SPI 和主题两个 JAR（构件 `verified-jars`）。
2. 将两个 JAR 放到 Keycloak **26.8.3** 的 `providers/`，执行 `bin/kc.sh build --db=postgres --health-enabled=true`，然后按部署参数运行 `bin/kc.sh start --optimized`（管理健康端口 `:9000/health/ready` 可直接探活）。
3. 导入示例 Realm，或选择登录主题 `keycloak-cn`，启用国际化并设置默认语言 `zh-CN`。
4. 在 **Authentication → Flows** 配置浏览器流。保留顶层 Cookie、Identity Provider Redirector 和 Forms 子流程为 `ALTERNATIVE`。在 Forms 内加入 `CN Password & SMS Login`（`cn-login`），设为 `REQUIRED`。在 Bindings 将该流程绑定为 Browser Flow。
5. 如需独立图形验证码，将 `CN Offline CAPTCHA` 放在要保护的步骤之前，两者设为 `REQUIRED`。自定义 CSP 时，在 `img-src` 中允许 `data:`。

Eidolon 不用上游发布的镜像：用按摘要钉住的官方 Keycloak 镜像加这两个 JAR 构建（见 `Dockerfile`）。本仓库的 CI 只构建、测试，不推送镜像，也不发版；开发环境的镜像由集群里的 BuildKit 构建、推到开发环境的镜像仓库，部署只按摘要引用。

## 密码登录的账号标识

示例账号可用已验证手机号 `13900001001` 和同一密码登录。密码、账号锁定和条件式通行密钥（Passkeys）由 Keycloak 处理。要求已识别用户重新确认密码时，页面只显示密码表单。

| `loginIdentifierMode` | 关闭 Login with email | 打开 Login with email |
| --- | --- | --- |
| `all`（默认） | 用户名、已验证手机号 | 用户名、已验证手机号、邮箱 |
| `phone` | 已验证手机号 | 已验证手机号、邮箱 |

在 `cn-login` 的执行配置设置 `loginIdentifierMode`，也可设置 Realm 属性 `cn_login_identifier_mode` 或环境变量 `KC_CN_LOGIN_IDENTIFIER_MODE`，前者优先。邮箱开关位于 **Realm settings → Login → Login with email**。手机号必须唯一且已验证。在 `all` 模式下，未匹配的数字输入仍可作为已有用户名登录。

纯短信流程可单独启用 `CN Phone SMS Login`（`cn-phone-otp`）。已有的双 `ALTERNATIVE` 流程也可继续使用内置 `Username Password Form` 和 `CN Phone SMS Login`，其页签通过服务端切换执行步骤。两种短信入口共享下列配置。

## 短信和手机号

普通参数依次读取认证器执行配置、Realm 属性和环境变量。下表的 Realm 属性转成大写并加 `KC_` 即为对应环境变量。短信的发送地址和共享密钥只从环境变量 `KC_CN_SMS_ENDPOINT`、`KC_CN_SMS_WEBHOOK_SECRET` 读：有 Realm 管理权限的人改不了验证码发往哪里（见 [安全审查](docs/security-review-2026-12.md) L2）。没设 `KC_CN_SMS_ENDPOINT` 时不发短信。

| 认证器配置 | Realm 属性 | 默认值或用途 |
| --- | --- | --- |
| `captchaTtlSeconds` | `cn_sms_captcha_ttl_seconds` | 180 秒 |
| `otpTtlSeconds` | `cn_sms_otp_ttl_seconds` | 300 秒 |
| `maxAttempts` | `cn_sms_max_attempts` | 5 次 |
| `sendCooldownSeconds` | `cn_sms_send_cooldown_seconds` | 60 秒，Realm 内按手机号共享 |
| `maxSendsPerPhoneHour` | `cn_sms_max_sends_per_phone_hour` | 同一手机号滚动 1 小时最多 5 次（1–100） |
| `maxSendsPerPhoneDay` | `cn_sms_max_sends_per_phone_day` | 同一手机号滚动 24 小时最多 10 次（1–200） |
| `maxSendsPerIp` | `cn_sms_max_sends_per_ip` | 同一来源 IP 窗口内统一上限（默认 60 次，上限 10000），全发送入口共享 |
| `ipWindowSeconds` | `cn_sms_ip_window_seconds` | 3600 秒，全发送入口统一默认窗口 |
| `maxSendsPerIpDay` | `cn_sms_max_sends_per_ip_day` | 同一来源 IP 滚动/分桶 24 小时上限，默认不低于 200 次（上限 50000，超过 64 时为 O(1) 原子分桶滑动窗口；合并后的来源分桶 `retryAfterSeconds` 为按桶上限时间戳计算的估算值），适配校园 NAT 出口 |
| `phoneAttribute` | `cn_sms_phone_attribute` | `phone_number` |
| `allowRegistration` | `cn_sms_allow_registration` | `false` |

将已绑定号码存为 11 位 ASCII 数字，例如 `13900001001`，登录输入也接受 `+86`。手机号和 `phone_number_verified` 在 User Profile 中应仅允许管理员编辑。扩展会拒绝使用允许用户自行修改这两个属性的 User Profile 配置。接入外部目录或 IdP Mapper 时也应维护属性写入权限和号码唯一性。

已有账号必须启用且 `phone_number_verified=true`，发码与登录时分别检查。未验证号码需由可信管理员确认（Eidolon 由控制面经管理接口写入）。匿名端对符合条件及被拒发的号码使用相同提示、冷却与错码反馈。后台确认网关接收后才放行有效验证码。来源 IP 使用 Keycloak 连接地址，反向代理部署应正确配置受信代理，否则多个访问者可能共用代理的配额。

启用 `allowRegistration` 后，用户可以在密码登录页底部点击“使用短信验证码注册”，直接切到短信页签。未注册用户勾选建号确认并通过短信验证后，系统创建随机用户名并写入 `phone_number_verified=true`。如需引导新用户设置密码，在 Realm 的 **Authentication → Required actions** 中启用 **Update Password** 并设为默认动作；用户将在首次登录完成前设置密码。补充资料、服务条款等原生 Required Actions 同样适用。

### 签名 Webhook

用环境变量 `KC_CN_SMS_ENDPOINT` 设接收地址，`KC_CN_SMS_WEBHOOK_SECRET` 设共享密钥。接收端收到 `POST application/json`，字段为 `requestId`、Unix 秒整数 `timestamp`、`phone`（不带 `+86` 的 11 位号码）、字符串 `code`、`scene`（只有浏览器登录 `login`）及整数 `ttlSeconds`。Eidolon 的接收端是控制面的 `/internal/sms/v1/keycloak`。

| 请求头 | 值 |
| --- | --- |
| `X-Keycloak-CN-Timestamp` | 与 JSON 一致的 Unix 秒 |
| `X-Keycloak-CN-Request-Id` | 与 JSON 一致的请求 ID |
| `X-Keycloak-CN-Signature` | `sha256=<小写十六进制>` |

使用 UTF-8 密钥对 `timestamp + "." + requestId + "." + 原始 HTTP body` 执行 HMAC-SHA256。接收端应比对签名、校验请求时间窗口，按请求 ID 去重，并在可靠接收后返回 2xx。扩展的短信和三个自定义身份源端点默认要求 HTTPS。仅在隔离测试中显式设置 `KC_CN_ALLOW_INSECURE_HTTP=true` 才允许明文 HTTP。生产环境应关闭请求体和身份凭据日志。

## 国内身份源

在 **Identity Providers** 添加对应类型。在平台登记回调地址 `https://<keycloak-host>/realms/<realm>/broker/<alias>/endpoint`，保留部署的路径前缀。使用 Keycloak First Broker Login 流程处理账号关联和本地身份核验。三个扩展在运行时固定 `trustEmail=false`。可在配置中覆盖 `authorizationUrl`、`tokenUrl`、`userInfoUrl`。

| 提供方 | 类型与必填配置 | 身份键 |
| --- | --- | --- |
| 微信开放平台 | `wechat`，网站应用 AppID 与 AppSecret，启用网站扫码 | 默认强制 `unionid`。设置 `requireUnionId=false` 可退回应用范围的 `openid` |
| 钉钉 | `dingtalk`，Client ID、Client Secret，启用 OAuth 与用户资料权限 | 默认 `unionId`。设置 `idClaim=openId` 可使用应用范围的 `openId` |
| 企业微信 | `wecom`，CorpID 填 `clientId`，应用 Secret 填 `clientSecret`，另填 `agentId` | 默认 `corpId:userid`。支持成员 `open_userid`，默认拒绝外部身份 |
| 飞书 | 原生 `oauth2`，使用 [配置模板](examples/idp/feishu-oauth2.json) 并填应用凭据 | `data.open_id` |

企微 `mode=web_qr` 使用企业应用扫码，`mode=oauth2` 使用网页授权并默认请求 `snsapi_base`。按企业微信后台要求配置可信域名、应用可见范围和出口 IP。企业应用 `access_token` 按配置在进程内缓存，到期前 120 秒刷新，返回 `40014` 或 `42001` 时重取并重试一次。飞书模板使用官方 v3 Token 端点 `https://accounts.feishu.cn/oauth/v3/token`，由 Keycloak 原生 `client_secret_post` 发送表单编码请求，再从用户资料读取 `data.open_id`。 [飞书 OAuth 文档](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/get-user-access-token-v3)

## 白标和零公网外联

登录主题使用 Keycloakify 11.16.4、React、TypeScript、Vite、Tailwind CSS 和 shadcn/ui（Radix）。共享布局采用 shadcn/ui 的 `new-york`、`neutral` 和 `login-02`。桌面左图右表，低于 `lg`（64rem）时品牌区收为顶部横幅。主题维护密码登录、短信登录、本地图形验证码和钱包页面，其余登录页复用 Keycloakify 的 `DefaultPage`。所有页面共享 `Template.tsx` 和语言选择器。

主题资源和图形验证码从本地加载，中文使用操作系统字体。镜像设置 `LIQUIBASE_ANALYTICS_ENABLED=false`。示例 Realm 默认未配置短信网关和第三方身份源。启用这些功能后，运行流量由配置决定。E2E 从空库启动前捕获 Keycloak 命名空间内的 DNS，并记录浏览器请求，短信和身份源使用沙盒 Mock。首次构建和测试安装需要拉取各自的依赖。

## 构建、测试与上游升级

```sh
docker run --rm -v "$PWD:/workspace" -v keycloak-cn-m2:/root/.m2 -w /workspace \
  maven:3.9-eclipse-temurin-21 mvn clean test package
# 本机需 Node 24、JDK 和 Maven
(cd theme && npm ci && npm run typecheck && npm run build-keycloak-theme)
mkdir -p verified
cp spi/target/keycloak-cn-spi.jar theme/dist_keycloak/keycloak-cn-theme.jar verified/
python3 tests/e2e/verify-providers.py verified LICENSE
docker build --build-arg PROVIDER_SOURCE=verified --build-context verified=./verified -t keycloak-cn:test .
E2E_VERIFIED_DIR="$PWD/verified" tests/e2e/run-e2e.sh
```

也可单独执行 `docker build -t keycloak-cn:test .`，由构建容器从源码生成两个 JAR。

`docker build` 本身就会跑 SPI 的单元测试（`mvn verify`）和主题的类型检查。没有本机 Docker 时，`scripts/cluster-build.sh` 在 Kubernetes 集群的 BuildKit 里构建：建一个临时 Pod 跑 `buildctl`，打印测试结果，给了 `IMAGE` 和推送凭据时推送并打印 `<镜像>@<摘要>`。集群、BuildKit 地址和镜像源都由调用方用环境变量给，见脚本开头。`TARGET=e2e` 构建正式镜像加测试用的图形验证码生成器（`KC_CN_TEST_CAPTCHA_HMAC_KEY`），只用于端到端测试。

发行 SPI 使用 `SecureRandom` 生成图形码，仅提供标准 Java `CaptchaCodeGenerator` 扩展接口。E2E 启动未挂载插件的原始镜像验证随机模式，再把独立编译的测试 JAR 只读挂载到临时容器。测试 JAR 使用沙盒临时密钥，脚本退出时自动删除。

E2E 使用 Docker、Node 24、Python 3 和 Playwright Chromium。macOS 优先使用已安装的 Chrome。Linux 可通过 `E2E_BROWSER_EXECUTABLE` 复用 Chrome，或由脚本将 Chromium 下载到临时目录。沙盒在退出时自动清理，截图保存在 `/tmp/keycloak-cn-e2e-shots/`。

1. 阅读 [Keycloak Release](https://github.com/keycloak/keycloak/releases) 与 [升级指南](https://www.keycloak.org/docs/latest/upgrading/index.html)。
2. 同步修改父 POM 的 `keycloak.version`、Dockerfile 中的 Keycloak 镜像标签，以及根 POM、两个模块的父版本和主题的 npm 版本。
   对照新版本原生登录页面和 `authChecker.js`，复核钱包轮询和 `DefaultPage` 的邮箱验证流程。
3. 备份数据库和 Realm 配置。在隔离环境完整重跑 Maven、容器和浏览器 E2E，再验证数据库升级与回滚。
4. 推送已审查的 `v*-cn.*` 标签。发布流水线先运行与 CI 相同的完整验收。双架构镜像和 Release 附件使用本次验收上传的同一对 JAR。

许可证见 [Apache-2.0](LICENSE)。
