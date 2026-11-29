# Chimera 工程架构

`android/` 是独立 Android Gradle 工程。`backend/` 同时包含服务端和 Web 管理后台，两个部署入口共用业务模块。`core/` 和 `hev-socks5-tunnel/` 提供构建锁定的内核依赖。`apis/` 记录接口契约。

## Android

Kotlin 源码位于 `android/app/src/main/java/io/github/HanJason233/chimera/`。测试在 `app/src/test/java/` 按对应职责组织。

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

六个由系统和 JNI 引用的类沿用注册全名，源码按各自职责归档。Manifest 继续注册 `MainActivity`、`VpnApplication` 和 `service.BoxVpnService`，VPN 通知也使用同一 Activity 组件。JNI 继续解析 `security.detection.NativeSecurityDetector`、`security.handling.NativeSecurityActions` 和 `network.transport.NativeTransportCrypto`。修改这些类时同时核对 Manifest、JNI 注册、`@Keep` 和 R8 规则。JNI 上报及 VPN 状态读取在 Application 启动时连接到既有实现。

## 后端

| 目录 | 查找内容 |
| --- | --- |
| `backend/serverless.js`、`src/entry/worker/` | Wrangler 入口及 D1/KV 绑定适配 |
| `src/entry/linux/` | Node HTTP 入口、本机 SQLite 和 KV 兼容存储 |
| `src/app/` | 加密入口与处理链装配、公开路由、账号路径及管理路由分发 |
| `src/middleware/` | 入站观测、细节采集、日志和用户 IP 关联的编排 |
| `src/modules/account/` | 账号与身份验证、用户查询、账号关联设备仓储和用户管理 |
| `src/modules/subscription/` | 订阅中转、格式和权限、远程缓存、KV/D1 配置快照及版本 |
| `src/modules/configuration/` | 客户端设置归一化及代理应用名单 |
| `src/modules/registration/`、`membership/`、`traffic/` | 注册和注册码、VIP 激活及卡密、会话流量上报 |
| `src/modules/notification/`、`analytics/`、`security/`、`system-log/` | 公告、分析、安全与关联查询、系统日志及记录设置 |
| `src/infrastructure/` | 运行环境契约、可移植存储契约、HTTP、加密传输和数据库引导 |
| `src/shared/` | 通用值、时间、字节单位与请求观测契约 |
| `migrations/`、`schema.sql` | 订阅迁移、历史用户迁移和用户 schema 副本 |

入口将平台绑定转换为 `Env`。请求沿 `fetchBackend`、加密传输入口、入站观测和路由分发执行。系统日志和 IP 关联保留原来的执行上下文。`user-schema.ts` 维护用户库的初始化状态和迁移顺序。设备关联与用户表共用这套存储契约。

路由由所属模块导出命名函数，组合器负责路径、方法匹配和调用顺序。管理端 `/api/state` 是同时保存设置与订阅分组的历史综合接口，因此快照读写和相关路由位于 `modules/subscription/` 的 `state.*` 文件。设置字段的归一化归 `modules/configuration/`。多个领域的数据库行类型放在实际拥有该查询边界的模块中。

## Web 管理后台

管理页面位于 `backend/src/admin-ui/`。Wrangler 和 Linux 构建都将 HTML、CSS 与 `*.client.js` 当作文本资源。服务端在管理入口一次返回完整文档。

| 目录 | 查找内容 |
| --- | --- |
| `app/` | 资源组合、浏览器启动与登录会话 |
| `layout/` | 文档、面板排列、导航和页面刷新 |
| `pages/` | 用户、设备、订阅、分析、仪表板、安全、公告、系统日志、应用设置、注册码和 VIP 卡密 |
| `services/` | 管理 API URL 和响应解析 |
| `styles/` | 共享样式、主题、响应式覆盖和样式顺序 |

`layout/panels.ts` 决定 HTML 片段顺序，`styles/index.ts` 决定 CSS 层叠顺序，`app/scripts.ts` 决定经典脚本拼接顺序。各页面自己的片段、脚本和样式放在同一页面目录。注册码与 VIP 卡密共用注册控制面板，VIP 页目录持有该面板的卡密脚本。多个页面共用的覆盖样式保留在共享样式目录。

