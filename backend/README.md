# 后端

`vpn-backend` 可部署到 Cloudflare Workers 或独立的 Linux/Node.js 环境，随服务提供 Lychee Admin 管理后台。Worker 部署入口为 `serverless.js`。[工程架构](../docs/architecture.md#后端)

Android 和后端使用 `secure-transport-v1`，通过 RSA-OAEP 封装 AES-256-GCM 双向密钥。运行前配置 `CLIENT_TRANSPORT_PRIVATE_KEY`。[加密通信说明](../android/docs/encrypted-transport.md)

客户端用户通过邮箱和密码取得 Opaque Token，后端使用有状态会话验证受保护请求。[客户端鉴权与 API](docs/client-auth.md)

## 目录结构

| 目录 | 职责 |
| --- | --- |
| `serverless.js`、`server/entry/worker/` | Cloudflare Worker 入口及 D1 适配 |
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

客户端上报 `BuildConfig.VERSION_NAME`，后端逐段比较订阅的最低和最高版本。更新接口 `/api/app/update` 返回管理后台配置的 `latestAppVersion` 与 `appDownloadUrl`。[版本管理文档](../docs/version-management.md)

## 客户端应用名单端点

```http
GET /api/app/proxy-packages
```

Worker 固定从上游获取 Android 代理应用包名列表，业务正文为 `text/plain`；上游不可用或名单格式异常时返回 `502`。配置传输密钥后，此接口通过加密入口调用，客户端解密后读取原业务正文。

## Cloudflare 绑定

Worker 绑定 `USERS_DB`、`SUBSCRIPTIONS_DB` 和 `LOGS_DB`。两份 Wrangler 配置沿用同一个 Worker 和用户库。部署时填写实际订阅库和日志库的数据库 ID。管理入口、访问令牌和传输密钥由 `ADMIN_PATH`、`ADMIN_TOKEN`、`CLIENT_TRANSPORT_PRIVATE_KEY` Worker Secrets 提供。后台查询 GitHub Release 默认无需 Token；遇到 API 限额时，可选设置 `GITHUB_TOKEN` Worker Secret。

管理页面位于 `https://<WORKER_HOST>/<ADMIN_PATH>`，管理 API 通过 `Authorization: Bearer <ADMIN_TOKEN>` 鉴权。[Cloudflare 创建绑定、迁移和部署步骤](docs/storage.md#cloudflare-worker)

## 数据库初始化

Worker 的 `/health` 检查用户库版本与绑定。空用户库通过 `schema.sql` 初始化，当前版本为 v42。Linux 在启动时应用用户、订阅和日志库迁移。已有安装先在维护窗口运行独立迁移工具并验证备份。[数据库表结构、旧数据迁移和回滚](docs/storage.md)

## APK 下载配置

管理后台「客户端管理 → 版本更新」支持直连、现有 Worker 通用 CDN 代理、R2 版本化对象和 Linux 本地静态文件。更新 API 始终只向客户端提供 `latestAppVersion` 与最终 `appDownloadUrl`。R2 路径使用 `vMAJOR.MINOR.PATCH/<releaseApkName>`，由现有 Release 同步工作流上传；Linux 本地文件由 [独立 Nginx 站点示例](deploy/linux/lychee-apk-download.nginx.conf) 从 `/var/lib/lychee-vpn/apk/` 提供。

Worker 部署用 `DOWNLOAD_PROXY_PUBLIC_BASE_URL` 指向当前现有 Worker 公开域名。Linux 若要在管理后台启用 CDN 模式，还需一次性设置 `DOWNLOAD_PROXY_WORKER_ADMIN_URL`（现有 Worker 的 `/<ADMIN_PATH>/api/cdn-proxy-sync` 完整 HTTPS 地址）和 `DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN`（该 Worker 的现有管理令牌）。Linux 默认从管理 API 地址推导公开域名；两者不同时，再设置 `DOWNLOAD_PROXY_PUBLIC_BASE_URL`。这些值不出现在管理页面，日常改源地址只在 Linux 后台保存。相关细节见[存储与部署说明](docs/storage.md#apk-下载模式)。

## 兼容性说明

配套 Android 客户端使用 `POST /api/account/register` 或 `/api/account/login` 获取会话，并用 Access Token 调用 `/api/account/sync`。升级安装需要重新登录，旧客户端的设备 ID 同步流程已移除。部署入口为 `backend/serverless.js`。[本地初始化与升级顺序](docs/client-auth.md#本地初始化和部署顺序)

仍运行旧版 schema v25 的独立 Worker 可以在备份后使用 `migrations/users/0028_remove_guests_legacy.sql` 清理游客并禁止再创建空邮箱账号。该脚本保留 v25 版本号。v38 用户库的设备归属迁移脚本为 `migrations/users/0029_account_device_ip_stats_and_device_cleanup.sql`；正常部署由用户库 schema 迁移器按序应用对应结构改造。

## 用户关联 IP

用户总表按 UID 和 IP 汇总显示关联设备数。三元关系明细由 `USERS_DB.account_device_ip_stats_mb` 保存，按 `(user_uid, device_id, ip)` 独立累计请求、订阅及登录次数。只记录成功请求的可信账户、当前绑定设备和规范化 IP；IPv4、IPv6 映射地址会规范化，不信任 `X-Forwarded-For`。

关联写入、聚合和查询不依赖系统日志。关闭日志、清理历史日志或 LOGS_DB 不可用都不会影响统计。删除用户会保留安全关联历史，并显示“已删除”；用户流量、会话、设备限制和公告已读数据按用户生命周期级联清理。

管理 API 支持按 UID、设备 ID 或 IP 分组，并返回三元记录数、去重账户/设备/IP 数、请求/订阅/登录总次数。支持 `deviceId` 精确筛选及稳定分页：

```http
GET /<ADMIN_PATH>/api/ip-relations?uid=<USER_UID>&direction=user
GET /<ADMIN_PATH>/api/ip-relations?deviceId=<DEVICE_ID>&direction=device
GET /<ADMIN_PATH>/api/ip-relations?ip=192.0.2.65&direction=ip
GET /<ADMIN_PATH>/api/ip-relations?limit=50&offset=0
```

IP 查询为默认分组方向，`direction=user` 与 `direction=device` 分别按账户和设备分组；无效 IP、UID 或设备 ID 返回 `400`。
## 环境异常

后台“环境异常”页面展示客户端检测上报。

## 订阅分组

订阅按分组管理。管理员可以创建分组、调整订阅顺序，并设置分组权限。每条远程订阅可单独设置自动更新和缓存时间，自动更新默认关闭。

使用“新建订阅”在当前分组创建空订阅，再编辑名称、远程地址或本地节点内容。远程订阅仍由服务端在更新时拉取并转换为客户端 URI。

订阅库继续使用现有分组权限迁移。此前禁止正式账号访问的分组会保持关闭。旧正文与缓存按存储手册导入分块快照，维护者完成核验后再切换 Worker。

## 本地验证

使用 Node.js 22.18 或更新版本，推荐 Node.js 24。从仓库根目录进入 `backend/` 后运行：

```sh
npm ci
npm test
npm run build:tiered
npm run linux:build
```

`npm test` 验证架构边界、严格类型、主 Worker dry-run 和本地 Worker 与 SQLite 集成。两种 Worker 构建均为 dry-run。Wrangler 将类型生成到 `.wrangler/worker-configuration.d.ts`。Worker 与 Linux 构建共用 `scripts/build-admin-ui.mjs`，将管理页面及浏览器模块打包进服务。

使用空目录启动本地 Worker 时，先将三个 schema 初始化到同一个持久化目录：

```sh
npx wrangler d1 execute USERS_DB --local --file schema.sql --persist-to .wrangler/dev-storage
npx wrangler d1 migrations apply SUBSCRIPTIONS_DB --local --persist-to .wrangler/dev-storage
npx wrangler d1 migrations apply LOGS_DB --local --persist-to .wrangler/dev-storage
npm run dev -- --persist-to .wrangler/dev-storage
```

## Worker 部署

`wrangler.jsonc` 与 `wrangler.tiered.jsonc` 指向同一个 `lychee-backend` Worker 和三库资源。维护者按[存储部署手册](docs/storage.md#cloudflare-worker)填写订阅库和日志库 ID，完成初始化或备份迁移，并在获得发布授权后部署。GitHub Actions 验证本地 D1 迁移、两个 Worker dry-run 和 Linux 构建。

## Linux 独立部署

Linux 版通过 Node.js 与 SQLite 运行共享业务代码。启动会初始化用户库并应用订阅及日志库迁移。已有环境使用维护窗口下的升级命令。[Linux 升级与回滚](docs/storage.md#linux)

需要 Linux x64/ARM64 上可用的 Node.js `22.18.0` 或更新版本。Linux 构建会将服务入口和后台页面资源打包为 `dist/linux/server.mjs`：

```sh
cd backend
npm ci
npm run linux:build
```

新装时把完整的 `dist/linux/` 目录复制到服务器的 `/opt/vpn-backend/dist/linux/`。该目录包含运行入口、订阅迁移和日志迁移 SQL。

准备环境变量后可直接启动：

```sh
export ADMIN_PATH='替换成随机后台路径'
export ADMIN_TOKEN='替换成高强度管理令牌'
export HOST='127.0.0.1'
export PORT='8788'
export LINUX_DATA_DIR='/var/lib/vpn-backend'
npm run linux:start
```

`ADMIN_PATH` 只允许 1 到 128 位字母、数字、下划线或连字符；未设置有效后台路径或 `ADMIN_TOKEN` 时服务会拒绝启动。SQLite 数据目录中会生成 `users.sqlite`、`subscriptions.sqlite` 和 `logs.sqlite`。默认开发数据目录为 `backend/data/linux`，正式部署建议设置为专用持久化目录并纳入备份。

新装时将 `vpn-backend.service` 安装到 `/etc/systemd/system/`，创建运行用户和组 `vpn-backend`，并创建权限为 `600` 的 `/etc/vpn-backend/backend.env`。环境文件至少包含 `ADMIN_PATH`、`ADMIN_TOKEN` 和 `CLIENT_TRANSPORT_PRIVATE_KEY`。后台查询 GitHub Release 默认无需 Token；遇到 API 限额时，可选在该环境文件中设置 `GITHUB_TOKEN`。服务默认将数据存放于 `/var/lib/vpn-backend`。确认数据目录归运行用户所有后，运行 `systemctl enable --now vpn-backend.service`。[systemd 单元模板](deploy/linux/vpn-backend.service)

默认监听地址是 `127.0.0.1:8788`。受信任的本机反向代理应覆盖 `CF-Connecting-IP`。对外部直连请求，Linux 使用 TCP 来源 IP。Linux 和 Worker 每日 `19:00 UTC` 清理系统日志和过期鉴权数据。[Nginx 模板](deploy/linux/vpn-admin.nginx.conf)

Linux 版使用 Node.js 内置的 `node:sqlite`，该 API 在 Node.js 文档中仍标记为实验性；升级 Node.js 前应先在备份数据上验证兼容性，参见 [Node.js SQLite 文档](https://nodejs.org/api/sqlite.html)。Cloudflare Worker 的 `serverless.js`、Wrangler 配置和部署方式继续用于原有 Worker 环境。
