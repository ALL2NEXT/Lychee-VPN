# 后端存储与升级

Worker 使用 Cloudflare D1，Linux 使用 Node.js 内置 SQLite。两端通过 `Database` 和 `PreparedStatement` 访问同一套业务表。Linux 为每个库维护一条连接，使用 WAL、外键和 5 秒忙等待。Worker 从 D1 主库读取注册策略，注册批处理在写入用户前再次验证当前策略。

## 表结构

### USERS_DB · users.sqlite

用户库 schema 为 v45。下表列出全部运行时表，DDL 包含完整字段、约束、索引及触发器。[用户库 schema.sql](../schema.sql) · [迁移实现](../server/infrastructure/storage/user-schema.ts)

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
| `app_update_settings` | 单行更新配置，保存当前来源与版本、上次保存的远程版本和源 URL、托管对象引用、操作租约及 CDN 同步记录。客户端 URL 在运行时生成 |
| `download_proxy_authorizations` | 单行、最小化的 Worker 远程代理授权状态，供独立 Linux USERS_DB 同步使用；不覆盖 Worker 自身发布配置 |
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

v42 将旧更新 URL 迁移到四种下载模式。v43 将其收敛为 `remote|managed`：`direct_url` 成为远程直连，`cdn_proxy_url` 成为带 CDN 开关的远程资源，`r2` 和 `local_file` 成为托管资源。迁移会保留当前生效版本与来源；不一致的远程双 URL 存入 `migration_legacy_json` 并标记冲突。旧 R2 或 Linux 发布保留原公开基址作为临时分发回退，同时标记 `managed_migration_pending`；不会将远程对象冒充本地文件，也不会自动搬运或删除文件。管理员完成真实存储校验并发布托管 APK 后，回退状态清除。新表还包含发布操作锁和单独的 `download_proxy_authorizations` 行，后者仅保存 Linux 管理端授权给 Worker 的远程代理资源，不覆盖 Worker 自身设置。

v44 在 USERS_DB 增加 `remote_app_version` 和 `cdn_proxy_pending_sync_key`。当前发布为远程资源时回填远程版本。发布托管资源后仍保留已保存的远程版本、源 URL 和 CDN 开关。同步尝试记录随发布设置的原子写入清除，客户端接口保持原结构。

v45 将资源来源与分发策略拆分为独立字段：`resource_source` 为 `remote_url|r2|local_file`，`distribution_strategy` 为 `direct|cdn_proxy`。Linux 可从本地文件系统或 R2 选择资源，Worker 使用 R2；两端均保留直接分发与 CDN 代理选项。迁移从旧来源字段恢复可确认的来源和 CDN 策略，无法确认的托管来源标记为 `resource_source_migration_pending`，等待管理员选择真实来源并重新发布。Linux 的 Worker 代理授权增加来源、对象身份、SHA-256、ETag、修改时间和大小字段，用于绑定实际资源；客户端更新响应保持不变。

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

现有 Worker 的 USERS_DB 结构升级需在部署依赖新结构的 Worker 之前执行对应用户库 SQL 迁移。确认远端 schema 版本和三个库的 bookmark 后，仅执行尚未应用的对应迁移，再核对版本及外键。v43 环境从 0034 开始；v44 环境只执行 0035。

