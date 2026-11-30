# lizhi 工程架构

`android/` 是独立 Android Gradle 工程。`backend/` 同时包含服务端和 Web 管理后台，两个部署入口共用业务模块。`core/` 和 `hev-socks5-tunnel/` 提供构建锁定的内核依赖。`apis/` 存放 APK 与订阅文件的对象存储部署说明。

## Android

Kotlin 源码位于 `android/app/src/main/java/io/github/all2next/vpn/`。测试在 `android/app/src/test/java/` 按对应职责组织。

| 目录 | 查找内容 |
| --- | --- |
| `app/` | Activity 权限和生命周期，Application 启动，Compose 导航和依赖组装 |
| `feature/home/` | 首页 Compose、当前节点和连接状态聚合、交互协调 |
| `feature/account/` | 账号会话、注册和登录、资料与会员、设备身份和账号偏好 |
| `feature/subscription/` | 官方源加载与刷新、订阅下载和解析、混合文本、二维码及文件导入 |
| `feature/node/` | 节点分组与私人源管理、位置查询、节点测试及测试结果 |
| `feature/connection/` | VPN 前台服务和会话编排、故障转移、流量和通知 |
| `feature/routing/` | DNS、入站、分流规则、资源管理页面和配置更新 |
| `feature/settings/` | 设置页面、应用检查更新和偏好读写 |
| `feature/notification/`、`feature/security/` | 应用内公告和风险上报业务接入 |
| `core/engine/` | sing-box、Xray、HEV/TUN 适配，会话控制、配置及内核资源 |
| `core/network/`、`core/platform/` | OkHttp/Retrofit、加密传输、SOCKS、Android 系统与 JNI 桥接 |
| `core/database/`、`core/datastore/` | Room/SQLCipher、迁移和 DAO，以及唯一的设置 DataStore 委托 |
| `shared/` | 多个业务共用的 UI、节点和配置契约、格式化及节点任务协调 |

应用层组装业务功能，业务层调用底层能力。首页按业务控制器和页面契约传递状态与动作。账号会话、订阅刷新和测速继续使用所属生命周期中的同一套状态。普通页面可以接收具体的 Flow 和操作回调，节点分组和入站页通过面向页面的明确契约获取所需状态。

`SettingsRepository` 将同一个设置 DataStore 交给路由、故障转移和订阅偏好实现。创建 VPN 会话时，`getVpnRuntimeSettings()` 仍从一个 `Preferences` 快照解码所有启动参数。偏好写入保留原来的事务范围。官方源刷新与私人源、仓库分组分别由现有加载器和分组协调器管理。后者同时操作私人源与节点组的 Room 关系，因此保留在节点分组模块。

`BoxVpnService` 持有服务作用域、会话控制器、故障转移和流量任务句柄。故障转移监控使用该作用域，由服务停止和等待任务。内核进程与 TUN 通道仍由原适配器管理。

Manifest 在应用命名空间下注册 `app.MainActivity`、`app.initialization.VpnApplication`、`feature.connection.session.BoxVpnService` 和桌面启动器别名。VPN 通知引用同一 Activity。JNI 使用 `core.platform.security` 中的检测和处理类，以及 `core.network.transport.NativeTransportCrypto`。修改这些桥接类时同时核对 JNI 注册、`@Keep` 和 R8 规则。

## 后端

| 目录 | 查找内容 |
| --- | --- |
| `backend/serverless.js`、`backend/server/entry/` | Worker D1/KV 与 Linux Node/SQLite 入口及绑定适配 |
| `backend/server/app/`、`server/middleware/` | 加密传输、请求观测、路由分发与综合 API 组装 |
| `backend/server/modules/` | 账号、设备、安全、注册、会员、订阅、流量、配置、通知、分析和系统日志 |
| `backend/server/infrastructure/`、`server/shared/` | 可移植存储、HTTP、传输、数据库引导和公共工具 |
| `backend/contracts/` | 服务端与管理页使用的 API 契约 |
| `backend/migrations/`、`backend/schema.sql` | 订阅迁移、历史用户迁移和用户 schema 副本 |

服务以模块化单体运行。应用使用业务模块的 `routes.ts` 组装 HTTP 入口，跨模块能力通过 `index.ts` 与 `policy.ts` 公开。设备模块管理身份、绑定和历史关联，安全模块作出客户端授权决定。综合状态接口在应用层组合。快照与旧 KV 数据兼容由订阅模块维护，设置字段由配置模块维护。[后台架构与迁移清单](../backend/docs/architecture.md) · [模块边界和依赖图](../backend/docs/module-boundaries.md)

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
| Android `MainActivity.kt`、`VpnApplication.kt` | `app/MainActivity.kt`、`app/navigation/AppNavigation.kt`、`app/initialization/VpnApplication.kt` |
| Android `viewmodel/MainViewModel.kt`、`ui/screens/MainScreen.kt` | `feature/home/`，配置、地区归属、应用更新和订阅刷新交由对应业务 |
| Android `data/repository/SettingsRepository.kt` | `feature/settings/data/` 的设置入口和偏好读写，`core/datastore/SettingsDataStore.kt` 提供唯一委托 |
| Android `network/account/AccountManager.kt`、`feature/account/AccountSessionCoordinator.kt` | `feature/account/`，偏好和持久化代码位于 `data/AccountPreferences.kt` |
| Android `service/BoxVpnService.kt` | `feature/connection/session/`，监控与备用节点查找位于 `feature/connection/failover/` |
| Android `network/ApiService.kt`、`data/model/ApiModels.kt` | 账号、公告、订阅、更新的 Retrofit 接口及数据类型，连接通用状态放入 `shared/model/` |
| Android `viewmodel/SubscriptionDataLoader.kt`、`network/subscription/` | `feature/subscription/official/`、`feature/subscription/` 和 `feature/subscription/importer/` |
| Android `feature/nodegrouping/`、`network/nodetest/` | `feature/node/grouping/`、`feature/node/testing/` |
| 后端 `src/` 内的服务端和管理页 | `backend/server/` 与 `backend/admin-ui/`，详细路径见[后台源码迁移](../backend/docs/architecture.md#文件迁移与拆分) |

## 构建和部署

首次构建 Android 前在仓库根目录执行 `git submodule update --init --recursive`。Gradle 使用 JDK 17、Android SDK 37、NDK `28.0.13004108`、CMake `3.22.1` 和 Go 1.26。Windows 使用 `gradlew.bat`，其他系统使用 `./gradlew`。在 `android/` 下运行以下任务。

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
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
