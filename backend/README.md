# Lychee Server

`lychee-server` TypeScript 后端可部署到 Cloudflare Workers 或独立的 Linux/Node.js 环境，随服务提供 `Lychee Admin` 管理后台。Worker 部署入口为 `serverless.js`。平台适配器、业务模块和 Web 管理页的代码位置见[工程架构](../docs/architecture.md#后端)。

Android 的业务接口使用 native AES-256-GCM 双向加密。新版后端兼容旧客户端协议和 Lychee 协议；先部署支持双协议的后端，再发布新版客户端。配置 `CLIENT_TRANSPORT_PRIVATE_KEY` Secret / 环境变量的步骤见 [加密通信说明](../android/docs/encrypted-transport.md)。

## 目录结构

| 目录 | 职责 |
| --- | --- |
| `serverless.js`、`server/entry/worker/` | Cloudflare Worker 入口及 D1/KV 适配 |
| `server/entry/linux/` | Node.js HTTP 服务与 SQLite 适配 |
| `server/app/`、`server/middleware/` | 请求处理链、路由组装和观测 |
| `server/modules/` | 业务接口、流程、规则和仓储 |
| `server/infrastructure/`、`server/shared/` | 可移植存储、数据库引导、HTTP、加密传输和公共工具 |
| `admin-ui/` | Web 管理模块、布局、ES Modules 及页面资源组装 |
| `contracts/` | 两端共享的管理 API 契约 |
| `tests/`、`scripts/architecture/` | 回归测试和依赖检查 |
| `migrations/`、`schema.sql` | 数据库迁移及用户库 schema 副本 |

[后台架构](docs/architecture.md) · [模块边界](docs/module-boundaries.md)

## 客户端版本兼容

客户端通过 `BuildConfig.VERSION_NAME` 上报应用版本。后端按版本段比较更新版本和订阅最低/最高版本，并将历史 CalVer `26.12.*` 排在新 SemVer 之前。为让旧版更新检查器发现新 APK，未携带 `clientVersion` 的 `/api/app/update` 请求会收到兼容别名 `27.0.0`；新客户端携带该参数并收到配置中的真实 SemVer。`latestAppVersion` 是独立的线上管理配置，不由客户端构建自动修改。版本命名、发布对齐和 R2 固定下载地址规则见[版本管理文档](../docs/version-management.md)。

## 客户端应用名单端点

```http
GET /api/app/proxy-packages
```

Worker 固定从上游获取 Android 代理应用包名列表，业务正文为 `text/plain`；上游不可用或名单格式异常时返回 `502`。配置传输密钥后，此接口通过加密入口调用，客户端解密后读取原业务正文。

## Cloudflare 绑定

- KV 命名空间绑定：`CONFIG`
- D1 数据库绑定：`USERS_DB`
- Worker Secret：`ADMIN_PATH`、`ADMIN_TOKEN`、`CLIENT_TRANSPORT_PRIVATE_KEY`。

管理后台地址：

```text
https://<WORKER_HOST>/<ADMIN_PATH>
```

管理 API 需要携带：

```http
Authorization: Bearer <ADMIN_TOKEN>
```

## 数据库初始化

首次访问 `/health` 或任意账户接口时，Worker 会检查并初始化 D1 schema。当前用户数据库 schema 版本为 `31`。升级至 v28 会删除邮箱为空的游客账号及其流量、IP 和账号关联记录，并保留设备记录和封禁信息；部署前应备份用户数据库。后台账号身份只有真人和机器人，新账号及历史未标记账号默认按真人处理，身份标记不会下发到客户端。

如果绑定的 D1 已有数据但缺少版本标记，Worker 会拒绝自动覆盖，并返回 `users_db_unversioned_schema_detected`，请先备份并完成迁移。

## 兼容性说明

`POST /api/account/register` 使用设备信息、邮箱、密码和可选注册码直接创建账号；`POST /api/account/sync` 只同步已登录设备，不创建账号。旧客户端以无凭据的 `/api/account/register` 同步现有正式账号仍受支持，但旧版游客注册和游客绑定注册流程已移除，新用户需要更新客户端。部署时仍指向 `backend/serverless.js`。

仍运行旧版 schema v25 的独立 Worker 可以在备份后使用 `migrations/users/0028_remove_guests_legacy.sql` 清理游客并禁止再创建空邮箱账号。该脚本保留 v25 版本号，后续升级到当前 Worker 时仍会按序执行正式迁移。

## 用户关联 IP

后台不再提供单独的“IP 与用户”菜单；用户总表新增“关联 IP”列，可搜索并查看每个用户近期使用过的 IP。多条 IP 默认折叠展示，展开后可查看完整列表，CSV 导出也包含关联 IP。

关联关系独立写入 `user_ip_links_mb`，不依赖网络日志开关、日志记录时段或日志保留期。对成功响应（2xx）且已识别出用户身份的请求，Worker 会读取可信入口的 `CF-Connecting-IP` 并自动记录；同一用户和 IP 聚合保存首次/最近访问时间及请求、订阅和密码登录次数。IPv6 等价写法与 IPv4 映射地址会规范化，不信任 `X-Forwarded-For`。用户列表按最近访问时间排列关联 IP。

历史 IP 关系查询 API 仍保留以兼容已有调用，查询数据仍从 `system_logs_mb` 聚合；用户总表展示的关联 IP 使用上述独立汇总表。

管理 API 均需要管理员鉴权：

```http
GET /<ADMIN_PATH>/api/ip-relations?ip=192.0.2.65
GET /<ADMIN_PATH>/api/ip-relations?uid=<USER_UID>
GET /<ADMIN_PATH>/api/ip-relations?limit=50&offset=0
```

`ip` 和 `uid` 可组合筛选；无效参数返回 `400`。统计范围仅覆盖当前保留的日志，不从旧关联表或已过期数据补齐。删除用户后，保留期内日志中的 UID 与 IP 关联仍可见，账户状态显示“已删除”。系统日志新增用户 UID、设备 ID 和身份来源，可按 UID 或设备 ID 搜索，详情中可查看这些字段。

## 环境异常

后台“环境异常”页面展示客户端检测上报。

## 订阅分组

订阅按分组管理。管理员可以创建分组、调整订阅顺序，并设置分组权限。每条远程订阅可单独设置自动更新和缓存时间，自动更新默认关闭。

使用“新建订阅”在当前分组创建空订阅，再编辑名称、远程地址或本地节点内容。远程订阅仍由服务端在更新时拉取并转换为客户端 URI。

订阅数据库迁移 `0009_remove_account_type_access.sql` 移除不再使用的账户类型字段；之前禁止正式账号访问的分组会保留为关闭状态。为支持平滑升级，新版 Worker 可以在迁移前后读写订阅数据库。请先发布新版 Worker，确认运行正常并备份数据库，再执行该迁移。迁移后如需回滚至不支持该迁移的旧版 Worker，须先恢复迁移前的订阅数据库备份。

## 本地验证

使用 Node.js 22.18 或更新版本，推荐 Node.js 24。首次安装后生成与 Wrangler 配置匹配的 Workers 类型：

```powershell
cd backend
npm.cmd ci
npm.cmd run types
npm.cmd run typecheck
npm.cmd run architecture
npm.cmd test
npm.cmd run build:tiered
npm.cmd run linux:build
npm.cmd run dev
```

`npm test` 先运行架构检查、严格类型检查和主 Worker dry-run，再运行规则测试及本地 Worker 集成测试。`npm run build` 单独检查并打包主 Worker，`npm run build:tiered` 检查并打包分级 Worker；两者均不发布。测试使用临时的本地 D1/KV 数据。

类型文件生成于被 Git 忽略的 `.wrangler/worker-configuration.d.ts`；修改 Wrangler 绑定、模块规则或兼容日期后，重新运行 `npm run types`。实际部署前请运行对应的 build 命令，因为直接调用 `wrangler deploy` 只转译 TypeScript，不执行 `tsc` 类型检查。

Wrangler 与 Linux 构建调用 `scripts/build-admin-ui.mjs`，从 `admin-ui/app/main.client.js` 生成内嵌的 ES Module。HTML、CSS 和生成的 `*.client.js` 文件以文本资源导入。

## Worker 部署

`wrangler.jsonc` 与 `wrangler.tiered.jsonc` 中的 Worker 名称现在是 Lychee 迁移目标。部署前先完成[品牌迁移说明](../docs/brand-migration.md)中的线上资源核对；尤其要确认新名称不会建立替代生产 Worker。KV/D1 绑定 ID 保持原值，已有后台配置和用户数据继续沿用。首次部署时设置管理入口、令牌及[客户端传输密钥](../android/docs/encrypted-transport.md)。

```powershell
npx.cmd wrangler secret put ADMIN_PATH --config wrangler.jsonc
npx.cmd wrangler secret put ADMIN_TOKEN --config wrangler.jsonc
npx.cmd wrangler deploy --config wrangler.jsonc
```

后台状态迁移到 `lychee:` KV 键；读取时兼容旧键，写入新键并保留旧快照。客户端协议也保留旧版只读兼容配置。完整步骤见[品牌迁移说明](../docs/brand-migration.md)。

## 独立配置 Worker

隔离部署配置位于 `wrangler.tiered.jsonc`，绑定独立的 `CONFIG` KV、`USERS_DB` 用户库和 `SUBSCRIPTIONS_DB` 订阅库。后台按分组配置权限。客户端接口按设备 ID 返回已筛选的订阅列表，下载时再次校验权限。账号身份及分组权限规则仅供服务端使用。

部署此项目：

```powershell
npx.cmd wrangler d1 migrations apply SUBSCRIPTIONS_DB --remote --config wrangler.tiered.jsonc
npx.cmd wrangler deploy --config wrangler.tiered.jsonc
npx.cmd wrangler secret put ADMIN_PATH --config wrangler.tiered.jsonc
npx.cmd wrangler secret put ADMIN_TOKEN --config wrangler.tiered.jsonc
```

## Linux 独立部署

Linux 版使用 Node.js 运行同一套路由、管理后台和业务代码，数据保存在本机 SQLite，与 Cloudflare Worker 的 D1/KV 完全分开。首次启动会初始化用户 schema，并将 `migrations/subscriptions/` 中的订阅数据库迁移按序应用到本机数据库；它不会自动导入 Worker 里的用户、订阅或后台配置。

需要 Linux x64/ARM64 上可用的 Node.js `22.18.0` 或更新版本。Linux 构建会将服务入口和后台页面资源打包为 `dist/linux/server.mjs`：

```sh
cd backend
npm ci
npm run linux:build
```

新装时把完整的 `dist/linux/` 目录复制到服务器的 `/opt/lychee-server/dist/linux/`。该目录包含运行入口和订阅迁移 SQL。

准备环境变量后可直接启动：

```sh
export ADMIN_PATH='替换成随机后台路径'
export ADMIN_TOKEN='替换成高强度管理令牌'
export HOST='127.0.0.1'
export PORT='8788'
export LINUX_DATA_DIR='/var/lib/lychee-server'
npm run linux:start
```

`ADMIN_PATH` 只允许 1 到 128 位字母、数字、下划线或连字符；未设置有效后台路径或 `ADMIN_TOKEN` 时服务会拒绝启动。SQLite 数据目录中会生成 `users.sqlite`、`subscriptions.sqlite` 和 `config.sqlite`。默认开发数据目录为 `backend/data/linux`，正式部署建议设置为专用持久化目录并纳入备份。

新装时将 [systemd 单元模板](deploy/linux/lychee-server.service) 安装到 `/etc/systemd/system/`，创建运行用户和组 `lychee-server`，并创建权限为 `600` 的 `/etc/lychee-server/backend.env`。环境文件至少包含 `ADMIN_PATH`、`ADMIN_TOKEN`、`HOST=127.0.0.1`、`PORT=8788` 和 `LINUX_DATA_DIR=/var/lib/lychee-server`。确认数据目录归运行用户所有后，运行 `systemctl enable --now lychee-server`。已有 Linux 实例请先按[品牌迁移说明](../docs/brand-migration.md)备份并迁移 SQLite 文件；不要直接在旧服务仍运行时启动新单元。

默认监听地址是 `127.0.0.1:8788`，可配合 [Nginx 模板](deploy/linux/vpn-admin.nginx.conf) 使用。若需要在管理后台保留客户端真实 IP，代理需设置可信的 `CF-Connecting-IP` 请求头。Linux 版会按 Worker 的每日 `19:00 UTC` 定时规则清理系统日志。

Linux 版使用 Node.js 内置的 `node:sqlite`，该 API 在 Node.js 文档中仍标记为实验性；升级 Node.js 前应先在备份数据上验证兼容性，参见 [Node.js SQLite 文档](https://nodejs.org/api/sqlite.html)。Cloudflare Worker 的 `serverless.js`、Wrangler 配置和部署方式继续用于原有 Worker 环境。
