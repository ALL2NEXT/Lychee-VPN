# 后端存储与升级

Worker 使用 Cloudflare D1，Linux 使用 Node.js 内置 SQLite。两端通过 `Database` 和 `PreparedStatement` 访问同一套业务表。Linux 为每个库维护一条连接，使用 WAL、外键和 5 秒忙等待。Worker 从 D1 主库读取注册策略，注册批处理在写入用户前再次验证当前策略。

## 表结构

### USERS_DB · users.sqlite

用户库 schema 为 v42。下表列出全部运行时表，DDL 包含完整字段、约束、索引及触发器。[用户库 schema.sql](../schema.sql) · [迁移实现](../server/infrastructure/storage/user-schema.ts)

| 表 | 主键及职责 |
| --- | --- |
| `app_schema_mb` | `component`，记录用户库结构版本 |
| `users_mb` | `id`，唯一 UID 与邮箱，保存身份、密码哈希、封禁状态、VIP 截止时间及注册 IP |
| `user_devices_mb` | `id`，唯一设备 ID、设备资料、首次和最后活动时间、最近安检状态及时间 |
| `device_account_links_mb` | `id`，唯一 `(device_row_id, user_uid)`，记录历史账号绑定；删除账号时级联清理 |
| `device_bans_mb` | `(device_row_id, source_uid, reason)`，设备封禁及解除时间 |
| `user_sessions_mb` | `id`，会话主体、设备、访问及刷新哈希、有效期、撤销状态 |
| `account_device_ip_stats_mb` | `(user_uid, device_id, ip)`，账号、设备与 IP 关系统计；账号或设备删除时级联清理 |
| `user_session_refresh_history_mb` | `(session_id, token_hash)`，唯一刷新哈希及对应会话，用于重放判断 |
| `device_login_policy_mb` | 单行策略，管理设备上限及超额处理 |
| `security_policy_settings_mb` | 单行官方订阅安全策略，控制只记录或要求环境安全后下发 |
| `user_device_login_limits_mb` | `user_id`，用户级设备上限 |
| `login_device_challenges_mb` | `challenge_hash`，登录挑战及会话快照、有效期与使用状态 |
| `api_rate_limits_mb` | `(bucket_key, window_start)`，接口限流窗口与累计次数 |
| `client_transport_nonces` | `id`，传输包指纹及防重放有效期 |
| `registration_codes_mb` | `id`，唯一注册码、次数上限与使用状态 |
| `registration_code_usages_mb` | `id`，唯一 `(registration_code_id, use_number)`，每次核销关联 UID |
| `vip_activation_codes_mb` | `id`，唯一卡密、有效天数与兑换记录 |
| `client_security_reports_mb` | `id`，客户端报告、关联用户或设备及复核状态 |
| `user_usage_mb` | `(user_id, session_id)`，必需用户外键，用户删除时级联清理流量及会话用量 |
| `account_device_ip_stats_mb` | `(user_uid, device_id, ip)`，三元关联、请求/订阅/登录次数及首末活动时间；保留历史 UID，设备外键禁止误删仍被引用的设备 |
| `notifications_mb` | `id`，公告正文、可见时段、状态和发布时间 |
| `notification_reads_mb` | `(notification_id, user_id)`，公告已读时间 |
| `app_display_settings` | 单行展示配置，包含站点、反馈邮箱、反馈链接、GitHub 和 Telegram |
| `app_update_settings` | 单行更新配置，保存最新版本、当前模式及四种模式各自的来源配置；最终客户端 URL 运行时生成 |
| `registration_settings` | 单行注册策略，含 `registration_enabled` 和 `require_admin_registration_code` |

### SUBSCRIPTIONS_DB · subscriptions.sqlite

| 表 | 主键及职责 |
| --- | --- |
| `subscription_groups` | `id`，分组顺序、启用状态、账号状态、身份、会员和版本区间 |
| `subscription_sources` | `id`，所属分组、顺序、来源类型、地址、启用状态、更新周期、去重及重命名选项 |
| `subscription_catalog` | 单行目录修订号和修改时间。后台保存用此修订号检测并发写入 |
| `subscription_versions` | `source_id`，客户端版本计数。保留已删除 ID 的版本记录供重新使用时递增 |
| `subscription_bodies` | `source_id`，正文 SHA-256、UTF-8 字节数和分块总数 |
| `subscription_body_parts` | `(source_id, content_hash, part_index)`，按序保存正文块并随对应正文级联删除 |
| `subscription_runtime_cache` | `source_id`，上游 URL、正文缓存时间、流量采集时间和流量 JSON |
| `subscription_refresh_leases` | `source_id`，数据库刷新租约持有者与过期时间。空持有者表示失败后的短暂等待期 |

