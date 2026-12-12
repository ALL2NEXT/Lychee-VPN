# 后台源码架构

后台是模块化单体。Cloudflare Worker 和 Linux 入口适配数据库及 HTTP 运行环境，业务代码、管理页面和 API 契约由两端共享。

| 路径 | 职责 |
| --- | --- |
| `server/entry/worker/`、`serverless.js` | Worker 入口、D1 绑定适配、定时任务 |
| `server/entry/linux/` | Node.js HTTP 服务、SQLite 连接、启动迁移及服务生命周期 |
| `server/app/` | 客户端传输、业务路由、管理页面资源和多模块 API 组装 |
| `server/middleware/` | 会话认证、请求级观测和身份关联 |
| `server/modules/` | 账户、设备、会话、注册、会员、公告、流量、安全、订阅、配置（含 APK 管理）、日志和统计 |
| `server/infrastructure/`、`server/shared/` | 数据库契约、用户库 schema、加密传输、HTTP 和共享业务值 |
| `admin-ui/` | Web 管理页面、模块状态、会话和浏览器构建 |
| `contracts/` | 管理 API 的共享路径和其他线协议常量 |
| `migrations/`、`schema.sql` | 订阅库和日志库迁移、空用户库的可执行 DDL |
| `scripts/storage/` | 独立的备份、迁移、重试及核验工具 |
| `scripts/architecture/`、`tests/` | 模块边界检查、业务回归和双环境验证 |

`app/bootstrap.ts` 组装客户端加密传输、请求观测和业务路由。`app/admin-ui.ts` 集成管理页面。Wrangler 和 Linux 构建共用 `scripts/build-admin-ui.mjs`。Linux 产物包含 `dist/linux/server.mjs` 与订阅、日志两组迁移 SQL。

## 数据库所有权

- `USERS_DB` 保存账号、设备、会话、注册、VIP、用户流量、用户 IP 关联、公告及应用设置。注册使用同一批处理核对当前策略、创建用户、核销注册码、绑定设备和签发会话。设备额度、会话刷新、账号复核和 VIP 兑换沿用各自的用户库事务。
- `SUBSCRIPTIONS_DB` 保存分组、访问条件、来源、版本、正文分块、远程缓存和刷新租约。正文与新版本同批提交。目录只读取元数据，并调度已获授权的到期来源。订阅下载再次校验权限。
- `LOGS_DB` 保存网络日志、详细正文和采集策略。请求观测复用同一份策略，日志故障由观测层隔离。用户 IP 关联独立采集及查询。

`GET/PUT /<ADMIN_PATH>/api/state` 在应用层组合订阅目录与设置。版本管理远程面板通过 `?section=update-management` 读取配置，托管面板通过自己的管理 API 读取存储及发布摘要。APP 更新将资源来源 `remote_url|r2|local_file` 与分发策略 `direct|cdn_proxy` 分别保存。Linux 可使用本地文件或 R2，Worker 使用 R2。USERS_DB 同一行保存当前生效版本及上次保存的远程配置。托管清单读取对象元数据与可信校验记录。上传、校验和发布分别执行。发布核对对象身份、策略与可信记录，并持有效租约提交。

Worker 通过 D1 主库直接执行查询及批处理。Linux 通过 SQLite WAL 和事务适配同一接口。Linux 与 Worker 的 CDN 同步只写入 USERS_DB 中独立、最小的远程代理授权记录，不能覆盖 Worker 自己的版本发布状态。托管存储由 Worker R2 Binding 或 Linux 文件系统适配器注入；Linux APK 目录受 systemd `ProtectSystem=strict` 的显式可写路径限制，并通过 Nginx 提供 Range 下载。用户库升级由独立工具或 Linux 启动处理。订阅和日志使用共享 SQL 迁移。迁移与部署说明涵盖完整表结构、正式切换和回滚。[存储与升级](storage.md) · [模块边界](module-boundaries.md)

## 本次改动

| 范围 | 文件 |
| --- | --- |
| APP 更新与 APK 管理 | USERS_DB v45 将资源来源与分发策略分开保存；Linux 支持本地文件与 R2，Worker 使用 R2。新增 Linux R2 S3 适配器、APK 结构与签名校验、分片上传、对象清单和显式发布流程。更新 [综合管理接口](../server/app/admin-state.ts)、受管理员认证的管理 API 和 [版本更新页面](../admin-ui/modules/configuration/update-management.html)；客户端更新响应保持不变 |
| 订阅 | 新增 [0012 正文快照迁移](../migrations/subscriptions/0012_subscription_snapshots.sql) 和 [正文仓储](../server/modules/subscription/repository/subscription-body.repository.ts)。重写 [目录仓储](../server/modules/subscription/repository/subscription.repository.ts)、[缓存仓储](../server/modules/subscription/repository/subscription-cache.repository.ts) 和 [刷新服务](../server/modules/subscription/application/subscription.service.ts) |
| 日志与 IP 关联 | 新增 [日志库迁移](../migrations/logs/0001_system_logs.sql)。调整 [日志设置仓储](../server/modules/system-log/system-log-settings.repository.ts)、[日志仓储](../server/modules/system-log/system-log.repository.ts)、[请求观测](../server/middleware/observe-request.ts) 及 [用户 IP 仓储](../server/modules/security/repository/user-ip.repository.ts) |
| 入口和部署 | 更新 Worker R2 与 Linux 本地文件/R2 存储适配、Linux systemd APK 写入权限和 APK 目录准备脚本；保留现有 R2 工作流及 Wrangler 资源声明，部署环境未配置对应存储时该来源保持不可用 |
| 迁移与验证 | 新增 [独立迁移工具](../scripts/storage/migrate.mjs)、[旧数据迁移测试](../tests/storage-migration.test.mjs) 和 [订阅存储测试](../tests/subscription-storage.test.mjs)。更新 [架构检查脚本](../scripts/architecture/check.mjs) 和 [Worker 数据库测试初始化](../tests/support/storage.mjs) |

## 工程验证

`npm test` 运行模块边界检查、严格 TypeScript、主 Worker dry-run 和测试。GitHub Actions 在本地 D1 上试跑三个数据库的初始化，另外执行 `npm run build:tiered` 与 `npm run linux:build`。测试使用临时的 Miniflare D1 和 SQLite 数据，包括旧配置导入、完整性检查、断点重试、大文本分块、刷新并发、注册与会话、日志故障隔离和客户端传输。[后台检查工作流](../../.github/workflows/backend.yml)

版本管理回归使用 Playwright 的 Chromium 驱动渲染实际后台页面。已安装 Chrome 或 Edge 的环境可以直接执行 `npm test`。也可事先运行 `npx playwright-core install chromium`。测试覆盖本地 workerd 的 R2、Cache API 和六种视口下的真实浏览器交互。
