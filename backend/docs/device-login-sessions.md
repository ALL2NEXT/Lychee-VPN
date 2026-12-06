# 登录设备数量与会话管理

客户端登录身份继续由 Opaque Session 唯一决定。`deviceId` 只用于登录时标识设备和写入现有设备绑定，不作为受保护接口的凭据。所有客户端接口继续经过 `secure-transport-v1`；管理接口只接受独立的 `ADMIN_TOKEN`。

## 设备额度

用户数据库 schema v33 增加全局设备登录策略、用户专属额度和一次性登录挑战表。全局默认启用限制，普通账户 3 台、有效 VIP 账户 5 台。全局策略关闭时额度为 `null`，表示不限制；用户专属额度只接受 1 至 1000 的正整数，删除覆盖值即可恢复全局规则。封禁账户仍由原账户状态校验拒绝。

设备数按至少有一个未撤销、Refresh Token 未过期、会话绝对期限未过期且设备仍属于该账户的 Session 计数。Access Token 过期不会释放额度。VPN 正在连接与否不参与计数。降低额度或 VIP 到期不会撤销现有 Session，只会阻止新增登录设备。

## 客户端接口

| 方法与路径 | 凭据 | 用途 |
| --- | --- | --- |
| `POST /api/account/login` | 邮箱与密码 | 登录；达到额度时返回 HTTP 409 和 `device_limit_reached` |
| `POST /api/account/login/complete` | 一次性挑战凭证 | 提交 `challengeToken` 与 `selectedDeviceRowIds`，完成超限登录；挑战有效 5 分钟 |
| `POST /api/account/devices` | Access Token | 列出当前账户有效 Session 设备及额度 |
| `POST /api/account/device-quota` | Access Token | 查询当前有效登录设备数和额度 |
| `POST /api/account/devices/revoke` | Access Token | 请求正文使用 `deviceRowId` 撤销本账户指定设备 Session |
| `POST /api/account/devices/revoke-others` | Access Token | 撤销当前账户除本机外的有效 Session |

超限登录响应示例：

```json
{
  "ok": false,
  "error": "device_limit_reached",
  "challengeToken": "<opaque-one-time-token>",
  "expiresAt": "2026-12-07T10:05:00.000Z",
  "quota": {
    "enabled": true,
    "currentDevices": 3,
    "maxDevices": 3,
    "requiredSignOutCount": 1
  },
  "devices": [
    {
      "id": 12,
      "brand": "Google",
      "model": "Pixel",
      "androidVersion": "16",
      "appVersion": "4.1.0",
      "loginAt": "2026-12-01T10:00:00.000Z",
      "lastActiveAt": "2026-12-07T09:55:00.000Z",
      "isCurrentDevice": false
    }
  ]
}
```

`id` 是供撤销操作使用的非敏感设备行标识，不是 Device ID。完成挑战时，服务端会再次检查挑战是否过期或已使用、账户与密码状态、目标设备封禁、所选设备归属、当前 Session 有效性及最新额度。挑战凭证只用于该登录完成接口，不能作为业务 Access Token。

设备列表只包含当前可用账户下仍有有效 Session 的设备。主动退出、撤销、Refresh Token 过期、绝对期限过期、账户封禁、设备封禁和设备转移都会使对应设备退出该列表，但不会为了隐藏设备而删除绑定历史。

撤销接口只修改 `user_sessions_mb`。远程撤销使旧 Access Token 与 Refresh Token 失效；其他设备已有 VPN 连接可能仍会持续到 VPN 侧自行断开。

## 管理接口

以下接口位于配置的管理路径下，统一使用 `ADMIN_TOKEN`：

| 方法与路径 | 用途 |
| --- | --- |
| `GET /api/device-login-policy` | 读取全局策略 |
| `PATCH /api/device-login-policy` | 保存 `enabled`、`standardMaxDevices`、`vipMaxDevices` |
| `GET /api/users/{uid}/device-sessions` | 查看有效设备、当前额度与用户覆盖值 |
| `PATCH /api/users/{uid}/device-limit` | 设置 1 至 1000 的用户专属额度 |
| `DELETE /api/users/{uid}/device-limit` | 清除用户覆盖值并恢复全局默认 |
| `DELETE /api/users/{uid}/device-sessions/{deviceRowId}` | 撤销指定设备 Session |
| `DELETE /api/users/{uid}/device-sessions` | 撤销用户所有有效设备 Session |

## 并发与存储

容量条件与设备绑定、新 Session 插入在同一个数据库 batch 中执行。Linux SQLite 使用现有 `BEGIN IMMEDIATE` 写事务；Cloudflare D1 使用原子 batch。条件写入会再次读取当前策略和有效 Session 数量，失败时不创建有效 Session。挑战只以 SHA-256 哈希存储，使用、撤销所选会话、设备绑定和新 Session 插入处于同一事务中。
