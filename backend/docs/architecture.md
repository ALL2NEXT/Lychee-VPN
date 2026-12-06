# 后台源码架构

后台是模块化单体。Worker 和 Linux 入口共享服务端应用与业务模块。管理界面使用原生 JavaScript ES Modules，页面资源在服务端应用的管理入口组合。

## 重构前后

本次对比基线为 `ef80be74`。以下路径以 `backend/` 为根。

| 范围 | 重构前 | 重构后 |
| --- | --- | --- |
| 服务端 | `src/{entry,app,middleware,modules,infrastructure,shared}/` | `server/{entry,app,middleware,modules,infrastructure,shared}/` |
| 设备管理 | `src/modules/account/device/` 及安全路由 | `server/modules/device/` 负责设备和绑定，`security/` 负责封禁 |
| Web 管理后台 | `src/admin-ui/{app,layout,pages,services,styles}/` | `admin-ui/{app,layout,modules,core,shared}/` |
| 前后端协议 | 管理 API 路径分散定义 | `contracts/admin-api.ts` 持有共享路径 |
| 工程验证 | `tests/` 和 Worker dry-run | `tests/`、`scripts/architecture/`、两种 Worker dry-run 与 Linux 构建 |

```text
backend/
├── server/
│   ├── entry/{worker,linux}/
│   ├── app/
│   ├── middleware/
│   ├── modules/
│   │   ├── account/          device/        security/      registration/
│   │   ├── membership/       subscription/  traffic/       configuration/
│   │   └── notification/     analytics/     system-log/
│   ├── infrastructure/{storage,http,transport,runtime}/
│   └── shared/
├── admin-ui/
│   ├── app/
│   ├── layout/
│   ├── modules/
│   │   ├── dashboard/        account/       device/        security/
│   │   ├── registration/     membership/    subscription/  configuration/
│   │   └── notification/     analytics/     system-log/
│   ├── core/{network,session}/
│   └── shared/{components,styles,util}/
├── contracts/
├── migrations/
├── tests/
├── scripts/architecture/
├── docs/
└── serverless.js、Wrangler 配置、构建配置、schema.sql 和 deploy/
```

`entry/` 将 D1、KV 或 SQLite 适配为统一的 `Env`。`app/bootstrap.ts` 依次组装客户端加密传输、请求观测与业务路由。`middleware/` 将已解析的请求身份和日志草稿交给相应模块，并沿用入口的执行上下文。

Worker 从 `serverless.js` 进入 `server/entry/worker/`。Linux 构建从 `server/entry/linux/server.ts` 生成 `dist/linux/server.mjs`，并复制订阅迁移。Wrangler 的构建钩子和 Linux 构建共用 `scripts/build-admin-ui.mjs`。esbuild 产出一个内嵌的浏览器模块脚本，`server/app/admin-ui.ts` 是服务端与页面资源的集成点。

## 综合接口和事务

- 管理端 `GET/PUT /<ADMIN_PATH>/api/state` 由 `server/app/admin-state.ts` 组装。订阅模块负责历史快照的 KV 双键、D1 导入与版本协调，配置模块负责设置字段归一化。页面的应用层汇总各模块表单，并按已有的草稿版本和保存顺序提交。
- `GET /api/client` 由应用层组合订阅目录、访问授权和公开设置。`GET /api/app/update` 从同一快照读取配置。订阅正文下载在订阅模块独立校验当前设备及分组权限。
- 注册将创建用户、消耗注册码、绑定设备、写入历史关联和签发会话放在一个 `db.batch` 中。登录确认密码后由设备模块在绑定批处理内签发会话。会话刷新通过条件更新和触发器同时轮换凭证和记录已使用的刷新哈希。管理员编辑用户资料与设备字段仍调用一个批处理。[客户端接口与升级步骤](client-auth.md)
- VIP 兑换在一个批处理中核销卡密并延长账户有效期。安全上报和复核各自保留报告、账号标记或设备封禁的同批写入。仓储内的条件更新和 `changes()` 依赖原有语句顺序。
- `server/infrastructure/storage/user-schema.ts` 持有用户库 v32 的引导和迁移，`schema.sql` 是供全新数据库使用的快照。`migrations/subscriptions/` 持有订阅库迁移。账户与设备、会话、流量和安全统计使用同一用户库中的 JOIN 或事务投影。

## 文件迁移与拆分

