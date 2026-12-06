# 客户端登录会话

Android 通过邮箱和密码登录或注册。UID 表示公开账号身份，Device ID 用于设备识别、绑定和风控。服务端从经过校验的会话取得受保护请求的用户和设备，路由参数、查询参数和正文中的身份字段不参与鉴权。Lychee Admin 继续使用独立的 `ADMIN_TOKEN`。

## 接口

| 方法和路径 | 凭证 | 请求正文 |
| --- | --- | --- |
| `POST /api/account/login` | 邮箱和密码 | `deviceId`、`email`、`password`，可附设备资料 |
| `POST /api/account/register` | 邮箱和密码 | 同登录，按后台设置提供 `registrationCode` |
| `POST /api/account/refresh` | Refresh Token | `refreshToken` |
| `POST /api/account/logout` | Access Token | 无 |
| `POST /api/account/sync` | Access Token | 设备资料 `brand`、`model`、`androidVersion`、`androidSdk`、`appVersion` |
| `POST /api/account/devices` | Access Token | 无 |
| `PATCH /api/account/profile` | Access Token | `nickname` |
| `POST /api/account/delete` | Access Token 和当前账户密码 | `password` |
| `POST /api/account/activate-vip` | Access Token | `code` |
| `POST /api/account/report` | Access Token | 流量统计字段，`sessionId` 是 VPN 用量记录的幂等键 |
| `POST /api/account/security-report` | Access Token | `codes` |
| `GET /api/client`、`GET /api/subscription/<id>` | Access Token | 无 |
| `GET /api/client/notifications`、`POST /api/client/notifications/<id>/read`、`POST /api/client/notifications/read-all` | Access Token | 无 |
| `GET /api/app/registration` | 公开 | 无，返回 `registrationEnabled` 和 `requireAdminRegistrationCode` |
| `GET /api/app/update`、`GET /api/app/proxy-packages`、`GET /api/transport/key` | 公开 | 无 |

登录和注册成功时返回 `ok`、`account` 和 `session`。刷新成功时返回 `ok` 和 `session`。`expiresIn` 以秒计，两个到期时间是 ISO 8601 UTC 字符串。`expiresIn` 默认 900，接近会话上限时会缩短。

```json
{
  "ok": true,
  "session": {
    "accessToken": "<opaque-access-token>",
    "refreshToken": "<opaque-refresh-token>",
    "tokenType": "Bearer",
    "expiresIn": 900,
    "refreshExpiresAt": "2027-01-05T12:00:00.000Z",
    "absoluteExpiresAt": "2027-03-06T12:00:00.000Z"
  }
}
```

业务请求使用 `Authorization: Bearer <accessToken>`。在 `secure-transport-v1` 模式下，客户端把完整值写入 AES-GCM 请求明文的可选 `authorization` 字段。外层 `POST /api/transport` 的 Authorization 对业务无效。客户端解密后读取业务状态码。每次请求重试重新生成报文，继续使用 HTTPS。[加密通信](../../android/docs/encrypted-transport.md)

| HTTP 状态 | 错误码 | 客户端行为 |
| --- | --- | --- |
| 401 | `access_token_required` | 登录后才能访问 |
| 401 | `invalid_access_token`、`access_token_expired` | 当前登录可用时刷新，原请求最多重试一次 |
| 401 | `invalid_refresh_token`、`refresh_token_expired`、`session_expired`、`session_revoked` | 清除凭证，重新登录 |
| 403 | `account_banned`、`device_banned` | 清除凭证并显示封禁原因类别 |
| 429 | `rate_limited` | 等待 `Retry-After` 所示秒数再试 |

其他业务错误，例如密码二次验证失败、订阅权限不足或版本限制，按各接口处理。请求超时、断网和服务暂时不可用时保留本地凭证和缓存。登录前发现的安全问题暂存在设备上，登录后通过受保护接口上报。

## 生命周期和存储

- Access Token 和 Refresh Token 分别用密码学随机源生成，各占 256 bit，采用无填充 Base64URL。数据库仅存 SHA-256 哈希。
- Access Token 默认有效 15 分钟，Refresh Token 滚动有效 30 天，每个会话从签发起最多 90 天。刷新在一个数据库写入中替换两个哈希，并由触发器记录已使用的 Refresh Token 哈希。重用已使用的 Refresh Token 会撤销对应会话。若刷新响应丢失且上一次刷新已提交，下一次提交旧凭证将要求重新登录。
- 重新登录同一设备会替换该设备之前的会话。设备换绑、封禁、账号封禁和密码变更会撤销相应会话。解封需要重新登录。退出只撤销当前会话。账号和设备删除通过外键清理会话及刷新历史。
- 登录、注册、刷新按可信请求 IP 分开实行每分钟 20、10、90 次的固定窗口限流。会话访问时间最多每五分钟更新一次，刷新时也会更新。每日 `19:00 UTC` 清理已到期会话、随会话级联删除的刷新历史和过期限流记录。有效会话的刷新历史保留至会话清理。
- 用户 API 返回 `Cache-Control: no-store`。网络日志保留状态和经验证的身份，认证相关请求与响应正文、官方订阅正文及敏感请求头从详细日志中排除。

## 本地初始化和部署顺序

1. 现有用户库先备份。Worker 的 `/health` 和 Linux 服务启动会自动创建或迁移至用户 schema v32。v31 至 v32 保留账户、设备、绑定历史、用量和日志元数据，并清理旧版可包含原始请求头的详细报文附件。全新用户库也可一次性执行 `backend/schema.sql`。
2. 本地重建时选择新的存储目录。Worker 使用 `npx wrangler dev --local --persist-to .wrangler/auth-dev`，通过本机 `/health` 验证初始化。Linux 从 `backend/` 执行 `npm run linux:build`，将 `LINUX_DATA_DIR` 指向新目录并启动 `npm run linux:start`。订阅库迁移独立执行。
3. 配套发布时在目标环境保留原有部署资源及绑定，配置 `CLIENT_TRANSPORT_PRIVATE_KEY` 和 HTTPS。先完成后端迁移和本地或测试环境的登录、刷新和退出验证，再发布配套 Android APK。升级后的客户端通过邮箱和密码重新登录，原有正式账户和设备可继续使用。[部署说明](../README.md)
