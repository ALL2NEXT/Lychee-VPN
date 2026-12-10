# 后台源码架构

后台是模块化单体。Cloudflare Worker 和 Linux 入口适配数据库及 HTTP 运行环境，业务代码、管理页面和 API 契约由两端共享。

| 路径 | 职责 |
| --- | --- |
| `server/entry/worker/`、`serverless.js` | Worker 入口、D1 绑定适配、定时任务 |
| `server/entry/linux/` | Node.js HTTP 服务、SQLite 连接、启动迁移及服务生命周期 |
| `server/app/` | 客户端传输、业务路由、管理页面资源和多模块 API 组装 |
| `server/middleware/` | 会话认证、请求级观测和身份关联 |
| `server/modules/` | 账户、设备、会话、注册、会员、公告、流量、安全、订阅、配置、日志和统计 |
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

`GET/PUT /<ADMIN_PATH>/api/state` 在应用层组合订阅目录与设置。管理前端按页面提交特定区块。应用配置更新以字段为单位，版本、模式和各下载源在 USERS_DB 同一行原子更新。Linux 管理端只在 CDN 模式启用或撤销时，通过现有 Worker 的受鉴权同步接口同步版本配置；客户端可以重试未完成的保存。

Worker 通过 D1 主库直接执行查询及批处理。Linux 通过 SQLite WAL 和事务适配同一接口。用户库升级由独立工具或 Linux 启动处理。订阅和日志使用共享 SQL 迁移。迁移与部署说明涵盖完整表结构、正式切换和回滚。[存储与升级](storage.md) · [模块边界](module-boundaries.md)

## 本次改动

| 范围 | 文件 |
| --- | --- |
| 应用配置和注册 | 新增 [configuration/settings.repository.ts](../server/modules/configuration/settings.repository.ts) 和 [configuration-schema.ts](../server/infrastructure/storage/configuration-schema.ts)。调整 [综合管理接口](../server/app/admin-state.ts)、[客户端配置接口](../server/app/client-configuration.ts)、[注册事务](../server/modules/registration/repository/registration.repository.ts) 及 [管理页面分区保存](../admin-ui/app/settings.client.js) |
| 订阅 | 新增 [0012 正文快照迁移](../migrations/subscriptions/0012_subscription_snapshots.sql) 和 [正文仓储](../server/modules/subscription/repository/subscription-body.repository.ts)。重写 [目录仓储](../server/modules/subscription/repository/subscription.repository.ts)、[缓存仓储](../server/modules/subscription/repository/subscription-cache.repository.ts) 和 [刷新服务](../server/modules/subscription/application/subscription.service.ts) |
| 日志与 IP 关联 | 新增 [日志库迁移](../migrations/logs/0001_system_logs.sql)。调整 [日志设置仓储](../server/modules/system-log/system-log-settings.repository.ts)、[日志仓储](../server/modules/system-log/system-log.repository.ts)、[请求观测](../server/middleware/observe-request.ts) 及 [用户 IP 仓储](../server/modules/security/repository/user-ip.repository.ts) |
| 入口和部署 | 更新 [Worker 存储适配](../server/entry/worker/storage.ts)、[Linux 存储适配](../server/entry/linux/storage.ts)、[Linux 构建](../scripts/build-linux.mjs)、[主 Wrangler 配置](../wrangler.jsonc)、[分层配置](../wrangler.tiered.jsonc) 和 [GitHub Actions](../../.github/workflows/backend.yml) |
| 迁移与验证 | 新增 [独立迁移工具](../scripts/storage/migrate.mjs)、[旧数据迁移测试](../tests/storage-migration.test.mjs) 和 [订阅存储测试](../tests/subscription-storage.test.mjs)。更新 [架构检查脚本](../scripts/architecture/check.mjs) 和 [Worker 数据库测试初始化](../tests/support/storage.mjs) |

## 工程验证

`npm test` 运行模块边界检查、严格 TypeScript、主 Worker dry-run 和测试。GitHub Actions 在本地 D1 上试跑三个数据库的初始化，另外执行 `npm run build:tiered` 与 `npm run linux:build`。测试使用临时的 Miniflare D1 和 SQLite 数据，包括旧配置导入、完整性检查、断点重试、大文本分块、刷新并发、注册与会话、日志故障隔离和客户端传输。[后台检查工作流](../../.github/workflows/backend.yml)
