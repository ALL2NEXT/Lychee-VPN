# Lychee VPN 账户认证

## 原认证链路

此前登录验证邮箱及密码，然后把设备记录绑定到账户。同步、订阅、会员、通知、资料、流量及安全上报各自从查询参数或正文读取 Device ID，并通过设备表确定用户。身份验证缺少服务端签发的凭据、设备私钥证明和独立撤销机制。注册入口在缺少邮箱和密码时也会执行设备同步。加密传输能验证报文完整性与新鲜性，任何持有服务端公钥的发起方都能建立这层加密。

仓库第 31 版用户库已预建会话和刷新历史表，并有封禁及密码更改触发器。本次启用这些表及触发器，引入第 32 版数据库结构。

## 认证与授权

- 注册和登录先取得与用途、邮箱及 Device ID 绑定的 180 秒单次挑战。Android 在 Keystore 生成 ECDSA P-256 密钥并签署挑战和请求。服务端原子消费挑战。密码验证、设备绑定、注册码消耗、邮箱确认和会话签发由对应事务和条件写入保证一致性。
- Access Token 和 Refresh Token 各含 32 字节随机值，使用无填充 base64url。服务端保存 SHA-256 哈希和会话有效期。设备记录关联公钥 JWK、RFC 7638 指纹和绑定时间。设备换绑或更换密钥会撤销旧会话。
- 认证中间件从 D1 主库或 SQLite 获取会话，在同一事务检查状态并消费签名标识。业务从已认证上下文取得 userId、UID、Device ID 和会话 ID。设备标识用于记录和风控。账户、设备封禁即时撤销会话，身份分类、VIP 有效期及分组权限继续按服务端状态计算。解除封禁后重新登录。
- 刷新时原子替换两类凭据，并记录旧 Refresh Token 的哈希。相同证明的重复报文只拒绝该请求。旧 Refresh Token 附带新有效证明时撤销整个会话族，写入审计，并在邮件已配置且邮箱已验证时发送安全提醒。
- Android 优先请求可用的 StrongBox，再使用设备的 Android Keystore 实现。私钥不可导出。凭据由 Keystore AES-GCM 加密并存入无备份目录，限定到对应后台地址。刷新在进程内串行执行并在发送前清除磁盘中的旧凭据。遭遇不确定的刷新结果时要求重新输入密码。
- 管理员继续使用独立的 Bearer 凭据。用户和设备页可查有效会话、登录与最近活动时间、到期时间、密钥绑定及异常记录，并可强制单台或全部设备下线。用户总表展示邮箱验证、有效会话、失败及重用的统计。