浏览器脚本在同一个作用域执行。新页面加入时，在三个组合文件里明确它的渲染位置、样式顺序和初始化位置。事件绑定依赖的 DOM 标识随模板一起维护。

## 新代码归属

- 先找到拥有相应状态、业务规则或数据写入的模块。业务 API、数据类型及页面放在该模块附近。
- 跨模块读取使用已有 Flow、明确的数据类型或有针对性的接口。模块拥有的持久化更新由该模块执行，多个字段在同一个编辑或批处理中更新时，共用同一写入边界。
- 多个业务确实共享、含义和变更节奏一致的契约及工具适合放入 `shared`。平台相关能力放入 `core` 或 `infrastructure`。
- Android 的 `core`、`shared` 仅使用底层能力和跨模块契约。后端的 `infrastructure` 和 `shared` 仅使用基础设施与技术契约。入口层承担依赖组装并保持模块引用无环。
- 优先用同一业务目录里的小文件表达独立职责。业务实现和调用位置足够明确时，直接使用原有类型和函数。

## 主要源码迁移

| 原路径 | 当前入口或主要拆分 |
| --- | --- |
| Android `MainActivity.kt`、`VpnApplication.kt` | `app/MainActivity.kt`、`app/navigation/ChimeraNavigation.kt`、`app/initialization/VpnApplication.kt` |
| Android `viewmodel/MainViewModel.kt`、`ui/screens/MainScreen.kt` | `feature/home/`，配置、地区归属、应用更新和订阅刷新交由对应业务 |
| Android `data/repository/SettingsRepository.kt` | `feature/settings/data/` 的设置入口和偏好读写，`core/datastore/SettingsDataStore.kt` 提供唯一委托 |
| Android `network/account/AccountManager.kt`、`feature/account/AccountSessionCoordinator.kt` | `feature/account/`，偏好和持久化代码位于 `data/AccountPreferences.kt` |
| Android `service/BoxVpnService.kt` | `feature/connection/session/`，监控与备用节点查找位于 `feature/connection/failover/` |
| Android `network/ApiService.kt`、`data/model/ApiModels.kt` | 账号、公告、订阅、更新的 Retrofit 接口及数据类型，连接通用状态放入 `shared/model/` |
| Android `viewmodel/SubscriptionDataLoader.kt`、`network/subscription/` | `feature/subscription/official/`、`feature/subscription/` 和 `feature/subscription/importer/` |
| Android `feature/nodegrouping/`、`network/nodetest/` | `feature/node/grouping/`、`feature/node/testing/` |
| 后端 `worker-core.ts`、`routes/admin.ts` | `app/bootstrap.ts`、`app/*router.ts` 和 `middleware/observe-request.ts` |
| 后端 `config.ts`、`types/models.ts`、`types/routes.ts` | 用户 schema 归数据基础设施，常量和数据类型归各领域，路由导入所调用的具体实现 |
| 后端 `routes/account.ts`、`routes/client.ts`、`routes/admin/` | 各模块的客户端和管理 API |
| 后端 `services/state.ts`、`services/subscriptions.ts`、`services/user-store.ts` | 订阅状态、订阅格式与缓存、账号与设备仓储、用户 schema |
| 后端 `services/system-logs.ts` | `modules/system-log/` 与运行时观测基础设施 |
| 后端 `admin-ui.ts`、`admin-ui/{document.html,styles.css,scripts/}` | `admin-ui/app/`、`layout/`、`pages/`、`services/` 和 `styles/` |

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
npm test
npm run build
npm run build:tiered
npm run linux:build
```

Worker 构建使用 dry-run，普通和分级配置分别为 `wrangler.jsonc` 和 `wrangler.tiered.jsonc`。Linux 部署产物为 `dist/linux/`，包含 `server.mjs` 和订阅迁移。绑定、运行环境变量与正式部署步骤见[后端 README](../backend/README.md)。
