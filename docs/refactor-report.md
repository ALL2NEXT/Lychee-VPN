# Lychee VPN 工程重构交付报告

本报告记录前次全仓重构的基线。当前 Android 源码、依赖检查和验证见[客户端重构报告](../android/docs/refactor-report.md)。

本文记录以 `a06853a2` 为基线的上一轮工程重构。当前后台目录、ES Modules 和验证结果见[后台源码架构](../backend/docs/architecture.md)。

对比基线为 `a06853a2`。基线检查时 Git 工作区干净。重构直接实施于客户端和后台源码，当前构建入口及代码归属见[工程架构](architecture.md)。

## 目录对比

| 范围 | 原组织 | 当前组织 |
| --- | --- | --- |
| Android | 根包的 Activity、Application 和 `data`、`network`、`service`、`ui`、`util`、`viewmodel` 等技术目录，部分业务已在 `feature` | `app`、`feature`、`core`、`shared`，在原 Gradle 应用模块内按业务组织 |
| 后端 | `worker-core`、`config`，全局 `routes`、`services`、`domain` 及 `types` | `entry`、`app`、`middleware`、`modules`、`infrastructure`、`shared` |
| 管理后台 | 一个全量文档、一份 CSS 和平铺的浏览器脚本 | 对应页面的 HTML、CSS 和脚本，独立布局和资源顺序清单 |

## 职责与依赖

- Android 保留 `AccountSessionCoordinator`、`NodeTestExecutor`、`SubscriptionGroupCoordinator` 和 `CoreSessionController`。导航从 Activity 移出，当前入口为 `AppNavigation`。首页把 DNS 与分流设置、地区补全、官方订阅刷新、Hy2 自适应测速和应用更新交给对应实现。
- 设置按路由、故障转移和订阅偏好拆分。所有实现使用同一个 DataStore，VPN 启动从一次快照解码。账号偏好独立于请求和状态管理。账号、公告、订阅和更新分别声明 Retrofit 接口，共用后端地址切换和传输配置。
- VPN 服务继续持有会话和后台任务，故障转移监控与候选节点查询独立。Android 系统组件和 JNI 桥接保留注册类名。VPN 通知继续使用原来的显式 Activity 组件。
- 后端按领域放置路由、类型和存储，拆出用户 schema、设备关联仓储、订阅转换与缓存、日志设置与记录。Worker 与 Linux 共用请求装配、观测与分发，平台绑定在各自入口适配。
- 历史 `/api/state` 同时提交应用设置与订阅配置，快照读写与该接口沿用一个组合边界。设备和账号关联仍共用用户 schema。管理后台按原顺序组合文档片段、样式和同一作用域中的脚本。
- 静态依赖检查覆盖 Android 层级及各 feature、后端层级及各业务模块。后端同时检查 TypeScript 文件引用。检查结果均无环，基础设施和共享代码的引用方向符合工程架构。

| Android 文件 | 重构前行数 | 当前行数 |
| --- | ---: | ---: |
| `MainActivity.kt` | 625 | 100 |
| `MainViewModel.kt` | 1,683 | 1,270 |
| `SettingsRepository.kt` | 1,522 | 832 |
| `AccountManager.kt` | 484 | 365 |
| `BoxVpnService.kt` | 778 | 396 |

更多文件迁移与拆分见[主要源码迁移](architecture.md#主要源码迁移)。

## 构建、测试与兼容性

| 检查 | 基线与结果 |
| --- | --- |
| Android APK | 基线和重构后的 Debug、Release 均生成 ARM64 APK。两种 APK 均包含 sing-box、Xray、HEV、JNI 和 SQLCipher 库 |
| Android 运行 | 隔离模拟器启动 Debug 后进入离线模式，再覆盖安装 Release。Release 恢复离线首页，地区组、仓库源和账户页面均可打开 |
| Android JVM 单元测试 | 全量任务在 `:app:compileDebugUnitTestKotlin` 中断。按文件和诊断消息比对，基线的 94 条诊断降至 91 条，三条解析引用因所在包调整而消失，新增诊断为零 |
| Android 数据兼容 | `settings` DataStore 委托唯一，核对 71 个字面量偏好键相同。Room 生成的 SQL、当前与旧版 schema identity hash 相同 |
| Android 外部类型引用 | Manifest、Native 源码和 Gradle 构建脚本沿用基线。Release R8 映射验证了三个系统组件及三个 JNI 桥接类的全名 |
| 后端构建 | TypeScript 严格类型检查、普通 Worker dry-run、分级 Worker dry-run 和 Linux bundle 均通过 |
| 后端全量测试 | 默认运行 67 项，基线和重构后均为 56 通过、8 失败、3 跳过，失败对应的测试一致。启用宿主互通程序后为 59 通过、8 失败、0 跳过 |
| C++ 与服务端加密互通 | 使用宿主 CMake 构建互通程序，再执行 `tests/client-transport.test.mjs`，11 项全部通过，包括默认条件下跳过的三个互通用例 |
| SQL 与部署配置 | 核对 245 处 TypeScript SQL 字面量相同，SQL 迁移、schema、Wrangler 配置、依赖清单与锁文件均沿用基线 |
| Web 管理后台 | 普通 Worker、分级 Worker 和本机 Node/SQLite 返回的完整页面与基线逐字节一致，均为 418,052 字节。Chrome 验证了管理登录以及用户、订阅、公告、系统日志面板切换，过程中未出现脚本异常 |

## 基线问题与验证范围

- Android 的既有单元测试仍引用已移除的 `SkinScheme`、`SpeedTestScheme`、旧的分流预设和内核配置方法签名。全量 Kotlin 测试在执行断言前中断。
- 后端两项管理端设置测试仍按较早的设置模块清单和离开提示测试桩断言。它们的失败在基线可复现。
- IP 关联测试中，v19 升级遇到缺失的 `user_devices_mb` 表，另外两项用户关联计数断言失败。这三项连同父测试计入四项失败。
- 旧订阅权限迁移测试遇到缺失的 `allowed_account_types_json` 列。远程订阅缓存测试桩对纯文本内容调用 `JSON.parse`。
- Native Go 宿主测试受本地环境及历史配置样本限制。sing-box 默认宿主测试缺少构建标签，历史样本还包含其他工程的绝对资源路径。携带 Android 完整标签时，Windows 宿主的 cronet 源码受构建约束排除。Xray 的 `TestSmartUsesGeoIPAfterDomainLookup` 在现有缓存样本中返回 `not enough information for making a decision`。这些测试与 APK 内的 Android 目标构建分别记录。
- Worker 和 Node/SQLite 使用隔离的本地数据进行验证。线上账号与订阅流程、两种内核的真机 VPN 连通与故障转移、正式环境部署仍缺少运行验收记录。

## 后续维护

- 为基线测试问题建立独立修复任务，先恢复 Android 全量测试编译，再补充真实配置样本的 Native 用例复跑。
- 将模块依赖方向、Room identity hash 和管理页资源组合检查纳入常规评审。变动跨多个业务时，在接口调用方检查状态所有权和升级兼容性。
- 管理页新增资源时同步维护面板、样式和脚本顺序，并按现有 Worker 与 Linux 构建方式验证产物。
