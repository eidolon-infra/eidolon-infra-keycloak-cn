# keycloak-cn 安全审查（2026 年 12 月）

审查对象：fork 时的上游 main（9ba250e，Keycloak 26.8.3）。范围是要留下的部分：密码与短信登录（cn-login）、纯短信登录（cn-phone-otp）、图形验证码、签名 Webhook 发短信、微信／钉钉／企业微信身份源。要删的部分（腾讯云和阿里云直连发信、cn-app-auth、cn-account-security、cn-own-phone、安全事件、品牌接口、注册留证）只查了引用关系，用来定删除方案。

方法：逐个文件读源码。没有构建，也没有跑测试或 E2E。涉及 Keycloak 内部行为的几条凭的是对 Keycloak 的了解，没有对照 26.8.3 的源码，下文标为“未确认”。

## 结论

没有发现能直接盗号的高危问题。验证码本身的生成、存储、一次性消费和绑定都做得对。问题集中在两处：一是能被批量猜码和刷短信，二是有几处配置能把验证码改发到别处。删掉不用的部分、按下表处理后可以用于开发环境；上线前要做完标为“遗留”的项。

## 做得对的地方

- 验证码由 SecureRandom 生成 6 位，只在服务端会话里存加盐的 SHA-256，默认 300 秒、最长 900 秒过期；比较用常量时间。
- 尝试次数在集群里原子占位，验证成功后打上已用标记，两个节点同时提交只有一个成功；发新码作废旧码。
- 验证码绑定会话和标签页、手机号，以及发码时这个号码所属的用户；验证时在行锁下重新核对归属。
- 未注册、停用、未验证和号码重复的情况返回同样的结果，不发短信，不能借此枚举账号。
- 手机号属性：用户自己能改 `phone_number` 或 `phone_number_verified`，或开了非托管属性时，认证器拒绝运行；登录要求已验证标记严格为 `true`。
- 图形验证码用 CSPRNG，一次性，绑定会话、标签页和执行步骤，发短信前一定先消费。
- 身份源：state 用 Keycloak 的会话校验（未确认），强制不信任对方邮箱、不存令牌、不导入邮箱和手机号；用户名是身份源别名加哈希，首次登录总是建新用户，不自动关联已有账号。不要加 `idp-auto-link`。微信默认要求 unionid 并交叉核对 openid；企业微信的 ID 带企业 ID 前缀。只走 HTTPS，响应限 128 KB，不跟随跳转。
- 留下的部分没有 REST 接口；日志里没有手机号、验证码和密钥。

## 发现和处理

