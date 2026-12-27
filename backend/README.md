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

两份 Wrangler 配置指向同一个 Worker，均声明 `USERS_DB` 和 `SUBSCRIPTIONS_DB`。部署前核对目标环境的现有绑定。管理入口、访问令牌和传输密钥由 `ADMIN_PATH`、`ADMIN_TOKEN`、`CLIENT_TRANSPORT_PRIVATE_KEY` Worker Secrets 提供。

管理页面位于 `https://<WORKER_HOST>/<ADMIN_PATH>`，管理 API 通过 `Authorization: Bearer <ADMIN_TOKEN>` 鉴权。[Cloudflare 绑定核对、迁移和部署步骤](docs/storage.md#cloudflare-worker)

## 数据库初始化

Worker 的 `/health` 检查用户库版本与绑定。空用户库通过 `schema.sql` 初始化，当前版本见[用户库结构](docs/storage.md#表结构)。Linux 在启动时应用用户库和订阅库迁移。已有安装先在维护窗口运行独立迁移工具并验证备份。[数据库表结构、旧数据迁移和回滚](docs/storage.md)

## APK 下载配置

在 Lychee Admin 的“客户端管理 → 版本更新”中选择资源来源。`/api/app/update` 向客户端提供 `latestAppVersion` 与最终的 `appDownloadUrl`。

| 来源 | 可用环境 | 生效方式 |
| --- | --- | --- |
| 远程链接 | Worker、Linux | 保存远程配置会立即发布填写的版本和分发策略 |
| Cloudflare R2 | 已配置相应存储的 Worker 或 Linux | 使用 `vMAJOR.MINOR.PATCH/<releaseApkName>` 目录。已有对象须通过后台校验，再显式发布 |
| 本机文件 | Linux | 文件由[独立 Nginx 站点](deploy/linux/lychee-apk-download.nginx.conf)提供，上传、校验和发布分开进行 |

[Release 同步工作流](../.github/workflows/sync-apk-to-r2.yml)只负责复制对象和校验文件。同步到 R2 不会更改后台当前发布。

Worker 部署用 `DOWNLOAD_PROXY_PUBLIC_BASE_URL` 指向当前现有 Worker 公开域名。Linux 若要在管理后台启用 CDN 模式，还需一次性设置 `DOWNLOAD_PROXY_WORKER_ADMIN_URL`（现有 Worker 的 `/<ADMIN_PATH>/api/cdn-proxy-sync` 完整 HTTPS 地址）和 `DOWNLOAD_PROXY_WORKER_ADMIN_TOKEN`（该 Worker 的现有管理令牌）。Linux 默认从管理 API 地址推导公开域名；两者不同时，再设置 `DOWNLOAD_PROXY_PUBLIC_BASE_URL`。这些值不出现在管理页面，日常改源地址只在 Linux 后台保存。相关细节见[存储与部署说明](docs/storage.md#apk-资源来源与安装包管理)。

## 兼容性说明

配套 Android 客户端使用 `POST /api/account/register` 或 `/api/account/login` 获取会话，并用 Access Token 调用 `/api/account/sync`。从旧设备 ID 鉴权迁入会话鉴权时需重新登录。每个账号仅保留一个有效登录会话。部署入口为 `backend/serverless.js`。[本地初始化与升级顺序](docs/client-auth.md#本地初始化和部署顺序)

仍运行旧版 schema v25 的独立 Worker 可以在备份后使用 `migrations/users/0028_remove_guests_legacy.sql` 清理游客并禁止再创建空邮箱账号。该脚本保留 v25 版本号。v38 用户库的设备归属迁移脚本为 `migrations/users/0029_account_device_ip_stats_and_device_cleanup.sql`；正常部署由用户库 schema 迁移器按序应用对应结构改造。

## 用户关联 IP

用户总表通过 `account_device_ip_relations_mb` 的内部主键查询历史关系。当前登录设备取自账户唯一有效会话。[会话替换与升级](docs/device-login-sessions.md)

账户删除级联清理会话、三元关系和流量。

管理 API 支持按 UID、设备 ID 或 IP 分组，并返回三元记录数、去重账户/设备/IP 数、请求/订阅/登录总次数。支持 `deviceId` 精确筛选及稳定分页：

```http
GET /<ADMIN_PATH>/api/ip-relations?uid=<USER_UID>&direction=user
GET /<ADMIN_PATH>/api/ip-relations?deviceId=<DEVICE_ID>&direction=device
GET /<ADMIN_PATH>/api/ip-relations?ip=192.0.2.65&direction=ip
GET /<ADMIN_PATH>/api/ip-relations?limit=50&offset=0
```

IP 查询为默认分组方向，`direction=user` 与 `direction=device` 分别按账户和设备分组；无效 IP、UID 或设备 ID 返回 `400`。

## 环境异常

后台“环境异常”页面按设备汇总官方源请求携带的检测结果。接口参数和策略条件见[官方源环境检测](docs/client-auth.md#官方源环境检测)。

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

完整验证 C++ 与 WebCrypto 互通时，先按[原生测试步骤](../android/docs/encrypted-transport.md#验证-c-与-webcrypto-互通)构建测试程序并设置 `NATIVE_TRANSPORT_TEST_EXE`，再在同一终端运行 `npm test`。缺少该变量时相关测试会跳过。

本地联调前按[加密通信说明](../android/docs/encrypted-transport.md)准备开发密钥，管理页面还需要 `ADMIN_PATH` 和 `ADMIN_TOKEN`。使用空目录启动本地 Worker 时，先将两个 schema 初始化到同一个持久化目录。

```sh
npx wrangler d1 execute USERS_DB --local --file schema.sql --persist-to .wrangler/dev-storage
npx wrangler d1 migrations apply SUBSCRIPTIONS_DB --local --persist-to .wrangler/dev-storage
npm run dev -- --persist-to .wrangler/dev-storage
```

启动后请求 `GET /health`，核对 `bindings.usersDb`、`bindings.subscriptionsDb` 和 `database.initialized`。健康检查仅报告绑定和用户库版本，订阅库还应单独检查迁移结果。

## Worker 部署

`wrangler.jsonc` 与 `wrangler.tiered.jsonc` 指向同一个 `lychee-backend` Worker 和两库资源。维护者按[存储部署手册](docs/storage.md#cloudflare-worker)核对现有 D1 绑定，完成初始化或备份迁移，并在获得发布授权后部署。GitHub Actions 验证本地 D1 迁移、两个 Worker dry-run 和 Linux 构建。

## Linux 独立部署

Linux 版通过 Node.js 与 SQLite 运行共享业务代码。启动会初始化用户库并应用订阅库迁移。已有环境使用维护窗口下的升级命令。[Linux 升级与回滚](docs/storage.md#linux)

需要 Linux x64/ARM64 上可用的 Node.js `22.18.0` 或更新版本。Linux 构建会将服务入口和后台页面资源打包为 `dist/linux/server.mjs`：

```sh
cd backend
npm ci
npm run linux:build
```

新装时把完整的 `dist/linux/` 目录复制到服务器的 `/opt/vpn-backend/dist/linux/`。保留入口文件和 `migrations/subscriptions/` 的相对位置。

在源码目录中可用 `npm run linux:start`。仅复制构建产物时，进入 `/opt/vpn-backend`，从环境文件加载管理路径、管理令牌和客户端传输私钥后，直接运行入口文件。

```sh
export ADMIN_PATH="${ADMIN_PATH:?请先配置后台路径}"
export ADMIN_TOKEN="${ADMIN_TOKEN:?请先配置管理令牌}"
export CLIENT_TRANSPORT_PRIVATE_KEY="${CLIENT_TRANSPORT_PRIVATE_KEY:?请先配置客户端传输私钥}"
export HOST='127.0.0.1'
export PORT='8788'
export LINUX_DATA_DIR='/var/lib/vpn-backend'
node dist/linux/server.mjs
```

`ADMIN_PATH` 只允许 1 到 128 位字母、数字、下划线或连字符；未设置有效后台路径或 `ADMIN_TOKEN` 时服务会拒绝启动。SQLite 数据目录中会生成 `users.sqlite` 和 `subscriptions.sqlite`。默认开发数据目录为 `backend/data/linux`，正式部署建议设置为专用持久化目录并纳入备份。

使用 [systemd 模板](deploy/linux/vpn-backend.service) 时，先核对 Node 路径、`www-data` 附加组和两个可写目录。模板指定 `APK_STORAGE_DIR=/var/lib/lychee-vpn/apk`，目录准备方式见 [prepare-apk-storage.sh](deploy/linux/prepare-apk-storage.sh)。

新装时将 `vpn-backend.service` 安装到 `/etc/systemd/system/`，创建运行用户和组 `vpn-backend`，并创建权限为 `600` 的 `/etc/vpn-backend/backend.env`。环境文件至少包含 `ADMIN_PATH`、`ADMIN_TOKEN` 和 `CLIENT_TRANSPORT_PRIVATE_KEY`。服务默认将数据存放于 `/var/lib/vpn-backend`。确认数据目录归运行用户所有后，运行 `systemctl enable --now vpn-backend.service`。

默认监听地址是 `127.0.0.1:8788`。受信任的本机反向代理应覆盖 `CF-Connecting-IP`。对外部直连请求，Linux 使用 TCP 来源 IP。Linux 和 Worker 每日 `19:00 UTC` 清理过期关联和过期鉴权数据。[Nginx 模板](deploy/linux/vpn-admin.nginx.conf)

Linux 版使用 Node.js 内置的 `node:sqlite`。升级 Node.js 前应先在备份数据上验证兼容性。
