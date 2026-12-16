# v46 行为安全与数据库升级

全新安装有 22 张用户库业务表、8 张订阅业务表和 3 张行为库业务表。Android 本地 4 张表不变。视图和迁移归档单独计算。字段与约束详见 [用户库 DDL](../schema.sql)、[行为库 DDL](../migrations/activity/0002_activity.sql) 与 [订阅升级](../migrations/subscriptions/0013_snapshot_cleanup.sql)。

## 数据关系

```mermaid
erDiagram
  users_mb ||--o{ account_device_ip_relations_mb : user_id
  user_devices_mb ||--o{ account_device_ip_relations_mb : device_id
  ip_addresses_mb ||--o{ account_device_ip_relations_mb : ip_id
  users_mb ||--o{ user_sessions_mb : user_id
  user_devices_mb ||--o{ user_sessions_mb : device_row_id
  user_sessions_mb ||--o{ user_session_refresh_history_mb : session_id
  users_mb ||--o| user_device_login_limits_mb : user_id
  users_mb ||--o{ login_device_challenges_mb : user_id
  users_mb ||--o{ user_usage_mb : user_id
  users_mb ||--o{ notification_reads_mb : user_id
  notifications_mb ||--o{ notification_reads_mb : notification_id
  registration_codes_mb ||--o{ registration_code_usages_mb : registration_code_id
  users_mb o|--o{ registration_code_usages_mb : user_id
  users_mb o|--o{ vip_activation_codes_mb : used_by_user_id
  user_devices_mb ||--o{ device_bans_mb : device_row_id
  user_devices_mb ||..o{ client_security_reports_mb : device_id
  activity_events_mb o|..o{ security_events_mb : request_id
  security_rules_mb ||..o{ security_events_mb : rule_id
  subscription_groups ||--o{ subscription_sources : group_id
  subscription_sources ||--o| subscription_bodies : source_id
  subscription_bodies ||--|{ subscription_body_parts : source_id_and_hash
  subscription_sources ||--o| subscription_refresh_leases : source_id
  subscription_sources o|..o| subscription_versions : source_id
  subscription_sources ||..o| subscription_runtime_cache : source_id
```

虚线表示按标识查询。审计库只保存验证后的 UID 与公开设备标识快照，不建立跨库外键。聚合事件指向最近写入的请求，行为记录到期后事件单独保留。

- 用户库移除 users_mb.registration_ip、device_account_links_mb 和 account_device_ip_stats_mb。地址规范化后唯一，类型为 4 或 6。三元主键使用三个实体的整数 ID，保留 first_seen_at、last_seen_at、request_count、login_count 和 subscription_count。device_history 视图去重，relation_details 映射管理端公开标识。
- 会话保留账户和设备外键。额度按有效会话的不同设备计算。挑战表增加 consumption_id，使用随机标识防止同毫秒并发请求共用消费标记。账户创建、VIP 截止、设备、会话、刷新历史、挑战、流量、环境汇总、合并配置和新事件时间为 Unix 毫秒。created_day 和 usage_day 按 UTC+8 生成。旧公告、卡密、封禁和发布设置等仍有文本时间。
- app_settings_mb 保存展示链接、反馈邮箱、注册及注册码开关、设备限额开关、普通与 VIP 上限、订阅安全模式。四组配置分别更新本组列和时间。应用更新、代理授权独立。
- client_security_reports_mb 删除 user_uid。设备和发现代码共同确定汇总项，安全事件摘要引用报告编号。关联账户列表只说明历史关系。删除账户级联清理会话、关系和流量，独立保留设备封禁和环境审核。

## 请求与安全策略

请求中间件在解密前分配请求 ID，规范化入口 IP。解密后使用路径模板及真实业务状态。身份来自登录、注册或会话验证结果。没有可信 IP 时仍能登录，审计 IP 留空，不写关系。只有成功请求才凭已验证身份和会话更新三元统计。请求头、正文、凭证、出站报文和订阅内容均不进入行为审计。

