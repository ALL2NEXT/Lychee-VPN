# Android 模块边界

其他业务通过 `modules/<owner>/api/` 调用。表中也列出应用组装时实际使用的入口。业务实现保留在所属模块中。

| 模块 | 所有权 | API 与组装入口 |
| --- | --- | --- |
| `account` | 本地账号资料、设备标识、登录会话、凭证存储和轮换、离线模式、账户和会员操作 | `AccountAccess` 提供请求归属与同步。`AccountSession` 提供账户状态和操作。应用和后台任务共用进程内会话，HTTP 层经 `BackendSessionAccess` 注入凭证。 |
| `connection` | 前台 VPN 会话、连接与重连动作、流量、当前出口探测 | `ConnectionActions` 提供状态和连接操作。`isVpnRunning()` 供进程启动使用。`VpnNotificationDestination` 由应用提供。 |
| `home` | 首页展示聚合、交互转发、面板和 IP 检测显示偏好 | `HomeViewModel` 和 `MainScreen` 是应用组装的首页入口。`HomeModuleSettings` 供外观页面编辑面板。 |
| `node` | 节点索引和选择、重构分组生成、测试与结果、地区查询 | `NodeGroups` 提供原始/重构分组和节点选择，`NodeSourceSelection` 接收订阅变更，`OfficialNodeInventory` 管理官方节点集合，`ConnectionNodeInventory` 按当前连接分组提供 VPN 节点池和配置变更流，`NodeTests` 提供测试操作和结果。 |
| `notification` | 公告列表、刷新、未读及已读状态 | `Notifications` 提供只读状态和已读动作。`NotificationCenter` 由应用组装，数据请求使用账户身份。 |
| `routing` | DNS、路由规则、应用分流、规则资源 | `RoutingSettingsController` 供路由页面执行读写。`RoutingSnapshotReader` 仅在 VPN 启动组合时读取已捕获的快照。分应用入站与规则资源各有页面控制器。 |
| `security` | 官方源环境检测及结果归一化 | `assessOfficialSourceEnvironment()` 调用 `core/platform/security` 的原生检测，订阅模块通过 `OfficialSecurityAssessment` 读取结果。 |
| `settings` | 全局外观、后台地址与请求超时、应用更新 | `AppSettings` 由应用组装。更新检查和外观页面作为设置入口。节点、连接、路由和首页的设置页面使用对应模块提供的参数与动作。 |
| `subscription` | 官方和私人源的下载、缓存、解析、导入、更新及自动刷新 | `SubscriptionSources` 提供刷新及来源管理。`SubscriptionRefresh` 与 `PersonalSources` 分别管理官方来源和私人源。节点源和地区入口组合订阅与节点的只读投影。 |

## 业务模块依赖

箭头从引用方指向被引用模块。由 `app/` 组装的回调不计入模块间直接引用。例如，应用层在切换账户后触发订阅刷新。节点目录持有的活动连接只读流来自服务状态发布者。

```mermaid
flowchart LR
    home --> connection
    home --> node
    connection --> node
    connection --> routing
    connection --> account
    notification --> account
    settings --> home
    subscription --> account
    subscription --> node
    subscription --> security
```

## 允许的组合依赖

- `app/composition/ClientViewModel.kt` 可引用明确列出的业务控制器和数据层构造入口。业务对象获得显式参数，与 Activity 作用域一致。
- `app/navigation/AppNavigation.kt` 可引用已列出的页面、页面 ViewModel 和组合状态。`app/navigation/settings/AccountSettingsScreen.kt` 组合账户、公告、应用更新和关于页面的指定组件。
- `modules/connection/data/ConnectionPreferences.kt` 可引用 `modules/routing/assembly/RoutingSnapshotReader.kt` 和 `modules/node/assembly/ConnectionSnapshotReader.kt`。此入口只解码同一次启动读取的快照，避免连接读取分流、DNS、应用范围和分组偏好时混用两个版本。

每项例外按发起文件和目标文件列在[检查规则](../scripts/architecture/BoundaryRules.java)。文件依赖与模块依赖均参与循环检查。

## 自动化依赖检查

从 `android/` 运行以下命令。Windows PowerShell 使用 `.\gradlew.bat`，含点号的参数要加引号，例如 `'-Parchitecture.graph'`。

```sh
./gradlew :architectureCheck :architectureCheckTest
./gradlew :architectureCheck -Parchitecture.graph
./gradlew :app:check
```

检查器使用 Gradle 工程所用 Kotlin 版本的编译器 PSI 解析 Kotlin 和 Java，索引源码声明，以文件和业务模块构建依赖图。检查普通导入、别名、通配导入实际引用、完整限定名、同包符号、静态引用、类型声明及继承。Java 静态调用可以匹配 Kotlin 文件 facade。断言式 fixtures 验证允许的引用和不同类型的违规。[检查器](../scripts/architecture/ArchitectureCheck.java) · [测试](../scripts/architecture/ArchitectureCheckTest.java)

| 规则 | 检查内容 |
| --- | --- |
| 分层与私有实现 | 禁止反向依赖、越界访问私有文件，以及 Application 和 Data 反向引用 UI。 |
| 文件和模块环 | 检查直接与间接的源码依赖，包括类型依赖。 |
| UI 和存储 | UI 与 ViewModel 禁止引用 Room、DataStore 和底层 HTTP。业务模块仅在数据层引用 Room 和存储基础设施。 |
| Domain | 领域层禁止引用 Android、Compose、数据库、HTTP 及上层实现。 |
| API | 检查参数、返回值、泛型、父类型、类型别名、可写属性、直接构造及简单属性转发中的实现或可变流泄漏。 |
| 布局 | 检查 Kotlin/Java 的 package 和实际路径，旧 `feature` 目录和包，以及未知源码所有者。 |

生产源集按源码路径和语法检查。测试源集允许访问内部实现，仍检查路径和旧包。检查器不构建完整的编译器类型系统。复杂表达式的推断类型、接收者成员分派、生成源码、反射、字符串路径、运行时选取的实现和 JNI 回调由编译、专门测试和代码审查验证。使用不同变体中的同名声明时，检查器可能保守记录多个候选依赖。[GitHub Actions](../../.github/workflows/android.yml)

## 新功能归属

1. 找到拥有状态与持久化操作的业务模块，在该模块放置流程、数据和界面代码。
2. 只为现有调用增加必要的读写契约。状态通过只读流公开，写操作明确命名业务意图。
3. 复用单一存储和现有事务，核对旧数据的读取与回填。更新 Manifest、R8 或 JNI 相关路径时同时验证打包与运行入口。
