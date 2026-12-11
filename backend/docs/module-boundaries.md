# 模块边界

## 服务端所有权与公开接口

其他模块经 `index.ts` 调用业务能力，经 `policy.ts` 调用纯规则。`server/app/` 从各模块的 `routes.ts` 组装 HTTP 路由。以下路径以 `server/modules/` 为根。

| 模块 | 所有权 | 公开入口 |
| --- | --- | --- |
| `account` | 账号身份、密码验证、资料、设备同步和管理读模型 | `routes.ts` 提供登录、同步、删除、资料和用户管理。`index.ts` 提供账号投影、密码和注册所用的默认值。`policy.ts` 提供 `normalizeAccountType` |
| `device` | 设备身份和资料、当前绑定、历史关联、设备读模型 | `routes.ts` 提供设备及关联列表。`index.ts` 提供 `readDeviceStatus`、`bindLoginDevice`、`syncUserDevice` 以及设备字段归一化 |
| `session` | Opaque Token、会话、刷新与重放检测、认证端点限流 | `index.ts` 提供发证准备、Access Token 验证、清理、限流及 `AuthContext`。`routes.ts` 提供刷新和退出 |
| `security` | 官方源环境检测记录、订阅安全策略、人工审核、设备级异常聚合与封禁、用户 IP 关联 | `routes.ts` 提供策略管理、设备异常分页与复核、设备封禁、安全账号和历史 IP 关联。`index.ts` 提供官方源安全评估、策略读写、检测结果解析和 `writeUserIpLink` |
| `registration` | 注册、注册码发放及核销 | `routes.ts` 提供 `handleRegistration` 和 `handleAdminRegistrationCodes` |
| `membership` | VIP 兑换、权益有效期、卡密管理 | `routes.ts` 提供 `handleMembershipActivation` 和 `handleAdminVipCodes` |
| `subscription` | 分组、来源、访问权限、格式转换、正文快照、刷新租约及版本 | `routes.ts` 提供下载、流量查询和刷新。`index.ts` 提供客户端目录、后台目录读写及分组归一化 |
| `traffic` | 流量上报、会话用量更新、输入单位兼容 | `routes.ts` 提供 `handleTrafficReport` |
| `configuration` | 应用展示、APP 更新、托管 APK 生命周期、注册策略和代理应用包名单 | `index.ts` 提供设置读写和注册策略。`routes.ts` 提供代理应用包名单、受管理员认证的 CDN 代理授权同步和托管 APK 管理路由；`apk-storage/` 校验实际 APK、管理上传与历史对象并执行显式版本发布；`policy.ts` 提供设置归一化 |
| `notification` | 公告创建、更新、可见性和已读 | `routes.ts` 提供 `handleAdminNotifications` 和 `handleClientNotifications` |
| `analytics` | 用户增长、活跃、流量与设备画像聚合 | `routes.ts` 提供 `handleAdminAnalytics` |
| `system-log` | 日志存储查询、记录策略、详情和清理 | `routes.ts` 提供日志管理。`index.ts` 提供 `readSystemLogRecordingSettings`、`isSystemLogEntryRecordingEnabled`、`writeSystemLogs`、`pruneSystemLogs` 与记录设置类型 |

`middleware/authenticate.ts` 从 Session 得到用户和设备，并将可信 `AuthContext` 交给路由。登录和注册将 Session 插入附加到设备绑定批处理。注册、卡密和安全复核等操作在发起业务流程的模块仓储中执行跨表批处理。跨表统计使用所属模块内的查询和投影类型。

`user_devices_mb` 保存物理设备资料和最近一次官方源环境检测状态。账号历史绑定由 `device_account_links_mb` 保存，当前账号与设备关系由未撤销的 `user_sessions_mb` 确认；服务端不得再从设备表读取账号归属。后台用户总表使用服务端游标分页，设备会话和账号 IP 统计在打开单个用户详情时按需读取。

`security` 的账户—设备—IP 关联统计、官方源环境检测、订阅安全策略与异常审核由 `USERS_DB` 自主管理。环境检测只随官方目录或托管订阅请求提交；安全结果只更新设备检查状态，危险结果同时记录异常及上报账号，不自动调整账号身份或封禁状态。`record_only` 只记录后继续下发，`require_clean` 要求本次检测安全并始终拒绝已封禁设备。设备异常按设备分页，设备审批及单项忽略由后台人工触发。查询、去重统计和分页在同一 USERS_DB 中完成，不依赖 `system-log`、`LOGS_DB` 或日志保留策略。

## 源码依赖图

箭头指向被导入方。应用可以直接使用下层公开能力。前端经 HTTP 调用管理 API，静态资源经服务端应用的页面集成点进入构建。