接口频率和注册频率在业务前复用数据库限流计数，超过阈值时触发。登录失败和暴力破解规则达到阈值时记录，限流与拒绝对窗口内后续登录生效。其他规则控制记录与告警等级。必需的鉴权、限流、AES-GCM 完整性验证、nonce 和刷新重放保护独立运行。没有新增自动封禁。人工封禁只作用于事件的已验证设备，可在设备管理解除。

管理端 API 前缀下的 activity、incidents、rules 支持 GET，后两者支持 PUT。范围为客户端 API、协议入口和管理 API 未授权访问。筛选字段包括 uid、device、ip、request_id、action/result 或 kind/state/risk。from 和 to 为毫秒，offset 从 0 开始，每页 50 条。规则维度为 IP 或 IP 加接口，可选 path 参数匹配完整模板。重复异常按规则、身份、IP、模板、发现组合和固定窗口聚合，hits 统计触发后的合并次数。默认保留行为 30 天、异常 90 天、无新活动的关系 365 天，之后清理无引用 IP。

## 升级与回滚

1. 在维护窗口暂停写入和定时任务，保留旧程序及配置。在 backend 目录运行 `npm run db:migrate -- --linux-data DIR --backup-dir BACKUP --dry-run`。D1 将 Linux 参数替换为 `--cloudflare wrangler.jsonc`，仅旧 KV 导入需要另传 `--legacy-kv-id ID`。D1 试跑也会远程导出备份，需要运维授权。
2. 核对备份清单 SHA-256、unlocated 数量、三项计数与订阅快照。使用运行时初始化器升级，避免直接执行 0036_relations.sql 跳过 IP 规范化。初始化器分页验证历史地址，合并别名，无效地址中止升级。migration_unlocated_v45 保存没有可信地址的旧绑定，migration_registration_ip 和 migration_findings_v45 保留历史字段供复核。历史摘要账户不得推断为所有事件的执行者。
3. 备份核验通过后在同一目录将 --dry-run 换成 --apply，然后执行 --verify。各库独立提交，可以使用原清单重试。旧日志按主键逐行比对备份，确认一致后才删除。直接启动 Linux 不执行旧日志删除。历史订阅内联正文和键存入 migration_subscription_content。迁移归档和离线备份仅供回滚，应限制访问，建议验收后保留 30 天再由维护者确认清理。
4. 失败时保持停写。需要回滚时保留失败现场，恢复三库和旧配置。SQLite 使用独立目录恢复，避免混用 WAL。D1 使用维护前分别记录的三个恢复点还原数据库与原绑定。恢复旧程序后核验版本、会话和订阅正文再恢复流量。见 [部署手册](storage.md)。

## 性能复现

`node scripts/storage/explain.mjs` 在内存 SQLite 生成 50,000 行三元统计，执行 ANALYZE 与 EXPLAIN QUERY PLAN。

| 查询 | 观察结果 |
| --- | --- |
| 账户与设备 | PRIMARY KEY |
| 设备与 IP | relations_device_ip |
| IP 与账户 | relations_ip_user |
| 有效设备去重 | idx_user_sessions_mb_user_active 覆盖索引 |
| 过期会话 | MULTI-INDEX OR，刷新和绝对过期索引 |
| 账户行为与待审事件分页 | activity_events_mb_uid、security_events_mb_state |
| 异常聚合查找 | bucket 唯一索引 |
| 保留期清理 | 两张事件表时间索引及 relations_expiry |
| 启用规则 | 扫描 15 行小表 |

本地执行计划不能推算远程 D1 延迟与吞吐。规则读取、持久化限流及审计仍增加每次请求的数据库工作量。

## 文件与模块