| 编号 | 问题 | 位置 | 处理 |
|---|---|---|---|
| M1 | 可以批量猜码：每个码 5 次（最多可配 10 次），用完再要新码；跨码只受每号每小时 5 条、每天 10 条的限制，相当于每号每天 50 次。失败用 `challenge` 而不是 `failureChallenge` 返回，也不发事件，Keycloak 的防暴力破解不计数，也没有审计 | `PhoneOtp.java:812-822`、`PhoneOtpAuthenticator.java:95,214-223`、`CnLoginAuthenticator.java:74` | 遗留：每码改 3 次；按号码累计跨码失败，超过阈值暂停这个号的短信登录；失败发 `LOGIN_ERROR`。控制面短信接口加全局预算和告警 |
| M2 | 按 IP 的限额取 `getRemoteAddr()`：在入口后面没配代理头时所有人共用一个 IP，全站每小时只能发 60 条；配了代理头但没限定可信代理时 X-Forwarded-For 可伪造；IPv6 按 /128 计 | `PhoneOtpAuthenticator.java:161` | 部署配置（W2）：Keycloak 设 `proxy-headers=xforwarded` 和 `proxy-trusted-addresses`。IPv6 按 /64 计入遗留 |
| M3 | 图形验证码弱：固定的 5×7 点阵字形、5 个字符，现成的 OCR 就能识别；而它是短信费用的主要防线 | `LocalCaptchaService.java:25-26,134-221` | 遗留：只当减速带；控制面的全局短信预算兜底；上线前换更强的验证码或工作量证明 |
| L1 | 不发短信时也扣号码配额（为了防枚举），攻击者解 10 次验证码就能让一个号 24 小时用不了短信登录；没设密码的用户就登录不了 | `PhoneOtpAuthenticator.java:161,173-182` | 接受这个取舍，记入遗留：在号码配额之前加按会话、按 IP 的限额 |
| L2 | 发短信的服务商和地址可以来自领域属性，有领域管理权限的人能把所有验证码改发到自己的服务器，还带着我们的签名；发信实现和验证码生成器都经 ServiceLoader 加载，`providers/` 里多一个 JAR 就能换掉（E2E 正是这样让验证码可预测） | `CnSettings.java:47-50`、`SmsSenders.java:8-26`、`LocalCaptchaService.java:28-30` | 删减时修：只留 Webhook 发信，地址和密钥只从环境变量读，去掉发信实现的 ServiceLoader。验证码生成器的 ServiceLoader 要等 E2E 有替代办法后再去掉，记入遗留 |
| L3 | `KC_CN_ALLOW_INSECURE_HTTP=true` 对任何主机放开明文 HTTP（Webhook 和身份源都算）；Webhook 密钥没有最短长度 | `HttpTransport.java:49-56`、`WebhookSmsSender.java:15`、`CnSettings.java:53-56` | 部署配置：生产不设这个开关。遗留：只允许回环地址走明文；密钥至少 32 字节 |
| L4 | 手机号存成不带 +86 的 11 位，查找是精确匹配；唯一性只靠插件自己注册时的咨询锁，没有数据库约束。管理员、导入或接口写入 `+86…` 或重复号码时，这个号码对所有持有它的账号都登录不了（失败时拒绝，不会串号） | `PhoneOtp.java:25,397-401`、`PhoneAccounts.java:47-51`、`PhoneNumberStore.java:349-383` | 约束：以后控制面经管理接口写手机号时，一律写 11 位并先查重。控制面的短信接口已按这个格式接收 |
| L5 | 按手机号找不到用户时把原始号码当用户名交给 Keycloak，存事件时 `LOGIN_ERROR` 里就有手机号（个人信息） | `CnLoginAuthenticator.java:193` | 遗留：改成不带号码；在那之前不开登录事件存储，或者只存不含用户名的事件 |
| L6 | `CnUpdatePasswordAction` 用同样的 ID 顶替了 Keycloak 内置的修改密码动作，它的票据只配合账号安全接口用 | `CnUpdatePasswordAction.java:22-26` | 删减时修：随账号安全接口一起删 |
| U1 | 配额用 Infinispan 缓存的带期望值的 `replace`/`remove`，只有 `SingleUseObjectValueEntity` 按值比较时才对（未确认）；外置 Infinispan 或多站点时缓存可能不存在（失败时拒绝）或变成每个节点各算各的 | `PhoneOtp.java:105-117` | 遗留：在两副本的环境里实测 |
| U2 | Webhook 确认送达后验证码才生效；控制面超时或返回 5xx 时，即使短信实际发出去了，这个码也用不了 | `LoginSmsDelivery.java:53-55`、`PhoneOtpAuthenticator.java:213,224` | 控制面的约定：持久排队后尽快返回 2xx，确定发不了返回 4xx，拿不准返回 5xx |

## 账号安全接口和本人换绑的建议

cn-account-security（改密码、换绑手机、安全事件）和 cn-own-phone（本人绑定手机号）建议都删掉。理由：

- 换绑手机号、绑定手机号是控制台的账号设置，应该和认证等级、审计放在同一处。控制面已经有短信服务接口（extsvc 的 `sms`）和认证等级；由控制面发码、核码、写认证等级，再经 Keycloak 管理接口写回 `phone_number` 和 `phone_number_verified`（遵守 L4 的约束），只有一套验证码流程要审查。
- 这两组接口连带安全事件监听器（对所有领域生效，配置坏了会回滚触发它的事务）、票据存储和一个顶替内置动作的必需动作，审查和升级的负担大，而我们用不上它们的其余部分。

用邮箱或 GitHub 登录的人怎样补验手机号，按上面的办法放在控制面做，和控制台的账号设置页一起（里程碑 3）。

## 删除方案

按审查时的引用关系，删除分三类：

- 可以整块删的：阿里云和腾讯云直连发信（两者要一起删）、cn-app-auth、cn-own-phone、品牌接口、安全事件（7 个类、`SubjectSecurityState*` 和它的建表脚本）。注意 HTTP 结果分类的唯一测试经阿里云跑，要改成对 Webhook 发信测；E2E 领域默认的短信服务商是阿里云，要改成 Webhook。
- 和留下的代码交织、要改代码才能删的：cn-account-security 和它的票据存储、`CnPhoneChangeReauthAction`（`CnLoginAuthenticator` 引用了它）、注册留证 `WebRegistrationConsentClient`（织在 `PhoneOtpAuthenticator` 里）。
- 跟着删的：四个 REST 资源全删后整个 `RealmResourceProviderFactory` 服务文件、JPA 实体和事件监听器的服务文件、主题里对应的页面和文案、E2E 和 README 里对应的段落。删掉安全事件后，已有数据库里的 `cn_*` 表要手工删（我们的开发站点可以直接重建）。

## 还没做的验证

- 插件自带的 Maven 测试和浏览器 E2E 还没跑（本机没有 Java 21 和 Maven，fork 的 GitHub Actions 还没启用）。
- 删减后的代码要在 fork 的 CI 里跑通测试和 E2E，这份审查的结论才算成立。