自建和外部来源使用同一正文分块机制。每块最多 1 MiB，整个订阅仍最多 2 MiB。写入按 UTF-8 字节拆分并保留字符边界，读取校验顺序、长度和 SHA-256。目录和流量接口使用元数据，客户端下载再读取正文块。外部内容哈希变化、来源配置变化或自建正文变化时递增该来源的版本。刷新成功时，版本、正文、旧块清理及缓存元数据在一个批处理中提交。自动更新关闭后保留最近成功的正文。来源发生变化时旧 URL 的缓存与租约失效。

客户端请求目录时启动已获授权的到期来源刷新，目录可立即返回已提交的版本。后续查询可读取提交的新版本，现有 Android 客户端据此下载。上游失败时保留已有正文。后台手动刷新可绕过更新周期并返回本次尝试结果。

`subscription_store_meta` 以及 `subscription_sources.content`、`content_key` 属于历史迁移输入。迁移保留这些列和表，以供验证和回滚。运行时的查询只使用上表列出的资料与快照。[订阅迁移目录](../migrations/subscriptions) · [快照迁移](../migrations/subscriptions/0012_subscription_snapshots.sql) · [Cloudflare D1 限制](https://developers.cloudflare.com/d1/platform/limits/)

### LOGS_DB · logs.sqlite

| 表 | 主键及职责 |
| --- | --- |
| `system_logs_mb` | `id`，唯一 `log_id`，分方向保存请求 ID、时间、目标、状态、耗时、UID、设备和日志详情摘要 |
| `system_log_payload_parts_mb` | `(log_id, part_index)`，保存详细 HTTP 采集块，随日志级联删除 |
| `system_log_settings_mb` | 单行总开关、详情总开关、北京时间采集时段和保留天数 |
| `system_log_categories_mb` | `category`，入站及出站独立开关和 URL、请求头、请求体、响应头、响应体选项 |
| `system_log_endpoint_rules_mb` | `rule_key`，独立接口或路径模板，含方向、优先顺序及开关 |

请求使用同一份记录策略进行请求采集、出站采集及写入。独立出站任务按需读取策略。读取失败或异步查询超过 1 秒时跳过该请求的详细采集，日志写入失败由观测层处理。日志按现有规则记录原始内容。默认保留 30 天，定时任务和后台删除通过日志主键清理明细。日志正文块通过 `log_id` 外键级联删除。[日志库迁移](../migrations/logs/0001_system_logs.sql)

账户—设备—IP 统计只读写 `USERS_DB.account_device_ip_stats_mb`，不读取 `LOGS_DB`。三种查询维度及其去重统计、排序和分页均由 USERS_DB 执行；日志关闭、清理或不可用不会影响关联记录。用户删除会级联清理 IP 统计、设备绑定关系、流量、登录会话、用户设备上限和公告已读记录。设备封禁与安全报告按物理设备身份保留；删除账户不会自动解除设备封禁。

v38 用新的三元主键替代旧 `(user_uid, ip)` 汇总。旧汇总无法可靠拆分到历史设备，因此迁移删除旧汇总并从零开始记录新统计，不从日志猜测设备或回填次数。v39 从 `user_devices_mb` 移除账号归属并将 `created_at` 改为 `first_seen_at`；当前会话由 `user_sessions_mb` 确认，历史绑定由 `device_account_links_mb` 记录。迁移保留设备、会话、绑定、封禁与 IP 统计数据，并为用户及设备删除建立 IP 统计级联清理。迁移前应按维护流程备份 USERS_DB；迁移不会清理 LOGS_DB 或其他业务数据。每个版本的 DDL 与版本号在同一个数据库批处理中应用；失败会回滚该版本的结构和版本标记。

v40 为 `client_security_reports_mb` 增加 `user_uid` 外键，用户删除时级联清理对应上报；迁移尝试从当前会话或最近历史绑定回填旧上报的 UID，新上报始终写入已验证会话的 UID。没有可关联账号的旧上报保留空 UID。设备异常列表按设备分页返回完整 finding 明细；封禁、忽略及解封由管理员人工审批。v41 为物理设备增加最近安检状态和时间，并创建默认 `record_only` 的官方订阅安全策略。官方目录和托管订阅请求提交本次检测；安全结果只更新时间，危险结果记录异常。`require_clean` 模式拦截未通过当前检测的请求，已封禁设备始终无法获取官方配置或订阅。

v42 将 `app_update_settings.app_download_url` 迁移为默认 `direct_url` 模式，并增加 `direct_url`、`cdn_source_url`、`r2_base_url`、`local_file_base_url` 与模式约束。旧版号、直连地址及 `updated_at` 原样保留；缓存生成不写入额外资源表。模式所需 URL 由配置领域层验证，版本、模式和各来源在同一行原子更新。

Wrangler 通过各库的 `d1_migrations` 记录已执行 SQL，Linux 通过 `linux_backend_migrations` 记录共享 SQL。旧数据工具为已核验的每个库记录一条 `storage_cutover_receipt`。这些是部署和迁移记录。

## 旧数据迁移过程

预留维护窗口。停止旧服务接收请求和采集任务，暂停 cron 及后台保存，等待进行中的请求结束，再创建备份。Worker 可由运维入口暂时隔离流量并暂停 Cron Trigger，Linux 可停止 systemd 服务。整个备份、试跑、应用及核验阶段使用同一个备份目录。

迁移程序保存旧配置和数据库副本，在 `manifest.json` 记录目标身份和 SHA-256。备份包含原始 HTTP 日志，放在仅限运维账户读写的目录。备份如果在生成清单前中断，保留现有文件并选择另一个空目录重新备份。

- `--dry-run` 在临时 SQLite 副本中执行迁移和核验，输出计划与统计。这是默认模式。
- `--apply` 更新选定的真实数据库，逐库写入并核对。用户、订阅和日志的核验各自提交，没有跨库事务。
- `--verify` 根据同一份备份重新核对设置、分组与版本、正文、缓存元数据、历史日志及明细。
- 部分失败时继续维持维护窗口，用同一份备份重试。迁移按同一备份幂等写入，已有核验回执的库进入比对阶段。核验失败会给出数据库阶段与错误，避免覆盖切换后的修改。
- 旧 D1/SQLite 订阅库已导入过目录或包含分组时，使用该目录恢复内容，沿用旧配置保存的版本。对于缺少可核对 URL 的外部正文，备份保留原值，报告列出 `unmatchedCacheIds`。报告的 `missingDisabledSnapshotIds` 由维护者按源确认，必要时执行一次后台手动刷新。历史明细按日志 ID 或可唯一归属的旧请求 ID 转移。归属不明确时迁移会报错并保留备份。

管理接口 `GET/PUT /<ADMIN_PATH>/api/state` 仍接受现有结构。当前后台按页面提交单个订阅或设置区块。旧调用同时提交两个库的内容时，服务先提交订阅，再提交用户库设置。任一步失败时可重试同一内容。订阅库修订冲突时，重新读取页面数据后按最新目录编辑。

## Cloudflare Worker

使用现有 `USERS_DB`。检查 Cloudflare 账号内是否已经有订阅库和日志库，已有库填写真实 ID。缺少相应库时，由运维创建。

```sh
cd backend
npm ci
npx wrangler d1 list --config wrangler.jsonc
npx wrangler d1 create lychee-backend-subscriptions --config wrangler.jsonc
npx wrangler d1 create lychee-backend-logs --config wrangler.jsonc
```

把数据库名称及 ID 一并填入 `wrangler.jsonc` 和 `wrangler.tiered.jsonc`。已有 `ADMIN_PATH`、`ADMIN_TOKEN`、`CLIENT_TRANSPORT_PRIVATE_KEY` Worker Secrets 继续由部署管理。两份配置沿用现有 Worker 名称及路由。[Wrangler D1 命令](https://developers.cloudflare.com/d1/wrangler-commands/)

现有部署在维护窗口开始时，为三个 D1 库记录 Time Travel bookmark。迁移机器需要 `sqlite3` CLI 和配置账号的 `CLOUDFLARE_API_TOKEN`，令牌应允许旧 KV 读取及目标 D1 读取写入。工具导出 D1 SQL 和旧 KV 内容到备份目录，再从副本读取迁移源。

```sh
npx wrangler d1 time-travel info USERS_DB --config wrangler.jsonc
npx wrangler d1 time-travel info SUBSCRIPTIONS_DB --config wrangler.jsonc
npx wrangler d1 time-travel info LOGS_DB --config wrangler.jsonc
```

现有 Worker 的 USERS_DB 结构升级需在部署依赖新结构的 Worker 之前执行对应用户库 SQL 迁移。确认远端 schema 版本后，记录三个库的 bookmark，再应用并核对新版本及外键：

```sh
npx wrangler d1 execute USERS_DB --remote --file migrations/users/0032_app_update_download_modes.sql --config wrangler.jsonc --yes
npx wrangler d1 execute USERS_DB --remote --command "SELECT version FROM app_schema_mb WHERE component = 'users'" --config wrangler.jsonc --json
npx wrangler d1 execute USERS_DB --remote --command "PRAGMA foreign_key_check" --config wrangler.jsonc --json
```

```sh
npm run db:migrate -- --cloudflare wrangler.jsonc --legacy-kv-id '<旧 CONFIG 命名空间 ID>' --backup-dir /secure/lychee-worker-backup --dry-run
npm run db:migrate -- --cloudflare wrangler.jsonc --legacy-kv-id '<旧 CONFIG 命名空间 ID>' --backup-dir /secure/lychee-worker-backup --apply
npm run db:migrate -- --cloudflare wrangler.jsonc --legacy-kv-id '<旧 CONFIG 命名空间 ID>' --backup-dir /secure/lychee-worker-backup --verify
```

全新环境可通过下面三个命令初始化已绑定的空数据库，已有部署使用上面的迁移步骤。Wrangler 会自动为订阅与日志库记录各自 SQL 文件名。

```sh
npx wrangler d1 execute USERS_DB --remote --file schema.sql --config wrangler.jsonc
npx wrangler d1 migrations apply SUBSCRIPTIONS_DB --remote --config wrangler.jsonc
npx wrangler d1 migrations apply LOGS_DB --remote --config wrangler.jsonc
```

备份核对及发布授权完成后，运行 `npm test`、`npm run build:tiered`，再使用已填入真实 ID 的配置执行 `npx wrangler deploy --config wrangler.jsonc`。验证 `/health` 的用户库版本与三个绑定，抽查注册策略、真实 APP 更新信息、订阅下载及日志详情，再恢复线上流量和定时任务。

回滚时继续隔离流量。用维护窗口开始时记录的 bookmark 恢复已修改的 D1 数据库，再部署原 Worker 配置及原版本，连接旧 KV。保留 SQL 导出副本，用于超出 Time Travel 保留期时恢复。回滚会覆盖恢复点之后的写入，恢复流量后的回滚应先导出并确认新增数据的处理方式。[Cloudflare D1 Time Travel](https://developers.cloudflare.com/d1/reference/time-travel/)

## APK 下载模式

管理后台的版本更新设置仍写入 `USERS_DB.app_update_settings`。数据库保存 `direct_url`、`cdn_proxy_url`、`r2`、`local_file` 四组输入，生效模式由 `download_mode` 指定。`/api/app/update` 和 `/api/client` 只得到现有客户端字段 `latestAppVersion`、`appDownloadUrl`，不会收到后台回源配置。最终地址用 `android/branding.properties` 的 `releaseApkName` 生成；R2 和本地文件路径使用 `vMAJOR.MINOR.PATCH/<releaseApkName>`。

- **direct_url**：管理员保存原始 HTTP/HTTPS 链接，客户端直接访问。后端不代理文件。
- **cdn_proxy_url**：管理员只保存原始公网直链。当前 Worker 从 USERS_DB 读取授权源，提供 `/download/v<version>/<sha256>/<releaseApkName>` 路由；所有上游跳转由 Worker 服务端按最多五次逐跳校验和跟随。普通访问者只能请求当前设置对应的版本和摘要，不能传入代理目标。
- **r2**：管理员填 R2 自定义域名。地址生成到版本目录，现有 `sync-apk-to-r2.yml` 继续负责上传与 SHA256 校验。R2 Binding 和凭据不进入后端。
- **local_file**：管理员填 Linux 下载站点公开基址。把 APK 放到 `/var/lib/lychee-vpn/apk/v<version>/<releaseApkName>`，由独立 Nginx 静态站点提供 Range 下载。配置示例为 `deploy/linux/lychee-apk-download.nginx.conf`；保持 `vpn-admin.nginx.conf` 的管理入口保护不变。

Worker Wrangler 配置中的 `DOWNLOAD_PROXY_PUBLIC_BASE_URL` 是一次性可信公开地址，当前值沿用现有 Worker 路由域名。部署到其他现有 Worker 域名时，应在 Wrangler vars 中将其设为该域名的 origin。两份 Wrangler 配置同时启用 `global_fetch_strictly_public`，使出站 Fetch 按公网路由处理，避免同区请求绕过 Worker 路由与安全规则。此设置会让请求同区地址走公共入口；下载源不要指向当前 Worker 的下载路由。

Linux 使用独立 SQLite USERS_DB 时，还需一次性配置 Worker 同步连接：

```ini
DOWNLOAD_PROXY_WORKER_ADMIN_URL=https://<WORKER_HOST>/<WORKER_ADMIN_PATH>/api/cdn-proxy-sync
DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN=<WORKER_ADMIN_TOKEN>
# 可选；默认从上述管理 API 地址取 origin。
DOWNLOAD_PROXY_PUBLIC_BASE_URL=https://<WORKER_DOWNLOAD_HOST>
```

`DOWNLOAD_PROXY_WORKER_ADMIN_URL` 必须指向现有 Worker 的 HTTPS 管理接口，令牌复用该 Worker 的 `ADMIN_TOKEN`。管理后台保存 CDN 配置前，Linux 会先通过该受鉴权接口同步完整更新配置；同步失败时本地配置不切换，管理页面显示错误，客户端不会收到未同步的新 CDN 地址，已保存配置保持不变。Linux 不代理 APK，也不模拟 Cloudflare 缓存。Worker 管理后台与 Linux 后台不需要重复填写来源链接。

Worker CDN 代理只转发 Range 与 If-Range，不转发客户端 Cookie、Authorization 或其他请求头。它用 Fetch 的 `redirect: "manual"` 自行处理 301、302、303、307、308，每跳拒绝非 HTTP/HTTPS、IP 字面量、保留本地域名和自身下载路由。Cloudflare Cache API 只缓存验证为 ZIP/APK 的完整 200 响应；4xx/5xx、HTML、206、重定向、来源 `private/no-store/no-cache` 或无法确定时效的签名 URL 不会作为 APK 缓存。可识别的签名有效期会限制缓存 TTL。缓存键使用版本和完整来源 URL 的 SHA-256 摘要，因此换地址或换版本自然换键，不需清缓存。

已知 Content-Length 超过 512 MiB 的文件会绕过缓存，继续流式回源；没有 Content-Length 的响应也不进入缓存，以避免对大小未知的 APK 建立不确定缓存。其他符合条件的响应最多缓存一天并尊重来源 Cache-Control/Expires 和可识别的签名到期时间。Cloudflare Cache API 的存储是数据中心本地缓存，不提供 Tiered Cache；本地模拟测试只能验证代理逻辑，不能证明线上边缘命中或下载提速。不要把免费 Worker 额度理解为独立下载额度或无限大文件分发能力。

## Linux

在维护窗口停止 `vpn-backend.service`。迁移脚本运行于源码仓库的 `backend/`，通过 `--linux-data` 指向实际的 `LINUX_DATA_DIR`。工具用 SQLite 备份 API 处理 WAL 中的数据，并在三库中使用同一组结构和迁移。

如果服务显式设置了 `LINUX_MIGRATIONS_DIR`，升级后将它指向包含 `subscriptions/` 和 `logs/` 的迁移根目录。默认使用发布包中的 `migrations/`。

```sh
cd backend
npm ci
npm run linux:build
npm run db:migrate -- --linux-data /var/lib/vpn-backend --backup-dir /secure/lychee-linux-backup --dry-run
npm run db:migrate -- --linux-data /var/lib/vpn-backend --backup-dir /secure/lychee-linux-backup --apply
npm run db:migrate -- --linux-data /var/lib/vpn-backend --backup-dir /secure/lychee-linux-backup --verify
```

通过核验后安装完整的 `dist/linux/`，让服务账户读写 `users.sqlite`、`subscriptions.sqlite`、`logs.sqlite` 及其 WAL，并启动服务。新装可从空数据目录直接启动。已有部署回滚时，停止服务，另存切换后的数据库及 WAL，恢复备份中的 SQLite 文件及旧服务构建，保留原 `config.sqlite` 后重新启动旧版本。恢复后的文件需要原服务账户权限。

旧 KV、旧数据库文件和旧日志表需要留到验收及回滚窗口结束。迁移工具保留这些数据与备份。由维护者独立确认何时清理旧命名空间、`config.sqlite`、用户库旧日志表、订阅库旧正文列及旧导入标记。
