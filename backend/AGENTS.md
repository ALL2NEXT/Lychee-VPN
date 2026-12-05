# 后台修改约定

本目录包含服务端、Web 管理后台和两端使用的 API 契约。代码归属和原有行为以仓库实现、测试及部署配置为准。[后台架构](docs/architecture.md) · [模块边界](docs/module-boundaries.md)

- 正式服务名为 `lychee-server`，后台显示名为 `Lychee Admin`。KV 新键使用 `lychee:` 前缀；旧键只由迁移读取路径和兼容测试访问，迁移成功后新写入只写新键并保留旧快照。
- 加密传输的新协议使用 Lychee 标识。后端须在同一入口按请求标识兼容旧客户端，并以对应协议响应；发布新版客户端前先发布已验证的兼容后端。

- Worker 和 Linux 入口位于 `server/entry/`。共享的启动、路由和跨模块 HTTP 组装位于 `server/app/`。
- 新增业务代码时先确定状态或数据的所有者。Routes 处理 HTTP，Application 组装业务，Domain 维护纯规则，Repository 执行 SQL、数据映射和缓存 I/O。按复杂度选择文件或目录。
- 业务模块对外只公开有调用方的命名接口。`index.ts` 公开能力，`policy.ts` 公开纯规则，`routes.ts` 供应用组装。仓储与数据库行类型在所属模块内使用。
- 保持依赖向下且无环。Domain 使用纯规则与模型。Application 接收业务参数。与平台相关的细节通过平台适配和基础设施传入。
- 先核对注册、设备绑定、VIP 兑换、账号编辑和封禁复核的批处理。保留条件更新、语句顺序、响应错误优先级和兼容旧数据的处理。
- 管理页面独立放在 `admin-ui/modules/`。通过 `index.client.js` 暴露应用所需的动作，使用模块内部状态和 DOM 事件。跨页面初始化、导航和综合草稿由 `admin-ui/app/` 组装。
- 管理页面通过 HTTP API 访问服务端能力。静态资源集成经 `server/app/admin-ui.ts`。`contracts/` 放置两端确实共用的线协议契约。
- 在 `backend/` 中运行 `npm test`、`npm run build:tiered` 和 `npm run linux:build`。修改依赖规则时更新架构测试与边界文档。核对 Worker、Linux 及旧客户端使用的入口、认证、协议和数据迁移。