| 基线路径 | 当前归属 |
| --- | --- |
| `src/entry/`、`src/app/`、`src/middleware/` | `server/` 下的同名目录。应用新增管理资源、综合状态与客户端配置的组装文件 |
| `src/infrastructure/`、`src/shared/` | `server/` 下的同名目录。请求身份观测由 HTTP 请求工具迁入运行时观测，公共值工具承载存储标识和时间计算 |
| `src/modules/account/account*.ts` | `server/modules/account/{routes,application,domain,repository,types}/`。登录、删除、资料、用户表和批量操作拆出应用流程与仓储 |
| `src/modules/account/device/device.repository.ts` | `server/modules/device/` 的设备仓储、绑定服务、设备模型和公开接口。设备总表与历史关系查询从旧安全路由迁入设备模块 |
| `src/modules/security/security.*.routes.ts`、`user-ip.repository.ts` | `server/modules/security/{routes,application,domain,repository}/`。集中客户端访问判定、风险上报、封禁复核和 IP 关联 |
| `src/modules/registration/registration.*.routes.ts` | `server/modules/registration/{routes,application,domain,repository}/`。账号注册批处理和注册码查询分别由各自仓储维护 |
| `src/modules/membership/membership.*.routes.ts` | `server/modules/membership/` 的卡密路由、服务和仓储 |
| `src/modules/traffic/traffic.routes.ts` | `server/modules/traffic/` 的上报路由、服务、流量归一化和会话用量 UPSERT |
| `src/modules/configuration/settings.*.ts`、`proxy-packages.routes.ts` | `server/modules/configuration/` 的设置策略与代理应用名单适配 |
| `src/modules/subscription/{client.routes.ts,state.*.ts,subscription.*.ts,access,cache,format}` | `server/modules/subscription/` 的路由、目录及刷新流程、状态归一化、KV/D1 仓储、原格式转换器和上游请求适配。综合 HTTP 入口在 `server/app/` |
| `src/modules/analytics/analytics.admin.routes.ts` | `server/modules/analytics/` 的聚合仓储、服务及路由。领域计算使用业务样本类型 |
| `src/modules/notification/notification.service.ts` | `server/modules/notification/` 的公告规则、访问流程及通知仓储 |
| `src/modules/system-log/system-log*.ts` | `server/modules/system-log/` 的记录策略、管理服务与日志存储。观测与调度经 `index.ts` 使用记录能力 |
| `src/admin-ui/pages/{users,devices,registration-codes,vip-codes,subscriptions,settings,notifications,system-logs}/` | `admin-ui/modules/{account,device,registration,membership,subscription,configuration,notification,system-log}/`。VIP 片段在注册控制面板中组合 |
| `src/admin-ui/pages/{dashboard,security,analytics}/` | `admin-ui/modules/` 下的同名模块。API 统计片段和样式归 `analytics/`，记录控制面板由应用组装 |
| `src/admin-ui/{app/core.client.js,app/session.client.js,services/admin-api.client.js}` | `admin-ui/core/{network,session}/`、`app/session.client.js`、`shared/{util,components}/`。看板与日志状态移入业务模块 |
| `src/admin-ui/{layout/panels.ts,styles/index.ts,app/scripts.ts}` | `admin-ui/app/{panels.ts,styles.ts,main.client.js}` 和 `scripts/build-admin-ui.mjs`。共享样式位于 `admin-ui/shared/styles/` |
| 旧设置表单、配置填充与草稿脚本 | 字段读写归前端业务模块，综合状态及草稿保存归 `admin-ui/app/settings.client.js` |
| `serverless.js`、`scripts/build-linux.mjs`、`tsconfig.json`、两份 Wrangler 配置 | 指向新入口和页面构建脚本。`tests/` 导入新路径并通过模块公开动作验证浏览器逻辑 |

## 已解决的问题

初始扫描记录了 145 条架构诊断，其中包括 31 条分层方向、69 条私有路径、1 条前后端边界、26 条路由存储引用、17 条路由 SQL 调用及 1 条领域层数据库行类型引用。12 个路由文件执行 SQL。迁移将 SQL 和数据库行类型移入仓储，把设备身份、账号生命周期和安全授权按所有权拆开。浏览器交互通过模块初始化和绑定的 DOM 事件执行。

模块所有权、公开接口、依赖图和检查规则见[模块边界](module-boundaries.md)。

## 验证结果

| 实际执行 | 结果 |
| --- | --- |
| `npm run architecture` | 通过。文件和模块依赖图均无循环 |
| `npm test` | 69 项通过、0 项失败、0 项跳过。包含严格 TypeScript 检查、主 Worker dry-run、2 项架构规则自测和 3 项 C++ 与 WebCrypto 互通测试 |
| `npm run build:tiered` | 通过。分级 Worker dry-run 包含 CONFIG、USERS_DB 与 SUBSCRIPTIONS_DB |
| 从仓库根目录用 `--config backend/wrangler*.jsonc` 分别执行 dry-run | 两种 Worker 配置均通过，管理资源从对应的后端目录构建 |
| `npm run linux:build` | 通过。生成 `dist/linux/server.mjs` 与订阅迁移目录 |
| 本地 Node.js 24 / SQLite 与无头 Edge 冒烟 | 通过。覆盖 schema v31 初始化、管理登录退出、看板、用户和设备筛选、日志分析、注册码使用记录、并发卡密核销、设置保存和跨页草稿 |

测试使用临时 D1、KV 和 SQLite 数据。Node/SQLite 运行验证在 Windows 主机完成。Ubuntu 上的 GitHub Actions 构建等待远端工作流触发，Cloudflare 发布及 Linux 主机部署属于当前本地验证范围之外的环境。