- server/modules/activity、admin-ui/modules/activity 提供行为安全服务、接口和页面。移除 system-log、HTTP 捕获、出站记录及专属端点统计代码。
- server/app、server/middleware、server/infrastructure 和两个入口负责请求上下文、协议错误、存储与清理。两个 Wrangler 配置和 CI 使用 ACTIVITY_DB。数据库 ID 和 logs.sqlite 文件名不变。
- account、session、registration、device、security、membership、traffic、configuration、analytics、subscription 同步调整读写。scripts/storage/activity-cutover.mjs 校验升级。tests/activity.test.mjs 覆盖聚合、规则和 v45 迁移。

## 本地验收

- 设置 NATIVE_TRANSPORT_TEST_EXE 指向已有的 C++ 宿主互通程序后，npm test 共 154 项通过，失败和跳过均为 0。覆盖 D1 本地模拟、Linux SQLite、并发设备额度、会话替换、刷新重放、密码变更、封禁、订阅、通知、流量、应用更新、预认证异常、规则处置和管理端浏览器交互。
- npm run build:tiered 与 npm run linux:build 通过。主 Worker 和分层 Worker 仅执行 dry-run。Wrangler 本地初始化三个数据库后逐表检查，排除 _cf_METADATA、sqlite_sequence、d1_migrations 和迁移归档，业务表为 22、8、3。
- 迁移测试合并 IPv4 映射别名，核对三种计数与首末时间。试跑后篡改临时日志副本使校验失败，确认原表仍在。恢复一致后连续两次应用并复核成功。
- 未访问线上数据库，未跑真机旧版 APK，也未实测生产规模的 D1 批处理和延迟。远端升级前应在维护窗口核对真实备份与资源限制。规则与事件库不可用时，观测会降级，基础认证、登录限流与防重放仍由用户库执行。

## 文件清单

路径相对于 backend。

<details>
<summary>新增（14）</summary>

- `admin-ui/modules/activity/activity.css`
- `admin-ui/modules/activity/activity.html`
- `admin-ui/modules/activity/index.client.js`
- `docs/activity.md`
- `migrations/activity/0002_activity.sql`
- `migrations/subscriptions/0013_snapshot_cleanup.sql`
- `migrations/users/0036_relations.sql`
- `scripts/storage/activity-cutover.mjs`
- `scripts/storage/explain.mjs`
- `server/modules/activity/activity.service.ts`
- `server/modules/activity/index.ts`
- `server/modules/activity/routes.ts`
- `tests/activity.test.mjs`
- `tests/support/users-v45.sql`

</details>

<details>
<summary>修改（85）</summary>

