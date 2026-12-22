# Lychee VPN 工程架构

`android/` 是独立 Android Gradle 工程。`backend/` 同时包含服务端和 Web 管理后台，两个部署入口共用业务模块。`third_party/` 保存构建锁定的 sing-box、Xray 和 HEV 外部源码。`apis/` 存放 APK 与订阅文件的对象存储部署说明。

## Android

客户端在一个 Gradle `:app` 中组织为四个源码区域，根路径为 `android/app/src/main/java/io/github/all2next/vpn/`。

| 目录 | 查找内容 |
| --- | --- |
| `app/` | Activity 权限、应用初始化、依赖组装与 Compose 导航 |
| `modules/` | 账户、首页、连接、节点、订阅、路由、安全、设置和公告的业务实现 |
| `core/` | 引擎和 Android 平台适配、网络、Room、DataStore、JNI |
| `shared/` | 跨模块节点及引擎契约、主题、Compose 组件和工具 |

业务模块经 `api/` 协作。首页读取模块状态并转发事件。Room 与 DataStore 由各业务的数据层使用，VPN 从一个偏好快照读取启动配置。[客户端架构](../android/docs/architecture.md) · [模块边界和依赖图](../android/docs/module-boundaries.md) · [迁移与验证](../android/docs/refactor-report.md)

## 后端

| 目录 | 查找内容 |
| --- | --- |
| `backend/serverless.js`、`backend/server/entry/` | Worker D1 与 Linux Node/SQLite 入口及数据库适配 |
| `backend/server/app/`、`server/middleware/` | 加密传输、请求观测、路由分发与综合 API 组装 |
| `backend/server/modules/` | 账号、设备、安全、注册、会员、订阅、流量、配置、通知、分析和系统日志 |
| `backend/server/infrastructure/`、`server/shared/` | 可移植存储、HTTP、传输、数据库引导和公共工具 |
| `backend/contracts/` | 服务端与管理页使用的 API 契约 |
| `backend/migrations/`、`backend/schema.sql` | 订阅迁移、历史用户迁移和用户 schema 副本 |

服务以模块化单体运行。应用使用业务模块的 `routes.ts` 组装 HTTP 入口，跨模块能力通过 `index.ts` 与 `policy.ts` 公开。设备模块管理身份、绑定和历史关联，安全模块作出客户端授权决定。综合状态接口在应用层组合。订阅模块维护正文快照与来源版本。配置模块保存应用展示、版本和注册策略。历史数据由独立的存储迁移工具导入。[后台架构与迁移清单](../backend/docs/architecture.md) · [模块边界和依赖图](../backend/docs/module-boundaries.md)

## Web 管理后台

管理页源代码位于 `backend/admin-ui/`。`modules/` 按业务持有模板、样式、交互和 API 调用。`app/` 组织导航、跨模块草稿和页面启动。`layout/` 持有页面外壳，`core/` 持有网络及会话能力，`shared/` 持有公共组件和样式。

Worker 和 Linux 构建共用 esbuild 浏览器模块入口。管理地址返回带样式和 ES Module 脚本的完整 HTML。模块在浏览器通过 HTTP 使用服务端业务能力，构建期页面集成位于 `backend/server/app/admin-ui.ts`。

## 新代码归属

- 先找到拥有相应状态、业务规则或数据写入的模块。业务 API、数据类型及页面放在该模块附近。
- 跨模块读取使用已有 Flow、明确的数据类型或有针对性的接口。模块拥有的持久化更新由该模块执行，多个字段在同一个编辑或批处理中更新时，共用同一写入边界。
- 多个业务确实共享、含义和变更节奏一致的契约及工具适合放入 `shared`。平台相关能力放入 `core` 或 `infrastructure`。
- Android 的 `core`、`shared` 仅使用底层能力和跨模块契约。后端的 `infrastructure` 和 `shared` 仅使用基础设施与技术契约。入口层承担依赖组装并保持模块引用无环。
- 优先用同一业务目录里的小文件表达独立职责。业务实现和调用位置足够明确时，直接使用原有类型和函数。

## 主要源码迁移

| 原路径 | 当前入口或主要拆分 |
| --- | --- |
| Android 入口与导航 | `app/MainActivity.kt`、`app/initialization/`、`app/navigation/`、`app/composition/` |
| Android 首页原控制器 | `modules/home/ui/HomeViewModel.kt` 读取各业务公开能力。具体职责按所有权迁入相应模块。 |
| Android 原集中式设置 | 业务 DataStore 读写由各模块持有，引擎设置在 `core/engine/`。存储委托位于 `core/datastore/`。 |
| Android 节点与来源 | 节点选择、测试及地区划分位于 `modules/node/`。订阅和私人源位于 `modules/subscription/`。 |
| 后端 `src/` 内的服务端和管理页 | `backend/server/` 与 `backend/admin-ui/`，详细路径见[后台源码迁移](../backend/docs/architecture.md#文件迁移与拆分) |

## 构建和部署

首次构建 Android 前在仓库根目录执行 `git submodule update --init --recursive`。Gradle 使用 JDK 17、Android SDK 37、NDK `28.0.13004108`、CMake `3.22.1` 和 Go 1.26。Windows 使用 `gradlew.bat`，其他系统使用 `./gradlew`。在 `android/` 下运行以下任务。

```powershell
.\gradlew.bat :architectureCheck :architectureCheckTest
.\gradlew.bat :app:check
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:stageReleaseApk
```

SDK、签名和内核说明见 [Android README](../android/README.md)。后端使用 Node.js 22.18.0 或以上，在 `backend/` 下运行。

```text
npm ci
npm run typecheck
npm run architecture
npm test
npm run build
npm run build:tiered
npm run linux:build
```

Worker 构建使用 dry-run，普通和分级配置分别为 `wrangler.jsonc` 和 `wrangler.tiered.jsonc`。Linux 部署产物为 `dist/linux/`，包含 `server.mjs` 和订阅迁移。绑定、运行环境变量与正式部署步骤见[后端 README](../backend/README.md)。