```mermaid
flowchart LR
  subgraph server["server"]
    entry["entry"] --> app["app"]
    app --> middleware["middleware"]
    app --> modules["modules"]
    middleware --> modules
    modules --> infra["infrastructure"]
    infra --> shared["shared"]
  end
  subgraph admin["admin-ui"]
    render["app/render.ts"] --> layout["layout"]
    render --> assets["模块 HTML / CSS"]
    browser["app/main.client.js"] --> views["modules"]
    views --> core["core"]
    core --> uiShared["shared"]
  end
  app -- "管理页渲染集成" --> render
  browser -. "HTTP 管理 API" .-> app
  app --> contracts["contracts"]
  core --> contracts
```

```mermaid
flowchart LR
  registration --> account
  registration --> device
  registration --> session
  registration --> configuration
  membership --> account
  membership --> session
  traffic --> session
  notification --> session
  subscription --> session
  subscription --> account
  subscription --> security
  subscription --> systemLog
  configuration --> systemLog
  security --> session
  security --> device
  account --> device
  account --> session
  analytics["analytics"]
  systemLog["system-log"]
```

应用组装多模块 API。出站请求经 `system-log` 使用统一的日志策略与公共观测基础设施。Web 的 `analytics` 使用 `system-log/index.client.js` 读取和更新端点记录状态。应用初始化时把统计面板的展示回调交给日志页面。

## Web 管理模块

| 模块 | 页面职责 |
| --- | --- |
| `dashboard` | 用户趋势、流量趋势与设备画像 |
| `account`、`device` | 用户表与设备表，选择、筛选和管理操作 |
| `security` | 环境异常和复核 |
| `registration`、`membership` | 注册模式、注册码、VIP 卡密。应用把片段组装到同一面板 |
| `subscription`、`configuration` | 分组与订阅编辑、应用信息和更新设置 |
| `notification` | 公告管理 |
| `analytics`、`system-log` | API 统计、网络日志和记录控制 |

业务模块对应用层暴露命名的 `index.client.js` 动作。`app/` 持有导航、自动刷新、跨模块草稿和初始化。`layout/` 持有文档外壳。`core/network/` 统一管理 API 路径、鉴权请求头和响应解析。`core/session/` 持有管理员令牌。`shared/` 放置共用 DOM 工具、状态提示和样式。

## 依赖检查

`npm run architecture` 使用现有 TypeScript 解析器提取导入、类型引用、重导出和字面量动态依赖。解析使用项目的 TypeScript 模块配置。脚本检查源码目录和 `serverless.js`。

| 检查 | 触发条件 |
| --- | --- |
| 应用与分层边界 | 浏览器访问服务端源码，契约引用应用实现，或服务端基础设施及公共层反向引用业务层 |
| 公开接口 | 跨模块引用私有文件，公开入口通配重导出或直接重导出仓储类型 |
| 文件与模块环 | 文件依赖或聚合后的业务模块图形成环，含类型依赖 |
| 领域纯度 | Domain 引用存储、HTTP、平台、仓储、服务或路由。跨模块运行时调用限于公开纯策略 |
| 路由存储 | 路由引用存储层、仓储或数据库绑定，或出现 SQL 执行方法调用 |
| 存储适配 | 业务模块引用 SQLite 或 D1 原生类型，或服务端重新引入旧 KV 存储类型 |
| 内部分层 | Repository 引用 Application 或 Routes，或 Application 引用 HTTP 类型、HTTP 工具和 Routes |
| 浏览器模块 | `*.client.js` 缺少 ES Module 声明 |
| 可追踪导入 | 依赖无法解析或需要在运行时计算路径 |

页面集成允许 `server/app/admin-ui.ts` 导入 `admin-ui/app/render.ts`。后者可读取构建脚本生成的模块包。`contracts/` 维护两端共同使用的 API 路径及线协议值。`npm test` 先执行依赖检查，再做类型检查、主 Worker dry-run 和测试。GitHub Actions 继续验证分级 Worker 和 Linux 构建。[后台工作流](../../.github/workflows/backend.yml) · [GitHub 官方 Node.js 设置说明](https://github.com/actions/setup-node)

## 新功能归属

1. 以业务状态和持久化所有权选择服务端模块。HTTP 解析留在 Routes，流程与事务协调在 Application，规则在 Domain，SQL 和缓存 I/O 在 Repository。
2. 让应用层组装多模块接口。跨模块复用优先使用现有公开能力，确有新调用方时按功能命名导出。
3. 以用户操作归属选择前端模块。模板、表单字段、状态和 API 调用随业务模块维护。需要共享资源时由应用入口导入和初始化。
4. 修改数据写入时先核对批处理、条件更新和受影响的旧数据。用 `npm test` 和两种部署构建检查实际入口。