- `../.github/workflows/backend.yml`
- `AGENTS.md`
- `README.md`
- `admin-ui/app/main.client.js`
- `admin-ui/app/navigation.client.js`
- `admin-ui/app/panel-refresh.client.js`
- `admin-ui/app/panels.ts`
- `admin-ui/app/session.client.js`
- `admin-ui/app/styles.ts`
- `admin-ui/layout/document.html`
- `admin-ui/modules/security/security.client.js`
- `admin-ui/shared/styles/responsive.css`
- `admin-ui/shared/styles/theme.css`
- `admin-ui/shared/styles/workspace.css`
- `docs/architecture.md`
- `docs/client-auth.md`
- `docs/module-boundaries.md`
- `docs/storage.md`
- `schema.sql`
- `scripts/architecture/check.mjs`
- `scripts/build-linux.mjs`
- `scripts/storage/cloudflare.mjs`
- `scripts/storage/import-data.mjs`
- `scripts/storage/legacy-data.mjs`
- `scripts/storage/migrate.mjs`
- `server/app/account-router.ts`
- `server/app/admin-router.ts`
- `server/app/bootstrap.ts`
- `server/app/router.ts`
- `server/entry/linux/storage.ts`
- `server/entry/worker/storage.ts`
- `server/infrastructure/http/responses.ts`
- `server/infrastructure/runtime/env.ts`
- `server/infrastructure/runtime/observability.ts`
- `server/infrastructure/storage/user-schema.ts`
- `server/infrastructure/transport/client-transport.ts`
- `server/middleware/observe-request.ts`
- `server/modules/account/application/account.service.ts`
- `server/modules/account/repository/account-admin.repository.ts`
- `server/modules/account/repository/account.repository.ts`
- `server/modules/account/repository/account.rows.ts`
- `server/modules/account/routes.ts`
- `server/modules/account/routes/account.routes.ts`
- `server/modules/analytics/analytics.repository.ts`
- `server/modules/configuration/settings.repository.ts`
- `server/modules/configuration/upstream/proxy-app-list.ts`
- `server/modules/device/device-admin.repository.ts`
- `server/modules/device/device-login.repository.ts`
- `server/modules/device/device.repository.ts`
- `server/modules/device/device.rows.ts`
- `server/modules/device/device.service.ts`
- `server/modules/membership/membership.repository.ts`
- `server/modules/registration/application/registration.service.ts`
- `server/modules/registration/repository/registration.repository.ts`
- `server/modules/registration/routes/registration.client.routes.ts`
- `server/modules/security/application/security.service.ts`
- `server/modules/security/index.ts`
- `server/modules/security/repository/security.repository.ts`
- `server/modules/security/repository/security.types.ts`
- `server/modules/security/repository/user-ip.repository.ts`
- `server/modules/session/session.repository.ts`
- `server/modules/session/session.service.ts`
- `server/modules/subscription/application/subscription-client.service.ts`
- `server/modules/subscription/upstream/subscription-fetch.ts`
- `server/modules/traffic/traffic.domain.ts`
- `server/modules/traffic/traffic.repository.ts`
- `server/modules/traffic/traffic.service.ts`
- `server/shared/observability.ts`
- `server/shared/time.ts`
- `tests/admin-apk-browser.test.mjs`
- `tests/admin-ui.test.mjs`
- `tests/app-update.test.mjs`
- `tests/architecture.test.mjs`
- `tests/client-subscriptions.test.mjs`
- `tests/device-login-limits.test.mjs`
- `tests/ip-relations.test.mjs`
- `tests/security-reports.test.mjs`
- `tests/sessions.test.mjs`
- `tests/storage-migration.test.mjs`
- `tests/subscription-account-type-migration.test.mjs`
- `tests/support/storage.mjs`
- `tests/user-schema-migration.test.mjs`
- `tests/worker.test.mjs`
- `wrangler.jsonc`
- `wrangler.tiered.jsonc`

</details>

<details>
<summary>删除（23）</summary>

- `admin-ui/modules/analytics/api-statistics.client.js`
- `admin-ui/modules/analytics/api-statistics.css`
- `admin-ui/modules/analytics/api-statistics.html`
- `admin-ui/modules/analytics/index.client.js`
- `admin-ui/modules/system-log/index.client.js`
- `admin-ui/modules/system-log/system-log-settings.html`
- `admin-ui/modules/system-log/system-logs.client.js`
- `admin-ui/modules/system-log/system-logs.css`
- `admin-ui/modules/system-log/system-logs.html`
- `migrations/logs/0001_system_logs.sql`
- `scripts/storage/legacy-logs.mjs`
- `server/infrastructure/runtime/http-capture.ts`
- `server/modules/system-log/index.ts`
- `server/modules/system-log/observed-fetch.ts`
- `server/modules/system-log/routes.ts`
- `server/modules/system-log/system-log-settings.domain.ts`
- `server/modules/system-log/system-log-settings.repository.ts`
- `server/modules/system-log/system-log-settings.service.ts`
- `server/modules/system-log/system-log.admin.routes.ts`
- `server/modules/system-log/system-log.repository.ts`
- `server/modules/system-log/system-log.service.ts`
- `server/modules/system-log/system-log.types.ts`
- `tests/system-log.test.mjs`

</details>