设备证明采用 RFC 9449 的 ES256 JWS 和 RFC 7638 的公钥指纹。刷新按 RFC 9700 的轮换方式实现。Lychee 对同一证明增加查询字符串和原始正文哈希。 [RFC 9449](https://www.rfc-editor.org/rfc/rfc9449.html) · [RFC 7638](https://www.rfc-editor.org/rfc/rfc7638.html) · [RFC 9700](https://www.rfc-editor.org/rfc/rfc9700.html)

### 加密传输和签名

`secure-transport-v1` 保留 HTTPS、RSA-OAEP、双向独立 AES-256-GCM 密钥、完整性校验和数据包防重放。加密 JSON 增加可选字段 `authorization` 和 `dpop`。服务端从通过 AEAD 校验的内层 JSON 还原认证头。已有配置若设置了 `CLIENT_TRANSPORT_PRIVATE_KEY`，直接请求客户端业务路径会返回 426。生产部署沿用 HTTPS 和传输密钥。

| 证明 | 规则 |
| --- | --- |
| JWS 头 | `typ=dpop+jwt`、`alg=ES256`、仅含公有坐标的 P-256 `jwk` |
| `htm`、`htu` | 大写方法、还原后的 URI。URI 去除查询和片段 |
| `iat`、`jti` | UTC Unix 秒和唯一随机标识。接受过去 120 秒及未来 30 秒，标识按密钥指纹去重 |
| `qsh`、`bht` | 分别为含前导问号的原始查询字符串和原始正文的 SHA-256。无对应内容时取空输入的哈希 |
| `ath` | Access Token 或 Refresh Token 的 SHA-256。登录和注册省略 |
| `nonce` | 登录和注册使用的一次性挑战。其他请求省略 |

哈希使用无填充 base64url，ES256 签名使用 JWS 的 64 字节格式。业务请求携带 `Authorization: DPoP <accessToken>` 和 `DPoP: <proof>`。刷新请求把 Refresh Token 放入 JSON 正文，并携带 `DPoP` 证明。Linux 反向代理保留 Host 并正确设置 HTTPS 协议信息。

### 密码、限流和邮件

新密码按 NFC 处理，长度为 15～128 个 Unicode 字符。校验服务名、邮箱、常见口令和泄露口令。内置离线列表含从 NCSC 常见泄露口令中筛出的 329 个符合长度限制的去重哈希前缀。旧密码成功登录时升级，不要求首次登录前更换。 [NIST SP 800-63B-4](https://pages.nist.gov/800-63-4/sp800-63b.html) · [OWASP Password Storage](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html) · [NCSC 数据说明](https://www.ncsc.gov.uk/news/most-hacked-passwords-revealed-as-uk-cyber-survey-exposes-gaps-in-online-security) · [数据镜像固定修订](https://github.com/david-palma/wordlists/blob/a0f6ccde665b0f42d68441f6da90b6b45b47e82b/common-passwords/100k-most-used-passwords-NCSC.txt)

Worker 的 `node:crypto` 尚未提供 Argon2id。两端统一用原生 `node:crypto.pbkdf2` 执行 PBKDF2-HMAC-SHA256 600,000 次，每条哈希使用 16 字节随机盐。可验证原 100,000 次哈希。未知邮箱也执行密码派生。生产 Worker 上线前应验证 CPU 配额和实际峰值负载。 [Workers Node.js crypto](https://developers.cloudflare.com/workers/runtime-apis/nodejs/crypto/) · [Workers CPU 限制](https://developers.cloudflare.com/workers/platform/limits/)

验证码为 8 位数字、10 分钟有效，存储为 HMAC-SHA256。注册与重置发码端点统一返回 202，随后在后台判断邮箱资格并调用邮件适配器。旧账户可在密码登录后验证邮箱，随后使用邮箱恢复密码。挑战、登录、注册、发码、验码与密码操作分别按全局、IP、邮箱及可用设备标识限流，IPv6 按 /64 合并。 [OWASP Forgot Password](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html)

## API

路径为解密还原后的客户端路径。认证响应使用 `Cache-Control: no-store`。表中注册和登录的设备资料可包括 `brand`、`model`、`androidVersion`、`androidSdk` 和 `appVersion`。

| 方法与路径 | 身份及输入 | 成功响应 |
| --- | --- | --- |
| POST `/api/auth/challenge` | 匿名。 `email`、`deviceId`、`purpose`（`login` 或 `register`） | 200，`challenge`、`expiresIn` |
| POST `/api/account/login` | 设备签名。 `email`、`password`、`deviceId`、`challenge` | 200，账户和会话凭据 |
| POST `/api/account/register` | 设备签名。登录字段加 `emailCode`，按配置提供 `registrationCode` | 200，账户和会话凭据 |
| POST `/api/auth/refresh` | 设备签名。 `refreshToken` | 200，同一会话的轮换凭据 |
| GET `/api/auth/sessions` | Access Token 和设备签名 | 200，`sessions`、`emailVerified` |
| POST `/api/auth/logout` | 当前会话 | 200，当前会话已撤销 |
| POST `/api/auth/logout-all` | 当前会话 | 200，全部设备会话已撤销 |
| DELETE `/api/auth/sessions/{id}` | 当前会话，目标限同一用户 | 200，幂等撤销 |
| POST `/api/auth/email/send-code` | 匿名。 `email`、`purpose`（`register` 或 `reset`）、可选 `deviceId` | 202，`accepted: true` |
| POST `/api/auth/email/verification-code` | 当前会话 | 202，受理账户邮箱验证请求 |
| POST `/api/auth/email/verify` | 当前会话。 `code` | 200，邮箱验证完成 |
| POST `/api/auth/password/reset` | 匿名。 `email`、`code`、`newPassword`、可选 `deviceId` | 200，原会话已撤销 |
| POST `/api/auth/password/change` | 当前会话。 `currentPassword`、`newPassword` | 200，原会话已撤销 |

凭据响应包含 `tokenType: "DPoP"`、`sessionId`、`accessToken`、`refreshToken`、`accessExpiresAt`、`refreshExpiresAt` 和 `absoluteExpiresAt`。时间使用 UTC ISO 8601。注册和登录另外返回含 `emailVerified` 的 `account`。无效凭据或签名返回 401。权限不足返回 403。限流返回 429 和 `Retry-After`。邮件配置缺失时返回 503。

| 原业务路径 | 变化 |
| --- | --- |
| GET `/api/client`、GET `/api/subscription/{id}` | 会话提供身份、会员与版本权限。旧 `deviceId` 查询参数只作为兼容输入被忽略 |
| GET `/api/client/notifications`、POST `/api/client/notifications/{id}/read`、POST `/api/client/notifications/read-all` | 通知及已读状态按会话账户处理 |
| POST `/api/account/sync` | 正文只需设备资料，响应包含账户及流量 |
| PATCH `/api/account/profile`、POST `/api/account/delete` | 分别提交 `nickname` 或当前 `password`。会话确定操作目标 |
| POST `/api/account/activate-vip` | `code` 用于当前账户 |
| POST `/api/account/report`、POST `/api/account/security-report` | 保留流量字段及业务 `sessionId`、上报 `codes`，归属来自会话 |
| GET `/api/app/update`、GET `/api/app/proxy-packages` | 继续公开，以便获取应用更新及代理包名单 |

以下管理路径位于 `/<ADMIN_PATH>/api` 下，使用原管理员认证。

| 方法与路径 | 操作 |
| --- | --- |
| GET `/auth/summary` | 账户、邮箱验证、有效会话与近 24 小时认证统计 |
| GET `/users/{uid}/auth` | 账户验证、会话、设备绑定和近期认证事件 |
| DELETE `/users/{uid}/auth` | 撤销账户全部会话 |
| DELETE `/users/{uid}/auth/sessions/{id}` | 撤销账户单一会话 |
| GET `/devices/{id}/auth`、DELETE `/devices/{id}/auth` | 查阅设备密钥和会话，或强制该设备下线 |

## 数据迁移与环境

第 32 版迁移追加设备密钥、单次挑战、签名防重放、已验证邮箱、验证码和认证审计。已有 `user_sessions_mb`、`user_session_refresh_history_mb` 和 `api_rate_limits_mb` 继续使用。迁移只撤销无设备绑定的旧会话，保留业务数据。两种入口均运行同一迁移，SQLite 批处理使用 `BEGIN IMMEDIATE`。每日清理过期认证数据，已失效会话和轮换历史保留 30 天，审计保留 90 天。 [v32 SQL](../migrations/users/0032_account_authentication.sql) · [D1 批处理与一致性](https://developers.cloudflare.com/d1/worker-api/d1-database/)

| 环境配置 | 默认值或意义 |
| --- | --- |
| `AUTH_ACCESS_TTL_SECONDS` | 900，Access Token 期限 |
| `AUTH_REFRESH_IDLE_SECONDS` | 2592000，Refresh Token 空闲期限 |
| `AUTH_SESSION_TTL_SECONDS` | 7776000，会话绝对期限 |
| `AUTH_MAX_DEVICES` | 5，单账户有效设备会话数 |
| `AUTH_MAIL_ENDPOINT`、`AUTH_MAIL_FROM`、`AUTH_MAIL_TOKEN` | Resend 兼容 HTTPS 邮件适配器、已验证发件人及邮件服务密钥 |
| `AUTH_EMAIL_CODE_SECRET` | 独立生成的 32 字节随机秘密，使用无填充 base64url。轮换后旧验证码随即失效 |

邮件适配器发送 `from`、`to`、`subject` 和 `text`。Resend 服务可使用其官方发信地址。 [Resend 发信 API](https://resend.com/docs/api-reference/emails/send-email)

## 上线、恢复及回滚

1. 在隔离环境复制脱敏数据并演练 v32 迁移。核对账户、设备、会员、流量、通知及封禁。验证 HTTPS、生产传输密钥、正确的反向代理地址、邮件配置、Worker CPU 配额和预期请求峰值。
2. 备份生产库，通知用户升级窗口，以配套后端和 Android 3.0.0 完成灰度试用。切换时统一关闭旧的 Device ID 认证路径。历史下载地址只用于下载。旧后端入口一并退出公开服务。
3. 获得发布授权后核对签名、目标仓库、`versionCode=30`、`versionName=3.0.0`、正式 Tag、Release、下载地址及后端 `latestAppVersion`。用户保留账户和权益，使用原邮箱、密码重新登录。
4. 同一设备丢失密钥时用原账号密码重绑。新设备用原账号登录。设备数达到上限时可从其他已登录设备撤销旧会话，或用已验证邮箱重置密码撤销全部会话。原邮箱未验证且忘记密码的历史账户需人工身份核验。
5. 优先回退至支持 v32 和同一认证协议的后端，或暂时关闭账户业务并保留公开更新入口。旧后端会拒绝更新后的 schema。涉及数据恢复时，先保留事发副本，核对备份后的新增业务写入。恢复时作废所有导入的会话、挑战及验证码，并要求重新登录。

## 限制

设备签名证明私钥持有权。设备标识来自客户端，仍需与真正的硬件远程证明区分。应用进程或操作系统被控制时，进程内明文及可调用的签名能力可能受影响。撤销阻止后续后台访问，已完成当前授权检查的请求和已下载的 VPN 节点凭据受原数据面生命周期约束。

详细入站日志剔除认证头和认证接口的正文。生产代理、历史日志及邮件服务各自有独立的访问和保留策略。发布前仍需验证目标 Worker 的实际 CPU、邮件投递和生产数据面的表现。

## 验证记录

| 范围 | 本地结果 |
| --- | --- |
| Worker 主配置 | `npm test` 通过，90 项，包含 Miniflare D1、安全回归、原业务回归和三个 C++/WebCrypto 互通用例 |
| Worker 分层配置 | `npm run build:tiered` 构建成功，使用 Wrangler dry-run |
| Linux 后端 | `npm run linux:test` 构建成功，Linux HTTP 入口与 SQLite 迁移及会话轮换集成测试通过。运行宿主为 Windows Node.js 24.15 |
| Android 构建和静态检查 | `:architectureCheck`、`:architectureCheckTest`、`:app:check`、Debug 和 Release APK 构建通过。229 项 JVM 测试通过 |
| Android Keystore | API 36.1 本地模拟器指定 x86_64 测试进程，两个仪器测试通过。覆盖非导出设备密钥、ES256 签名和 AES-GCM 凭据持久化 |
| APK | `android/app/build/outputs/apk/release/lychee-vpn.apk` 已在本地生成。APK 签名验证通过，版本为 3.0.0 / 30 |

本机 Node.js 24.15 上分别测量五次 600,000 次 PBKDF2，耗时 217～261 毫秒。模拟器的 ARM 翻译进程在系统动态链接器中崩溃，Keystore 仪器测试改由 x86_64 进程完成。ARM64 实机 VPN 拨测、原生 Linux 主机和生产 Worker 的负载与邮件投递属于后续环境验证。

## 修改文件清单

以下路径相对于仓库根目录。

```text
CHANGELOG.md
android/app/src/androidTest/java/io/github/all2next/vpn/core/network/auth/AndroidKeystoreAuthTest.kt
android/app/src/main/java/io/github/all2next/vpn/app/composition/ClientViewModel.kt
android/app/src/main/java/io/github/all2next/vpn/app/navigation/AppNavigation.kt
android/app/src/main/java/io/github/all2next/vpn/app/navigation/settings/AccountSettingsScreen.kt
android/app/src/main/java/io/github/all2next/vpn/core/network/NetworkClient.kt
android/app/src/main/java/io/github/all2next/vpn/core/network/auth/BackendAuthInterceptor.kt
android/app/src/main/java/io/github/all2next/vpn/core/network/auth/BackendSessions.kt
android/app/src/main/java/io/github/all2next/vpn/core/network/auth/DeviceSigningKey.kt
android/app/src/main/java/io/github/all2next/vpn/core/network/auth/SessionStorage.kt
android/app/src/main/java/io/github/all2next/vpn/core/network/transport/BackendTransportInterceptor.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/api/AccountAccess.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/api/AccountInfo.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/api/AccountSession.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/api/AccountSessionDevice.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/application/AccountSessionCoordinator.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/data/AccountApi.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/data/AccountManager.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/data/AccountPreferences.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/data/model/AccountApiModels.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/ui/AccountSecurityContent.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/ui/AccountSettingsContent.kt
android/app/src/main/java/io/github/all2next/vpn/modules/account/ui/StartupAccountScreen.kt
android/app/src/main/java/io/github/all2next/vpn/modules/connection/traffic/TrafficReportRemote.kt
android/app/src/main/java/io/github/all2next/vpn/modules/notification/data/NotificationApi.kt
android/app/src/main/java/io/github/all2next/vpn/modules/notification/data/NotificationRemote.kt
android/app/src/main/java/io/github/all2next/vpn/modules/security/data/SecurityReporting.kt
android/app/src/main/java/io/github/all2next/vpn/modules/subscription/SubscriptionApi.kt
android/app/src/main/java/io/github/all2next/vpn/modules/subscription/SubscriptionParser.kt
android/app/src/main/java/io/github/all2next/vpn/modules/subscription/SubscriptionRequests.kt
android/app/src/main/java/io/github/all2next/vpn/modules/subscription/application/SubscriptionRefresh.kt
android/app/src/main/java/io/github/all2next/vpn/modules/subscription/official/SubscriptionDataLoader.kt
android/app/src/test/java/io/github/all2next/vpn/core/network/auth/BackendSessionsTest.kt
android/app/src/test/java/io/github/all2next/vpn/core/network/transport/BackendTransportInterceptorTest.kt
android/app/src/test/java/io/github/all2next/vpn/modules/account/data/AccountManagerTest.kt
android/app/src/test/java/io/github/all2next/vpn/modules/subscription/SubscriptionRequestsTest.kt
android/docs/encrypted-transport.md
android/docs/network-architecture.md
android/version.properties
backend/admin-ui/core/network/admin-api.client.js
backend/admin-ui/modules/account/user-management.client.js
backend/admin-ui/modules/account/users.css
backend/admin-ui/modules/account/users.html
backend/admin-ui/modules/device/device-management.client.js
backend/admin-ui/modules/system-log/system-logs.client.js
backend/admin-ui/shared/components/auth-sessions.client.js
backend/docs/account-authentication.md
backend/docs/architecture.md
backend/docs/module-boundaries.md
backend/migrations/users/0032_account_authentication.sql
backend/package.json
backend/server/app/account-router.ts
backend/server/app/admin-router.ts
backend/server/app/bootstrap.ts
backend/server/app/client-configuration.ts
backend/server/app/router.ts
backend/server/entry/linux/server.ts
backend/server/entry/worker/storage.ts
backend/server/infrastructure/http/client-paths.ts
backend/server/infrastructure/http/responses.ts
backend/server/infrastructure/runtime/env.ts
backend/server/infrastructure/runtime/observability.ts
backend/server/infrastructure/storage/auth-schema.ts
backend/server/infrastructure/storage/user-schema.ts
backend/server/infrastructure/transport/client-transport.ts
backend/server/middleware/observe-request.ts
backend/server/modules/account/application/account.service.ts
backend/server/modules/account/application/password.service.ts
backend/server/modules/account/domain/account.domain.ts
backend/server/modules/account/domain/breached-password-hashes.ts
backend/server/modules/account/domain/password-blocklist.ts
backend/server/modules/account/index.ts
backend/server/modules/account/repository/account-admin.repository.ts
backend/server/modules/account/repository/account.repository.ts
backend/server/modules/account/repository/account.rows.ts
backend/server/modules/account/routes.ts
backend/server/modules/account/routes/account.routes.ts
backend/server/modules/account/types/account.types.ts
backend/server/modules/auth/admin-session.service.ts
backend/server/modules/auth/admin.routes.ts
backend/server/modules/auth/auth-crypto.ts
backend/server/modules/auth/client.routes.ts
backend/server/modules/auth/email.ts
backend/server/modules/auth/enrollment.repository.ts
backend/server/modules/auth/enrollment.ts
backend/server/modules/auth/index.ts
backend/server/modules/auth/maintenance.ts
backend/server/modules/auth/rate-limit.ts
backend/server/modules/auth/recovery.service.ts
backend/server/modules/auth/routes.ts
backend/server/modules/auth/session.repository.ts
backend/server/modules/auth/session.service.ts
backend/server/modules/device/device.repository.ts
backend/server/modules/device/device.service.ts
backend/server/modules/device/index.ts
backend/server/modules/membership/membership.client.routes.ts
backend/server/modules/membership/membership.repository.ts
backend/server/modules/membership/membership.service.ts
backend/server/modules/notification/notification.client.routes.ts
backend/server/modules/notification/notification.service.ts
backend/server/modules/registration/application/registration.service.ts
backend/server/modules/registration/repository/registration.repository.ts
backend/server/modules/registration/routes/registration.client.routes.ts
backend/server/modules/security/application/security.service.ts
backend/server/modules/security/domain/security.domain.ts
backend/server/modules/security/index.ts
backend/server/modules/security/routes/security.client.routes.ts
backend/server/modules/subscription/application/subscription-client.service.ts
backend/server/modules/subscription/routes/client.routes.ts
backend/server/modules/system-log/system-log.repository.ts
backend/server/modules/traffic/traffic.routes.ts
backend/server/modules/traffic/traffic.service.ts
backend/server/shared/client-auth.ts
backend/server/shared/observability.ts
backend/tests/account-auth.test.mjs
backend/tests/auth-migration.test.mjs
backend/tests/client-subscriptions.test.mjs
backend/tests/client-transport.test.mjs
backend/tests/domain.test.mjs
backend/tests/helpers/auth-migration.mjs
backend/tests/helpers/auth.mjs
backend/tests/ip-relations.test.mjs
backend/tests/no-guest-access.test.mjs
backend/tests/runtime/linux-auth.mjs
backend/tests/worker.test.mjs
backend/wrangler.jsonc
docs/architecture.md
```