```sh
npx wrangler d1 execute USERS_DB --remote --file migrations/users/0033_app_update_resource_modes.sql --config wrangler.jsonc --yes
npx wrangler d1 execute USERS_DB --remote --file migrations/users/0034_app_update_release_state.sql --config wrangler.jsonc --yes
npx wrangler d1 execute USERS_DB --remote --file migrations/users/0035_app_update_resource_source.sql --config wrangler.jsonc --yes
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

## APK 资源来源与安装包管理

`USERS_DB.app_update_settings` 保存当前发布的来源（`remote_url|r2|local_file`）、分发策略（`direct|cdn_proxy`）、最新版本和托管对象引用，同时保留上次保存的远程版本及源 URL。Linux 可选择本地文件或 R2；Worker 使用 R2。`/api/app/update` 和 `/api/client` 仍只返回现有客户端字段 `latestAppVersion`、`appDownloadUrl`。APK 对象使用 `android/branding.properties` 生成的文件名，并沿用 `vMAJOR.MINOR.PATCH/<releaseApkName>` 目录。

- **远程资源**：管理员保存一个 HTTP/HTTPS 源文件 URL。关闭 CDN 时客户端直接访问该 URL，APK 不经过业务后端。开启 CDN 时复用现有 Worker `/download/v<version>/<resource-id>/<releaseApkName>` 代理，URL 切换不会清除源地址。GitHub Release 查询和附件选择与 CDN 开关无关。Worker 会校验公网地址、重定向、Range 和缓存条件。
- **托管资源**：Worker 自动使用配置的 R2 Binding，Linux 自动使用本地文件系统。后台列出实际版本目录中的 APK；R2 的计数和空间仅统计本系统管理的 APK 对象，Linux 另显示底层文件系统可用空间。`latest/` 不作为历史包列出。
- **显式发布**。管理员分片上传并校验 APK 后，可单独发布。服务端读取真实 manifest，验证包名、版本、版本代码、APK v2/v3 签名和配置的证书指纹，并计算整文件 SHA-256。校验记录绑定对象路径、大小、资源代次、ETag 和校验策略。发布前只重新核对这些元数据及现有校验记录。当前发布包不能删除，版本回退需要确认。

两端均采用最大 8 MiB 的上传分片，并可通过 `APK_MAX_FILE_BYTES` 将 1 GiB 的文件上限调低。Worker 在现有私有 `APK_STAGING_BUCKET` 完成 R2 Multipart Upload，校验通过后以条件写入流式复制到正式路径。Linux 写入 `/var/lib/lychee-vpn/apk/.uploads`，校验通过后以排他链接提交 APK。两端同时写入 `.sha256` 伴随文件，已存在版本的 APK 保持原样。取消和完成会清理暂存文件，新建上传时会清扫过期暂存。现有 staging bucket 可对 `uploads/` 配置一天后中止未完成的 Multipart Upload 和过期完成的暂存对象规则，处理连接断开后的残留。

校验清单只读取 R2 的列表元数据或 Linux 文件属性及简短的 `.validation` 伴随记录。记录由服务端签名校验流程写入。R2 使用对象代次与 ETag，Linux 使用设备号、inode 和纳秒级修改时间与状态变更时间。证书、策略或对象变化后，需要重新校验。

已发布托管对象的分发地址解析会重新比对当前对象身份、大小、可信校验记录和已发布 SHA-256；仅查询元数据，不在客户端更新请求中读取完整 APK 或重算摘要。对象缺失或身份、大小、摘要不匹配时，更新接口不返回托管下载地址，后台显示异常并要求重新校验、显式重新发布。系统不删除异常对象，也不自动切换下载源。公开地址或 CDN 缓存一旦已分发，不能由此检查假定为已撤销。

Worker R2 配置不保存在账户设置中。`APK_BUCKET` 必须绑定到现有存放版本化 APK 的 bucket；`R2_PUBLIC_BASE_URL` 指向一次性设置的公开自定义域名。上传还要求 `APK_STAGING_BUCKET` 指向已有的私有暂存 bucket。不要为了本功能新建 bucket；若只能复用同一个 bucket，必须在其公开域名上阻断 `/uploads/*`。`APK_SIGNING_CERT_SHA256` 是 APK 签名证书 DER 编码的 SHA-256 指纹，不是私钥。缺少目标 R2 binding 时远程模式继续运行，托管上传/发布保持不可用；没有配置正式公开 URL 时可以检查对象，但不能发布。

Linux 可选配置 R2 S3 兼容存储，独立于本地文件系统适配器。设置 `R2_ACCOUNT_ID`、`R2_BUCKET`、`R2_ACCESS_KEY_ID` 和 `R2_SECRET_ACCESS_KEY` 后，Linux 管理 API 才提供 R2 资源；需要上传时还要设置 `R2_STAGING_BUCKET`，并将其保留为私有暂存 bucket。`R2_PUBLIC_BASE_URL` 必须是已配置的规范化公开分发基址；Linux 托管本地文件使用 `APK_PUBLIC_BASE_URL`，本地路径使用 `APK_STORAGE_DIR`。`APK_SIGNING_CERT_SHA256` 和 `APK_MAX_FILE_BYTES` 分别控制签名证书校验与上传大小上限。值应来自现有 Cloudflare 账户、bucket 和域名配置，不要填写示例值或为本功能创建资源。缺少 R2 配置只会让 R2 托管来源不可用，远程资源和已配置的本地文件来源仍可使用。

当前仓库的 `wrangler.jsonc` 和 `wrangler.tiered.jsonc` 都没有声明 `r2_buckets`，仓库中也没有现有 APK bucket 的名称；因此本地 dry-run 不包含 R2 bindings，无法据此确认线上 Worker 的 R2 配置。启用或部署托管 R2 前，维护者需将实际已存在的 bucket 名称配置到两份 Wrangler 文件；本次不添加占位名称、不创建资源，也未检查或修改线上配置。

现有 GitHub Actions 上传的版本对象会出现在清单中；只有通过服务端校验并记录结果的对象才可发布。历史对象及 Actions 新同步的对象通常显示待校验，可在列表中点击「校验」。`.sha256` 伴随文件用于核对内容摘要。清单排除 `latest/`。

Linux 使用 `node:crypto` 从文件流计算完整 SHA-256。Worker 对最多 1 MiB 的文件使用原生 `crypto.DigestStream`。更大的文件通过多次管理员请求续算，每次读取至多一个 1 MiB 签名分块，同时借助锁定版本的 `@noble/hashes` 续算整文件 SHA-256。R2 保存有界、中途可重试的校验状态。签名分块与证书验签仍用 Web Crypto。Worker 限定 ZIP 中央目录为 1 MiB、条目为 12,000、签名块为 2 MiB、manifest 为 256 KiB。当前策略校验固定证书，不支持签名密钥轮换。结构超出范围、校验失败或执行中断时，记录显示待校验或校验失败。

Worker 校验接口逐次返回已处理摘要分段字节数、对象总字节数和 `preparing`、`hashing`、`finalizing` 或 `complete` 阶段；管理页只按这些实际值更新进度。续算状态绑定对象身份、大小、校验策略、证书和版本，使用 R2 ETag 条件写入以拒绝并发覆盖，闲置 7 天后重新准备。管理页只对瞬时网络或服务错误做最多 4 次指数退避重试；进度连续不变或请求总数到达上限时停止，并保留有效检查点供管理员继续校验。

Workers Free 每个 HTTP 请求 CPU 额度为 10 ms，内存为每个 isolate 128 MB。文档列出每次调用 50 次子请求以及内部服务单独的额度。HTTP 请求可随客户端连接继续，`waitUntil()` 在响应或断开后最多延长 30 秒。本地 workerd 对 54,295,488 字节的 4.4.3 APK 使用 7 个上传分片和 57 次校验请求，完整摘要与 Node.js 原生结果一致。一次续算读取对象身份、读取并更新校验状态，以及读取一个 R2 范围。R2 的 List/Put 计入 A 类，Head/Get 计入 B 类。真实 Free Worker 的 CPU 和 R2 时延待验证。[Workers 限制](https://developers.cloudflare.com/workers/platform/limits/) · [R2 计费](https://developers.cloudflare.com/r2/pricing/) · [APK 签名 v2](https://source.android.com/docs/security/features/apksigning/v2)

Linux 部署需要设置：

```ini
APK_STORAGE_DIR=/var/lib/lychee-vpn/apk
APK_PUBLIC_BASE_URL=https://download.example.com
APK_SIGNING_CERT_SHA256=<APK 签名证书的 SHA-256 指纹>
# 可选，范围为 64 KiB 到 1 GiB；不配置时为 1 GiB。
APK_MAX_FILE_BYTES=1073741824
```

`deploy/linux/prepare-apk-storage.sh` 由运维人员在 VPS 上以 root 手动运行一次：APK 目录为 `vpn-backend:www-data`、目录模式 `2750`，私有 `.uploads` 目录为 `vpn-backend:vpn-backend`、模式 `0700`。systemd 仍启用 `ProtectSystem=strict`，只增加 APK 目录到 `ReadWritePaths`，并把 `www-data` 加入服务补充组；Nginx 只读版本化 APK 和伴随文件，继续提供 Range 请求。安装 unit 变更后由运维人员执行 systemd reload/restart；本次开发没有执行部署脚本或线上变更。

Linux 若启用 CDN 代理，还需连接现有 Worker：

Worker Wrangler 配置中的 `DOWNLOAD_PROXY_PUBLIC_BASE_URL` 是一次性可信公开地址，当前值沿用现有 Worker 路由域名。部署到其他现有 Worker 域名时，应在 Wrangler vars 中将其设为该域名的 origin。两份 Wrangler 配置同时启用 `global_fetch_strictly_public`，使出站 Fetch 按公网路由处理，避免同区请求绕过 Worker 路由与安全规则。此设置会让请求同区地址走公共入口；下载源不要指向当前 Worker 的下载路由。

Linux 使用独立 SQLite USERS_DB 时，还需一次性配置 Worker 同步连接：

```ini
DOWNLOAD_PROXY_WORKER_ADMIN_URL=https://<WORKER_HOST>/<WORKER_ADMIN_PATH>/api/cdn-proxy-sync
DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN=<WORKER_ADMIN_TOKEN>
# 可选；默认从上述管理 API 地址取 origin。
DOWNLOAD_PROXY_PUBLIC_BASE_URL=https://<WORKER_DOWNLOAD_HOST>
```

Worker 同步接口只返回 Wrangler 中配置的规范化公开分发基址，不采信请求 Host。Linux 在写入 Worker 代理授权之前，核对该值与自己的 `DOWNLOAD_PROXY_PUBLIC_BASE_URL`（或从 Worker 管理接口推导出的默认 origin）中的协议、主机名和有效端口；不一致时同步失败并保留现有 pending sync key，直到配置一致后重试。

`DOWNLOAD_PROXY_WORKER_ADMIN_URL` 必须指向现有 Worker 的 HTTPS 管理接口，令牌复用该 Worker 的 `ADMIN_TOKEN`。同步接口只写入 Worker USERS_DB 的独立 `download_proxy_authorizations` 行，字段仅包括启用状态、版本、远程源、资源标识和同步校验值。Linux 在当前发布切换前同步 Worker 授权，先将待同步标识写入本地 USERS_DB。授权成功后，本地在同一条更新中提交发布状态和同步标识。如果同步或本地提交中断，下次更新会按已知的旧标识及待同步标识恢复，再提交新设置。各项发布写入由可过期的操作租约保护，过期持有者的提交会被拒绝。Worker 自身发布和 Linux 托管路径独立管理。Linux 本身不代理 APK；Nginx 与 DNS/CDN 负责托管包下载。Worker 管理后台与 Linux 后台不需要重复填写来源链接。

Worker CDN 代理只向上游转发下载所需的 Range 和 If-Range，并逐跳检查手动重定向地址。命中后由 Cloudflare Cache API 原生读取 Range，If-Range 使用缓存对象的 ETag 或 Last-Modified 判断。源站返回完整文件时保留 200。仅完整、有已知大小且符合上游缓存条件的 ZIP/APK 响应进入缓存，签名到期时间约束 TTL。版本与完整源 URL 的摘要继续隔离缓存对象。

已知大小超过 512 MiB 或大小未知时流式回源。缓存与客户端共享有背压的流，已知长度使用 `FixedLengthStream`，缓存写入失败或阻塞时退出缓存分支。客户端取消及源站流空闲超时均终止读取。`X-Lychee-Cache` 区分 `HIT`、`MISS` 与 `BYPASS`，`MISS` 表示已尝试填充。Cloudflare Cache API 按数据中心缓存。真实边缘命中率、上游吞吐量和负载限制需要在部署后测量。[Cloudflare Cache API](https://developers.cloudflare.com/workers/runtime-apis/cache/) · [FixedLengthStream](https://developers.cloudflare.com/workers/runtime-apis/streams/transformstream/)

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
