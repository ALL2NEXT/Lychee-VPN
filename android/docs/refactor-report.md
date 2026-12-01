# Android 客户端重构交付报告

对比基线为 `8114e8c6`。本次范围为 Android 客户端、工程说明和 Android 验证工作流。客户端继续使用 Gradle `:app`。核心业务目录及配置边界见[模块边界](module-boundaries.md)。

## 源码变化

下列源码路径相对于 `app/src/main/java/io/github/all2next/vpn/`，测试按新归属迁移到 `app/src/test/java/`。

| 原归属 | 实际迁移或拆分 |
| --- | --- |
| `feature/` 中九个业务目录 | 迁入 `modules/`，同步调整 Kotlin 包、测试及 R8。Manifest 的 VPN 服务指向 `modules/connection/session/BoxVpnService`。 |
| `feature/home/MainViewModel.kt` | 首页聚合迁至 `modules/home/ui/HomeViewModel.kt`。`app/composition/ClientViewModel.kt` 负责组装作用域，逐项迁移见下表。 |
| `feature/account/AccountSessionCoordinator.kt`、`data/AccountManager.kt` 与 Retrofit 实现 | 账户流程在 `account/application/`，`AccountAccess`、`AccountSession` 和账户资料位于 `account/api/`。公告网络与未读状态迁到 `notification/{data,application}/`。流量、风险的 Retrofit 请求迁到各自所有者。账户综合导航入口为 `app/navigation/settings/AccountSettingsScreen.kt`。 |
| `feature/node/grouping/data/SubscriptionGroupCoordinator.kt` | 私人源流程归 `subscription/application/PersonalSources.kt`，Room 读写归 `subscription/data/PersonalSourceStore.kt`。官方源移除和刷新归 `SubscriptionRefresh.kt`。返回的操作结果归 `subscription/api/`。 |
| `feature/node/grouping/ui/` 与 `grouping/data/icon/` | 地区与仓库联合页面迁至 `subscription/ui/grouping/`，图标数据迁至 `subscription/data/icon/`。节点选择、分组计算和测试排序仍由 `node/` 持有。 |
| `shared/model/Node.kt`、`HomeNodeTestResultsEntity` | `Node` 保留为内核和业务共享的模型。Room 节点表实体与类型转换迁至 `core/database/NodeEntity.kt`。`NodeRepository`、`NodeTestResultsStore` 将查询及结果投影提供给节点流程。 |
| `feature/connection/session/ServiceManager.kt` 与 `BoxVpnService.kt` | 服务和状态发布留在 `connection/session/`。Intent 创建、传参常量移至 `VpnCommands.kt` 和 `VpnServiceIntent.kt`。连接动作进入 `connection/application/ConnectionController.kt`，备用节点通过 `ConnectionNodeInventory` 读取。 |
| `feature/home/data/PublicIpAddressDetector.kt` 与 `feature/node/testing/bandwidth/HysteriaBandwidthAdaptation.kt` | 出口 IP 探测及 Hy2 自适应归连接模块。连接出口使用现有 SOCKS 探测，测速端仍接受节点测试设置参数。 |
| `feature/routing/inbound/ui/PerAppInboundViewModel.kt` 与规则资源页面 | 分应用范围写入和规则资源操作迁入各自的路由控制器。应用名单的 HTTP 读取放在 `inbound/data/`。页面 ViewModel 保留页面作用域。VPN 与 LAN 的入站/出站页面归连接模块。 |
| `core/platform/security/NativeSecurityActions.kt` | 原 JNI/Android 桥接保持同一类名。报告过滤、去重、持久队列和重试迁入 `modules/security/application/SecurityFindingReporter.kt`，Retrofit 归 `security/data/`。 |
| `shared/model/`、`core/network/` 与原设置组件 | 地区和仓库筛选归节点规则，路由规则 JSON 编解码归路由数据，首页面板设置归首页。跨模块设置组件迁至 `shared/ui/components/`，Android 地址和连通性查询迁至 `core/platform/network/`。 |
| 单元测试和工程验证 | 更新过时测试的源码路径及已演进的外观、测速、路由 API。新增 `scripts/architecture/`，接入 `:app:check` 及 `.github/workflows/android.yml`。 |

### 原首页控制器的职责迁移

| 旧职责 | 新所有者 |
| --- | --- |
| 初次预加载、依赖组装、账户注销后的全局清理 | `app/composition`，调用账户、订阅和本地存储各自入口 |
| 页面显示、选中节点/分组展示及点击事件 | `home/ui/HomeViewModel`，显示偏好由 `HomeDisplaySettings` 提供 |
| 全局错误流 | 移除原来无人订阅的 `MainViewModel.error`。账户消息、操作结果回调及 VPN 服务的错误清理沿用原入口。 |
| 账户动作、启动认证、资料、会员与离线状态 | `account/application/AccountSessionCoordinator` |
| 公告请求、列表、未读、已读 | `notification/application/NotificationCenter` |
| 节点查询、选中状态和地区分组 | `node/application/NodeCatalog`、`node/data/NodeRepository` |
| 批量/单节点测试、进度、排序指标、结果持久化与取消 | `node/testing/NodeTesting`、现有执行器与协调器、`NodeTestResultsStore` |
| 地区补全和规则监听 | `node/location/NodeLocationSettings`、`NodeLocationEnrichment` |
| 官方源加载和刷新、私人源新增和修改 | `subscription/application/SubscriptionRefresh`、`PersonalSources` |
| VPN 启停、选线、入站、故障转移设置和出口 IP | `connection/application/ConnectionController`、`connection/session` |
| DNS、规则、分应用范围、IP 地址族 | `routing/application/RoutingSettingsController`、`routing/inbound/application` |
| 外观、后台地址和请求超时 | `settings/application/AppSettings` |

### 原集中式设置的职责迁移

| 旧偏好字段或功能 | 新读写实现 |
| --- | --- |
| 当前节点和分组、旧来源/地区筛选字段、地区查找方式 | `node/data/NodeSelectionPreferences.kt` |
| 首页及手动测速、TCPing 与带宽参数、列表最近测试项 | `node/data/NodeTestPreferences.kt` 和 `SpeedTestSettingsCodec.kt` |
| 本机代理模式、LAN 入站和 Hy2 参数 | `connection/data/ConnectionPreferences.kt` |
| 故障转移检测、策略和备用项 | `connection/data/FailoverPreferences.kt` |
| 核心分配与 sing-box/Xray 的 VPN 入站 | `core/engine/EnginePreferences.kt` |
| DNS 与规则、IP 地址族、全局/智能分应用范围 | `routing/data/RoutingPreferences.kt` 和 `RoutingProfilePreferences.kt` |
| 官方源缓存、范围、版本及启动刷新覆盖 | `subscription/data/SubscriptionPreferences.kt` |
| 首页模块与出口检测参数及旧面板字段迁移 | `home/data/HomePreferences.kt` |
| 全局外观及服务请求超时 | `settings/data/AppPreferences.kt` 和 `SkinSettingsCodec.kt` |
| VPN 启动快照、注销时整体清理 | `connection/data/ConnectionPreferences.kt` 组合一次性快照。注销由 `app/composition/LocalAccountDataReset.kt` 使用原有存储和清理顺序。 |

## 重构前的依赖

箭头指向业务源码的依赖方向。应用组装、核心基础设施与共享代码的总体关系见[客户端架构](architecture.md)。重构后的业务图见[模块边界](module-boundaries.md#业务模块依赖)。

```mermaid
flowchart LR
    oldHome["home"] --> account
    oldHome --> connection
    oldHome --> node
    oldHome --> routing
    oldHome --> settings
    oldHome --> subscription
    account --> settings
    account --> notification
    connection --> account
    connection --> settings
    node --> connection
    node --> settings
    node --> subscription
    routing --> account
    routing --> connection
    routing --> node
    routing --> settings
    security --> account
    subscription --> account
    subscription --> settings
```

基线还存在 VPN 通知反向引用 Activity、首页直接引用 Room 以及测速批处理和会话状态的文件环。架构计数使用同一检查器。统计基线时仅将临时源码树的 `feature` 名称归一为 `modules`，以便比较依赖，避免把整棵旧目录逐文件计为违规。基线与最终的组装入口按最终规则评估。

| 检查项 | 基线 | 重构后 |
| --- | ---: | ---: |
| 生产 Kotlin 与 Java 文件 | 212 | 266 |
| 文件依赖数 | 817 | 987 |
| 跨模块私有实现 | 73 | 0 |
| UI 直接访问底层网络 | 12 | 0 |
| 业务模块在数据层外访问存储 | 8 | 0 |
| 文件环相关诊断 | 8 | 0 |
| UI 直接访问存储 | 7 | 0 |
| 顶层反向依赖 | 1 | 0 |
| 诊断合计 | 109 | 0 |

## 兼容性与实际验证

- **Room 和账户**。`vpn.db` 沿用 SQLCipher 和 Room 17。基线、Debug 和 Release 的 KSP 生成结果具有相同的建表 SQL、索引、身份哈希 `99dfd1ff871dde71dd88f3f9613d8b7f` 与旧身份哈希 `e08aec9f4013fb71f0711459839856f7`。应用使用同一包名、版本号与签名。在隔离模拟器中，旧 APK 进入离线模式并导入一个测试 SOCKS 节点。最终 Debug 和 Release 均通过覆盖安装、冷启动，并读回离线账户、私人源和节点详情。Release 还单独验证了从旧 APK 直接覆盖安装的路径。
- **DataStore**。文件仍为 `settings.preferences_pb`。核对了 71 个静态键的名称和类型，以及按源记录启动刷新偏好的动态键前缀。JVM 测试覆盖选中分组及旧键、测速参数、订阅启动刷新例外和连接启动只读取一次一致快照。
- **Manifest、JNI 和 R8**。打包后的 VPN 服务保留 `BIND_VPN_SERVICE`、非导出属性和原有 Intent 过滤器。Release 的 R8 映射保留 `NativeSecurityDetector`、`NativeSecurityActions` 和 `NativeTransportCrypto` 的 JNI 类名。新旧 Debug APK 的 8 个 ARM64 原生库 SHA-256 一致，两个 Release 内核库也与基线一致。三个 APK 的 v2 签名通过 `apksigner` 校验，证书相同。
- **Android Lint**。为 API 24 和 25 的内核进程日志增加兼容读取路径，并修正已有的 Compose 资源访问。原有全量应用查询权限用于分应用代理名单。Lint 例外仅标注该权限声明。机器本地 SDK 路径使用 Java 属性格式转义，路径值未变。

以下 Gradle 命令在 `android/` 以 Windows wrapper 执行。类 Unix 环境可使用 `./gradlew`。

| 命令或验证 | 结果 |
| --- | --- |
| 基线 `gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --console=plain` | Debug 生产 Kotlin 编译通过。基线 JVM 测试源码与当时的外观、测速和入站 API 不兼容，任务在测试编译阶段停止。 |
| `gradlew.bat :app:check :app:assembleDebug :app:assembleRelease --continue --max-workers=4 --console=plain` | 通过。包含架构检查和 8 组正反例、Debug/Release Kotlin 与 Java 编译、214 个 JVM 测试、Android Lint（0 错误，130 警告）、ARM64 CMake/JNI 及内核打包、Release R8 与资源裁剪。 |
| `gradlew.bat --configure-on-demand :architectureCheck :architectureCheckTest -Parchitecture.graph` | 通过，输出各模块的依赖。Android GitHub Actions 已调用这两个校验任务。 |
| 在 `native/xray-runner` 执行 `go test -p=2 ./...` | 通过。包含 Kotlin 生成的配置和 DNS 回退等测试。 |
| 在 `native/singbox-runner` 执行 `go test -p=2 -tags=with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api,with_conntrack -c`，在隔离目录运行测试二进制 `-test.v` | Windows 主机测试通过。覆盖 42 个项目生成的配置及 LAN 流量统计和最终状态上报。隔离目录使用本项目的配置样例，原构建缓存里引用旧工作区绝对路径的可选私人样例未参与。Android 的完整构建标签另由 APK 构建覆盖。 |
| `apkanalyzer apk summary`、`apkanalyzer manifest print`、`apksigner verify --verbose --print-certs` | 包名、版本、VPN 服务权限和 APK 签名通过专项核对。 |
| `adb install -r`、`adb shell am start -W` 与 UI 检查 | 模拟器覆盖安装和冷启动通过。验证了离线账户、源列表、旧节点读取，以及 Debug 的通知授权、VPN 授权和服务入口。 |

### 验证边界

- APK 的 ARM64 内核通过 x86_64 模拟器转译。sing-box 与 Xray 在该环境单独运行 `--version` 均退出 139，连接流程在内核检查处中断。JNI 打包与类名已核对，真实 ARM64 设备的隧道流量、内核切换、HEV/TUN、自动重连与故障转移仍需设备验证。API 24 至 25 的进程日志路径已编译，实际运行未取样。
- 现有仓库没有可执行的 Android Instrumentation 测试源集。在线账户、真实订阅、公告与风险上报没有连接线上后台做端到端验证。对应的本地数据、配置、解析和队列行为由单元测试覆盖。GitHub Actions 配置已经接入，结果来自本地命令。
- 架构检查覆盖源文件中可静态解析的依赖。复杂接收者类型推断、生成源码、反射与 JNI 等运行时关系仍需编译、专项测试或审查。详细规则与范围见[模块边界](module-boundaries.md#自动化依赖检查)。

## 目录与路径索引

下列目录树来自版本库及本次新增源码，省略机器本地的缓存、签名文件和构建产物。

<details>
<summary>重构前的完整 Android 目录</summary>

```text
android/
├── app/
│   └── src/
│       ├── main/
│       │   ├── assets/
│       │   │   ├── licenses/
│       │   │   ├── routing-geo/
│       │   │   ├── routing-presets/
│       │   │   └── rule-sets/
│       │   ├── cpp/
│       │   │   ├── security/
│       │   │   └── transport/
│       │   │       └── tests/
│       │   ├── java/io/github/all2next/vpn/
│       │   │   ├── app/
│       │   │   │   ├── initialization/
│       │   │   │   └── navigation/
│       │   │   ├── core/
│       │   │   │   ├── database/
│       │   │   │   ├── datastore/
│       │   │   │   ├── engine/
│       │   │   │   │   ├── assets/
│       │   │   │   │   ├── singbox/
│       │   │   │   │   ├── tun/
│       │   │   │   │   └── xray/
│       │   │   │   ├── network/
│       │   │   │   │   ├── security/
│       │   │   │   │   ├── socks/
│       │   │   │   │   └── transport/
│       │   │   │   └── platform/
│       │   │   │       ├── configuration/
│       │   │   │       ├── launcher/
│       │   │   │       ├── process/
│       │   │   │       ├── security/
│       │   │   │       └── vpn/
│       │   │   ├── feature/
│       │   │   │   ├── account/
│       │   │   │   │   ├── data/
│       │   │   │   │   │   └── model/
│       │   │   │   │   └── ui/
│       │   │   │   ├── connection/
│       │   │   │   │   ├── failover/
│       │   │   │   │   │   └── ui/
│       │   │   │   │   ├── notification/
│       │   │   │   │   ├── session/
│       │   │   │   │   └── traffic/
│       │   │   │   ├── home/
│       │   │   │   │   ├── data/
│       │   │   │   │   ├── model/
│       │   │   │   │   └── ui/
│       │   │   │   ├── node/
│       │   │   │   │   ├── grouping/
│       │   │   │   │   │   ├── data/
│       │   │   │   │   │   │   └── icon/
│       │   │   │   │   │   ├── domain/
│       │   │   │   │   │   ├── model/
│       │   │   │   │   │   └── ui/
│       │   │   │   │   ├── location/
│       │   │   │   │   │   └── ui/
│       │   │   │   │   ├── testing/
│       │   │   │   │   │   ├── bandwidth/
│       │   │   │   │   │   ├── common/
│       │   │   │   │   │   ├── data/
│       │   │   │   │   │   ├── latency/
│       │   │   │   │   │   ├── linktype/
│       │   │   │   │   │   ├── model/
│       │   │   │   │   │   ├── ui/
│       │   │   │   │   │   └── unlock/
│       │   │   │   │   └── ui/
│       │   │   │   ├── notification/
│       │   │   │   │   ├── data/
│       │   │   │   │   └── ui/
│       │   │   │   ├── routing/
│       │   │   │   │   ├── assets/
│       │   │   │   │   ├── inbound/
│       │   │   │   │   │   └── ui/
│       │   │   │   │   └── ui/
│       │   │   │   ├── security/
│       │   │   │   ├── settings/
│       │   │   │   │   ├── data/
│       │   │   │   │   ├── ui/
│       │   │   │   │   └── update/
│       │   │   │   └── subscription/
│       │   │   │       ├── importer/
│       │   │   │       │   └── ui/
│       │   │   │       └── official/
│       │   │   └── shared/
│       │   │       ├── model/
│       │   │       ├── tasks/
│       │   │       ├── ui/
│       │   │       │   └── theme/
│       │   │       └── util/
│       │   ├── res/
│       │   │   ├── color-v31/
│       │   │   ├── drawable/
│       │   │   ├── drawable-nodpi/
│       │   │   ├── mipmap-anydpi/
│       │   │   ├── mipmap-anydpi-v26/
│       │   │   ├── mipmap-hdpi/
│       │   │   ├── mipmap-mdpi/
│       │   │   ├── mipmap-xhdpi/
│       │   │   ├── mipmap-xxhdpi/
│       │   │   ├── mipmap-xxxhdpi/
│       │   │   ├── values/
│       │   │   ├── values-night/
│       │   │   └── xml/
│       │   └── resources/
│       └── test/
│           ├── java/io/github/all2next/vpn/
│           │   ├── core/
│           │   │   ├── engine/
│           │   │   │   └── singbox/
│           │   │   └── network/
│           │   │       ├── security/
│           │   │       ├── socks/
│           │   │       └── transport/
│           │   ├── feature/
│           │   │   ├── account/
│           │   │   │   └── data/
│           │   │   ├── connection/
│           │   │   │   └── traffic/
│           │   │   ├── node/
│           │   │   │   ├── grouping/
│           │   │   │   │   └── domain/
│           │   │   │   ├── testing/
│           │   │   │   │   ├── latency/
│           │   │   │   │   ├── linktype/
│           │   │   │   │   └── unlock/
│           │   │   │   └── ui/
│           │   │   ├── settings/
│           │   │   │   └── data/
│           │   │   └── subscription/
│           │   │       └── importer/
│           │   └── shared/
│           │       ├── model/
│           │       └── util/
│           └── resources/
├── docs/
├── gradle/
│   └── wrapper/
├── native/
│   ├── hev-runner/
│   ├── singbox-runner/
│   ├── tunfd/
│   └── xray-runner/
└── scripts/
```

</details>

<details>
<summary>重构后的完整 Android 目录</summary>

```text
android/
├── app/
│   └── src/
│       ├── main/
│       │   ├── assets/
│       │   │   ├── licenses/
│       │   │   ├── routing-geo/
│       │   │   ├── routing-presets/
│       │   │   └── rule-sets/
│       │   ├── cpp/
│       │   │   ├── security/
│       │   │   └── transport/
│       │   │       └── tests/
│       │   ├── java/io/github/all2next/vpn/
│       │   │   ├── app/
│       │   │   │   ├── composition/
│       │   │   │   ├── initialization/
│       │   │   │   └── navigation/
│       │   │   │       └── settings/
│       │   │   ├── core/
│       │   │   │   ├── database/
│       │   │   │   ├── datastore/
│       │   │   │   ├── engine/
│       │   │   │   │   ├── assets/
│       │   │   │   │   ├── singbox/
│       │   │   │   │   ├── tun/
│       │   │   │   │   └── xray/
│       │   │   │   ├── network/
│       │   │   │   │   ├── security/
│       │   │   │   │   ├── socks/
│       │   │   │   │   └── transport/
│       │   │   │   └── platform/
│       │   │   │       ├── configuration/
│       │   │   │       ├── launcher/
│       │   │   │       ├── network/
│       │   │   │       ├── process/
│       │   │   │       ├── security/
│       │   │   │       └── vpn/
│       │   │   ├── modules/
│       │   │   │   ├── account/
│       │   │   │   │   ├── api/
│       │   │   │   │   ├── application/
│       │   │   │   │   ├── data/
│       │   │   │   │   │   └── model/
│       │   │   │   │   └── ui/
│       │   │   │   ├── connection/
│       │   │   │   │   ├── api/
│       │   │   │   │   ├── application/
│       │   │   │   │   ├── data/
│       │   │   │   │   ├── diagnostics/
│       │   │   │   │   ├── failover/
│       │   │   │   │   │   └── ui/
│       │   │   │   │   ├── notification/
│       │   │   │   │   ├── session/
│       │   │   │   │   ├── traffic/
│       │   │   │   │   └── ui/
│       │   │   │   ├── home/
│       │   │   │   │   ├── api/
│       │   │   │   │   ├── application/
│       │   │   │   │   ├── data/
│       │   │   │   │   └── ui/
│       │   │   │   ├── node/
│       │   │   │   │   ├── api/
│       │   │   │   │   │   └── ui/
│       │   │   │   │   ├── application/
│       │   │   │   │   ├── data/
│       │   │   │   │   ├── grouping/
│       │   │   │   │   │   └── domain/
│       │   │   │   │   ├── location/
│       │   │   │   │   │   └── ui/
│       │   │   │   │   └── testing/
│       │   │   │   │       ├── bandwidth/
│       │   │   │   │       ├── common/
│       │   │   │   │       ├── data/
│       │   │   │   │       ├── latency/
│       │   │   │   │       ├── linktype/
│       │   │   │   │       ├── ui/
│       │   │   │   │       └── unlock/
│       │   │   │   ├── notification/
│       │   │   │   │   ├── api/
│       │   │   │   │   ├── application/
│       │   │   │   │   ├── data/
│       │   │   │   │   └── ui/
│       │   │   │   ├── routing/
│       │   │   │   │   ├── application/
│       │   │   │   │   ├── assembly/
│       │   │   │   │   ├── assets/
│       │   │   │   │   │   ├── application/
│       │   │   │   │   │   └── ui/
│       │   │   │   │   ├── data/
│       │   │   │   │   ├── inbound/
│       │   │   │   │   │   ├── application/
│       │   │   │   │   │   ├── data/
│       │   │   │   │   │   └── ui/
│       │   │   │   │   └── ui/
│       │   │   │   ├── security/
│       │   │   │   │   ├── api/
│       │   │   │   │   ├── application/
│       │   │   │   │   └── data/
│       │   │   │   ├── settings/
│       │   │   │   │   ├── application/
│       │   │   │   │   ├── data/
│       │   │   │   │   ├── ui/
│       │   │   │   │   └── update/
│       │   │   │   └── subscription/
│       │   │   │       ├── api/
│       │   │   │       ├── application/
│       │   │   │       ├── data/
│       │   │   │       │   └── icon/
│       │   │   │       ├── importer/
│       │   │   │       │   └── ui/
│       │   │   │       ├── official/
│       │   │   │       └── ui/
│       │   │   │           └── grouping/
│       │   │   └── shared/
│       │   │       ├── model/
│       │   │       ├── tasks/
│       │   │       ├── ui/
│       │   │       │   ├── components/
│       │   │       │   └── theme/
│       │   │       └── util/
│       │   ├── res/
│       │   │   ├── color-v31/
│       │   │   ├── drawable/
│       │   │   ├── drawable-nodpi/
│       │   │   ├── mipmap-anydpi/
│       │   │   ├── mipmap-anydpi-v26/
│       │   │   ├── mipmap-hdpi/
│       │   │   ├── mipmap-mdpi/
│       │   │   ├── mipmap-xhdpi/
│       │   │   ├── mipmap-xxhdpi/
│       │   │   ├── mipmap-xxxhdpi/
│       │   │   ├── values/
│       │   │   ├── values-night/
│       │   │   └── xml/
│       │   └── resources/
│       └── test/
│           ├── java/io/github/all2next/vpn/
│           │   ├── core/
│           │   │   ├── datastore/
│           │   │   ├── engine/
│           │   │   │   └── singbox/
│           │   │   └── network/
│           │   │       ├── security/
│           │   │       ├── socks/
│           │   │       └── transport/
│           │   ├── modules/
│           │   │   ├── account/
│           │   │   │   └── data/
│           │   │   ├── connection/
│           │   │   │   ├── data/
│           │   │   │   └── traffic/
│           │   │   ├── node/
│           │   │   │   ├── api/
│           │   │   │   │   └── ui/
│           │   │   │   ├── data/
│           │   │   │   ├── grouping/
│           │   │   │   │   └── domain/
│           │   │   │   └── testing/
│           │   │   │       ├── latency/
│           │   │   │       ├── linktype/
│           │   │   │       └── unlock/
│           │   │   ├── security/
│           │   │   │   └── application/
│           │   │   ├── settings/
│           │   │   │   └── data/
│           │   │   └── subscription/
│           │   │       ├── data/
│           │   │       └── importer/
│           │   └── shared/
│           │       ├── model/
│           │       └── util/
│           └── resources/
├── docs/
├── gradle/
│   └── wrapper/
├── native/
│   ├── hev-runner/
│   ├── singbox-runner/
│   ├── tunfd/
│   └── xray-runner/
└── scripts/
    └── architecture/
```

</details>

<details>
<summary>源码和测试逐文件迁移索引</summary>

路径以源集的 `java/io/github/all2next/vpn/` 为根，保留 `main/` 和 `test/` 以区分源集。拆分新增的契约、数据实现及校验机制见前文。

| 原路径 | 新路径 |
| --- | --- |
| `main/core/network/NetworkUtils.kt` | `main/core/platform/network/NetworkUtils.kt` |
| `main/feature/account/AccountSessionCoordinator.kt` | `main/modules/account/application/AccountSessionCoordinator.kt` |
| `main/feature/account/data/AccountApi.kt` | `main/modules/account/data/AccountApi.kt` |
| `main/feature/account/data/AccountManager.kt` | `main/modules/account/data/AccountManager.kt` |
| `main/feature/account/data/AccountPreferences.kt` | `main/modules/account/data/AccountPreferences.kt` |
| `main/feature/account/data/model/AccountApiModels.kt` | `main/modules/account/data/model/AccountApiModels.kt` |
| `main/feature/account/ui/AccountSettingsContent.kt` | `main/modules/account/ui/AccountSettingsContent.kt` |
| `main/feature/account/ui/AccountSettingsScreen.kt` | `main/app/navigation/settings/AccountSettingsScreen.kt` |
| `main/feature/account/ui/StartupAccountScreen.kt` | `main/modules/account/ui/StartupAccountScreen.kt` |
| `main/feature/connection/failover/FailoverCandidates.kt` | `main/modules/connection/failover/FailoverCandidates.kt` |
| `main/feature/connection/failover/VpnFailoverMonitor.kt` | `main/modules/connection/failover/VpnFailoverMonitor.kt` |
| `main/feature/connection/failover/ui/FailoverSettingsContent.kt` | `main/modules/connection/failover/ui/FailoverSettingsContent.kt` |
| `main/feature/connection/notification/VpnNotificationFactory.kt` | `main/modules/connection/notification/VpnNotificationFactory.kt` |
| `main/feature/connection/session/BoxVpnService.kt` | `main/modules/connection/session/BoxVpnService.kt` |
| `main/feature/connection/session/ServiceManager.kt` | `main/modules/connection/session/ServiceManager.kt` |
| `main/feature/connection/traffic/LocalTrafficUsageStore.kt` | `main/modules/connection/traffic/LocalTrafficUsageStore.kt` |
| `main/feature/connection/traffic/TrafficReporter.kt` | `main/modules/connection/traffic/TrafficReporter.kt` |
| `main/feature/home/MainViewModel.kt` | `main/modules/home/ui/HomeViewModel.kt`, `main/app/composition/ClientViewModel.kt` |
| `main/feature/home/data/PublicIpAddressDetector.kt` | `main/modules/connection/diagnostics/PublicIpAddressDetector.kt` |
| `main/feature/home/model/IpAddressDetectionState.kt` | `main/modules/connection/api/IpAddressDetectionState.kt` |
| `main/feature/home/ui/ConnectButton.kt` | `main/modules/home/ui/ConnectButton.kt` |
| `main/feature/home/ui/DrawerContent.kt` | `main/modules/home/ui/DrawerContent.kt` |
| `main/feature/home/ui/HomeIpAddressTestCard.kt` | `main/modules/home/ui/HomeIpAddressTestCard.kt` |
| `main/feature/home/ui/HomeNavigation.kt` | `main/modules/home/ui/HomeNavigation.kt` |
| `main/feature/home/ui/HomeStatusCards.kt` | `main/modules/home/ui/HomeStatusCards.kt` |
| `main/feature/home/ui/MainScreen.kt` | `main/modules/home/ui/MainScreen.kt` |
| `main/feature/home/ui/NodeSelector.kt` | `main/modules/home/ui/NodeSelector.kt` |
| `main/feature/node/grouping/README.md` | `main/modules/node/grouping/README.md` |
| `main/feature/node/grouping/data/SubscriptionGroupCoordinator.kt` | `main/modules/subscription/application/PersonalSources.kt`, `main/modules/subscription/application/SubscriptionRefresh.kt`, `main/modules/subscription/data/PersonalSourceStore.kt` |
| `main/feature/node/grouping/data/icon/PersonalSourceIconStore.kt` | `main/modules/subscription/data/icon/PersonalSourceIconStore.kt` |
| `main/feature/node/grouping/data/icon/SubscriptionFaviconLoader.kt` | `main/modules/subscription/data/icon/SubscriptionFaviconLoader.kt` |
| `main/feature/node/grouping/domain/CountryGroupingStrategy.kt` | `main/modules/node/api/CountryGroupingStrategy.kt` |
| `main/feature/node/grouping/domain/NodeTestResultOrdering.kt` | `main/modules/node/grouping/domain/NodeTestResultOrdering.kt` |
| `main/feature/node/grouping/domain/SpeedTestCandidateSelector.kt` | `main/modules/node/grouping/domain/SpeedTestCandidateSelector.kt` |
| `main/feature/node/grouping/domain/SubscriptionGroupingStrategy.kt` | `main/modules/node/grouping/domain/SubscriptionGroupingStrategy.kt` |
| `main/feature/node/grouping/model/CountryGroupingSourceOption.kt` | `main/modules/subscription/ui/grouping/CountryGroupingSourceOption.kt` |
| `main/feature/node/grouping/model/CountryOption.kt` | `main/modules/node/api/CountryOption.kt` |
| `main/feature/node/grouping/ui/CountryGroupingScreen.kt` | `main/modules/subscription/ui/grouping/CountryGroupingScreen.kt` |
| `main/feature/node/grouping/ui/NodeGroupingDestination.kt` | `main/modules/subscription/ui/grouping/NodeGroupingDestination.kt` |
| `main/feature/node/grouping/ui/NodeGroupingScreenState.kt` | `main/modules/subscription/ui/grouping/NodeGroupingScreenState.kt` |
| `main/feature/node/grouping/ui/SideExpandableActionMenu.kt` | `main/modules/subscription/ui/grouping/SideExpandableActionMenu.kt` |
| `main/feature/node/grouping/ui/SubscriptionGroupSelectionComponents.kt` | `main/modules/subscription/ui/grouping/SubscriptionGroupSelectionComponents.kt` |
| `main/feature/node/grouping/ui/SubscriptionGroupSelectionScreen.kt` | `main/modules/subscription/ui/grouping/SubscriptionGroupSelectionScreen.kt` |
| `main/feature/node/grouping/ui/SubscriptionGroupingDestination.kt` | `main/modules/subscription/ui/grouping/SubscriptionGroupingDestination.kt` |
| `main/feature/node/grouping/ui/SubscriptionGroupingScreen.kt` | `main/modules/subscription/ui/grouping/SubscriptionGroupingScreen.kt` |
| `main/feature/node/grouping/ui/SubscriptionNodeListItem.kt` | `main/modules/subscription/ui/grouping/SubscriptionNodeListItem.kt` |
| `main/feature/node/location/NodeLocationEnrichment.kt` | `main/modules/node/location/NodeLocationEnrichment.kt` |
| `main/feature/node/location/NodeLocationResolver.kt` | `main/modules/node/location/NodeLocationResolver.kt` |
| `main/feature/node/location/XrayGeoIpDatabase.kt` | `main/modules/node/location/XrayGeoIpDatabase.kt` |
| `main/feature/node/location/ui/RegionLookupSettingsScreen.kt` | `main/modules/node/location/ui/RegionLookupSettingsScreen.kt` |
| `main/feature/node/testing/HomeCandidateTestRunner.kt` | `main/modules/node/testing/HomeCandidateTestRunner.kt` |
| `main/feature/node/testing/NodeTestCoordinator.kt` | `main/modules/node/testing/NodeTestCoordinator.kt` |
| `main/feature/node/testing/NodeTestExecutor.kt` | `main/modules/node/testing/NodeTestExecutor.kt` |
| `main/feature/node/testing/bandwidth/HysteriaBandwidthAdaptation.kt` | `main/modules/connection/application/HysteriaBandwidthAdaptation.kt` |
| `main/feature/node/testing/bandwidth/NodeDownloadBandwidthTester.kt` | `main/modules/node/testing/bandwidth/NodeDownloadBandwidthTester.kt` |
| `main/feature/node/testing/bandwidth/SpeedTestService.kt` | `main/modules/connection/application/SpeedTestService.kt` |
| `main/feature/node/testing/common/NodeTestProxyManager.kt` | `main/modules/node/testing/common/NodeTestProxyManager.kt` |
| `main/feature/node/testing/data/HomeTestResultCodec.kt` | `main/modules/node/testing/data/HomeTestResultCodec.kt` |
| `main/feature/node/testing/latency/LatencyTester.kt` | `main/modules/node/testing/latency/LatencyTester.kt` |
| `main/feature/node/testing/latency/SingBoxUrlTestBatch.kt` | `main/modules/node/testing/latency/SingBoxUrlTestBatch.kt` |
| `main/feature/node/testing/latency/UrlTestManager.kt` | `main/modules/node/testing/latency/UrlTestManager.kt` |
| `main/feature/node/testing/latency/UrlTestSamplePolicy.kt` | `main/modules/node/testing/latency/UrlTestSamplePolicy.kt` |
| `main/feature/node/testing/latency/XrayUrlTestBatch.kt` | `main/modules/node/testing/latency/XrayUrlTestBatch.kt` |
| `main/feature/node/testing/linktype/LinkTypeTest.kt` | `main/modules/node/testing/linktype/LinkTypeTest.kt` |
| `main/feature/node/testing/model/NodeTestUiState.kt` | `main/modules/node/api/NodeTestUiState.kt` |
| `main/feature/node/testing/ui/IpAddressTestSettingsEditorContent.kt` | `main/modules/node/testing/ui/IpAddressTestSettingsEditorContent.kt` |
| `main/feature/node/testing/ui/SpeedTestSettingsEditorContent.kt` | `main/modules/node/testing/ui/SpeedTestSettingsEditorContent.kt` |
| `main/feature/node/testing/ui/SpeedTestSettingsScreen.kt` | `main/modules/node/testing/ui/SpeedTestSettingsScreen.kt` |
| `main/feature/node/testing/ui/UnlockTestIcons.kt` | `main/modules/node/api/ui/UnlockTestIcons.kt` |
| `main/feature/node/testing/unlock/UnlockTestModels.kt` | `main/modules/node/testing/unlock/UnlockTestModels.kt` |
| `main/feature/node/testing/unlock/UnlockTestRunner.kt` | `main/modules/node/testing/unlock/UnlockTestRunner.kt` |
| `main/feature/node/ui/NodeProtocolDisplay.kt` | `main/modules/node/api/ui/NodeProtocolDisplay.kt` |
| `main/feature/notification/data/NotificationApi.kt` | `main/modules/notification/data/NotificationApi.kt` |
| `main/feature/notification/data/NotificationModels.kt` | `main/modules/notification/data/NotificationModels.kt` |
| `main/feature/notification/ui/NotificationCenterContent.kt` | `main/modules/notification/ui/NotificationCenterContent.kt` |
| `main/feature/routing/RoutingSettingsController.kt` | `main/modules/routing/application/RoutingSettingsController.kt` |
| `main/feature/routing/assets/RoutingAssetsScreen.kt` | `main/modules/routing/assets/ui/RoutingAssetsScreen.kt` |
| `main/feature/routing/assets/RoutingAssetsViewModel.kt` | `main/modules/routing/assets/ui/RoutingAssetsViewModel.kt`, `main/modules/routing/assets/application/RoutingAssetsController.kt` |
| `main/feature/routing/inbound/ui/PerAppInboundScreen.kt` | `main/modules/routing/inbound/ui/PerAppInboundScreen.kt` |
| `main/feature/routing/inbound/ui/PerAppInboundViewModel.kt` | `main/modules/routing/inbound/ui/PerAppInboundViewModel.kt`, `main/modules/routing/inbound/application/PerAppInboundController.kt`, `main/modules/routing/inbound/data/ProxyPackagesRemote.kt` |
| `main/feature/routing/ui/CoreRoutingScreen.kt` | `main/modules/routing/ui/CoreRoutingScreen.kt` |
| `main/feature/routing/ui/InboundOutboundScreen.kt` | `main/modules/connection/ui/InboundOutboundScreen.kt` |
| `main/feature/routing/ui/InboundOutboundScreenState.kt` | `main/modules/connection/api/ConnectionActions.kt`, `main/modules/node/api/NodeGroups.kt` |
| `main/feature/routing/ui/RoutingConnectionSettings.kt` | `main/modules/routing/ui/RoutingConnectionSettings.kt` |
| `main/feature/routing/ui/SmartRoutingRuleEditor.kt` | `main/modules/routing/ui/SmartRoutingRuleEditor.kt` |
| `main/feature/routing/ui/SplitRoutingSettingsScreen.kt` | `main/modules/routing/ui/SplitRoutingSettingsScreen.kt` |
| `main/feature/security/SecurityReporting.kt` | `main/modules/security/data/SecurityReporting.kt` |
| `main/feature/settings/data/FailoverPreferences.kt` | `main/modules/connection/data/FailoverPreferences.kt` |
| `main/feature/settings/data/RoutingPreferences.kt` | `main/modules/routing/data/RoutingPreferences.kt` |
| `main/feature/settings/data/SettingsRepository.kt` | `main/modules/connection/data/ConnectionPreferences.kt`, `main/core/engine/EnginePreferences.kt`, `main/modules/routing/data/RoutingProfilePreferences.kt`, `main/modules/node/data/NodeSelectionPreferences.kt`, `main/modules/node/data/NodeTestPreferences.kt`, `main/modules/settings/data/AppPreferences.kt`, `main/modules/home/data/HomePreferences.kt` |
| `main/feature/settings/data/SkinSettingsCodec.kt` | `main/modules/settings/data/SkinSettingsCodec.kt` |
| `main/feature/settings/data/SpeedTestSettingsCodec.kt` | `main/modules/node/data/SpeedTestSettingsCodec.kt` |
| `main/feature/settings/data/SubscriptionPreferences.kt` | `main/modules/subscription/data/SubscriptionPreferences.kt` |
| `main/feature/settings/ui/AboutDialog.kt` | `main/modules/settings/ui/AboutDialog.kt` |
| `main/feature/settings/ui/OtherConfigScreen.kt` | `main/modules/settings/ui/OtherConfigScreen.kt` |
| `main/feature/settings/ui/RoutingConnectionSettings.kt` | `main/modules/settings/ui/RoutingConnectionSettings.kt` |
| `main/feature/settings/ui/SettingsList.kt` | `main/shared/ui/components/SettingsList.kt` |
| `main/feature/settings/ui/SkinComponents.kt` | `main/modules/settings/ui/SkinComponents.kt` |
| `main/feature/settings/ui/SkinSettingsScreen.kt` | `main/modules/settings/ui/SkinSettingsScreen.kt` |
| `main/feature/settings/update/AppUpdateApi.kt` | `main/modules/settings/update/AppUpdateApi.kt` |
| `main/feature/settings/update/AppUpdateChecker.kt` | `main/modules/settings/update/AppUpdateChecker.kt` |
| `main/feature/settings/update/AppUpdateModels.kt` | `main/modules/settings/update/AppUpdateModels.kt` |
| `main/feature/subscription/SubscriptionApi.kt` | `main/modules/subscription/SubscriptionApi.kt` |
| `main/feature/subscription/SubscriptionListParser.kt` | `main/modules/subscription/SubscriptionListParser.kt` |
| `main/feature/subscription/SubscriptionParser.kt` | `main/modules/subscription/SubscriptionParser.kt` |
| `main/feature/subscription/SubscriptionRequests.kt` | `main/modules/subscription/SubscriptionRequests.kt` |
| `main/feature/subscription/SubscriptionUserInfo.kt` | `main/modules/subscription/SubscriptionUserInfo.kt` |
| `main/feature/subscription/importer/ClashYamlParser.kt` | `main/modules/subscription/importer/ClashYamlParser.kt` |
| `main/feature/subscription/importer/JsonSubscriptionParser.kt` | `main/modules/subscription/importer/JsonSubscriptionParser.kt` |
| `main/feature/subscription/importer/NodeUriEncoder.kt` | `main/modules/subscription/importer/NodeUriEncoder.kt` |
| `main/feature/subscription/importer/SubscriptionConverter.kt` | `main/modules/subscription/importer/SubscriptionConverter.kt` |
| `main/feature/subscription/importer/SubscriptionImportService.kt` | `main/modules/subscription/importer/SubscriptionImportService.kt` |
| `main/feature/subscription/importer/SubscriptionInputDetector.kt` | `main/modules/subscription/importer/SubscriptionInputDetector.kt` |
| `main/feature/subscription/importer/SubscriptionTextNormalizer.kt` | `main/modules/subscription/importer/SubscriptionTextNormalizer.kt` |
| `main/feature/subscription/importer/ui/QrScannerScreen.kt` | `main/modules/subscription/importer/ui/QrScannerScreen.kt` |
| `main/feature/subscription/official/OfficialSubscriptionRefresh.kt` | `main/modules/subscription/official/OfficialSubscriptionRefresh.kt` |
| `main/feature/subscription/official/SubscriptionDataLoader.kt` | `main/modules/subscription/official/SubscriptionDataLoader.kt` |
| `main/shared/model/CountryGroupingSourceResolver.kt` | `main/modules/node/grouping/domain/CountryGroupingSourceResolver.kt` |
| `main/shared/model/HomeModuleSettings.kt` | `main/modules/home/api/HomeModuleSettings.kt` |
| `main/shared/model/NodeTestResultDisplaySelection.kt` | `main/modules/node/api/NodeTestResultDisplaySelection.kt` |
| `main/shared/model/RegionLookupMethod.kt` | `main/modules/node/api/RegionLookupMethod.kt` |
| `main/shared/model/SmartRoutingRulesCodec.kt` | `main/modules/routing/data/SmartRoutingRulesCodec.kt` |
| `main/shared/model/WarehouseGroupingCountryResolver.kt` | `main/modules/node/grouping/domain/WarehouseGroupingCountryResolver.kt` |
| `test/feature/account/data/AccountManagerTest.kt` | `test/modules/account/data/AccountManagerTest.kt` |
| `test/feature/connection/traffic/TrafficReporterTest.kt` | `test/modules/connection/traffic/TrafficReporterTest.kt` |
| `test/feature/node/grouping/domain/CountryGroupingStrategyTest.kt` | `test/modules/node/grouping/domain/CountryGroupingStrategyTest.kt` |
| `test/feature/node/grouping/domain/NodeTestResultOrderingTest.kt` | `test/modules/node/grouping/domain/NodeTestResultOrderingTest.kt` |
| `test/feature/node/grouping/domain/SpeedTestCandidateSelectorTest.kt` | `test/modules/node/grouping/domain/SpeedTestCandidateSelectorTest.kt` |
| `test/feature/node/grouping/domain/SubscriptionGroupingStrategyTest.kt` | `test/modules/node/grouping/domain/SubscriptionGroupingStrategyTest.kt` |
| `test/feature/node/testing/latency/LatencyTesterProgressTest.kt` | `test/modules/node/testing/latency/LatencyTesterProgressTest.kt` |
| `test/feature/node/testing/latency/UrlTestSamplePolicyTest.kt` | `test/modules/node/testing/latency/UrlTestSamplePolicyTest.kt` |
| `test/feature/node/testing/linktype/LinkTypeTestTest.kt` | `test/modules/node/testing/linktype/LinkTypeTestTest.kt` |
| `test/feature/node/testing/unlock/UnlockTestClassifierTest.kt` | `test/modules/node/testing/unlock/UnlockTestClassifierTest.kt` |
| `test/feature/node/ui/NodeProtocolDisplayTest.kt` | `test/modules/node/api/ui/NodeProtocolDisplayTest.kt` |
| `test/feature/settings/data/LanInboundSettingsTest.kt` | `test/modules/connection/data/LanInboundSettingsTest.kt` |
| `test/feature/settings/data/SelectedNodeGroupSettingsTest.kt` | `test/modules/node/data/SelectedNodeGroupSettingsTest.kt`, `test/modules/settings/data/AppPreferencesTest.kt`, `test/modules/node/data/NodeTestPreferencesTest.kt`, `test/modules/subscription/data/SubscriptionPreferencesTest.kt` |
| `test/feature/subscription/SubscriptionListParserTest.kt` | `test/modules/subscription/SubscriptionListParserTest.kt` |
| `test/feature/subscription/SubscriptionRequestsTest.kt` | `test/modules/subscription/SubscriptionRequestsTest.kt` |
| `test/feature/subscription/SubscriptionUserInfoTest.kt` | `test/modules/subscription/SubscriptionUserInfoTest.kt` |
| `test/feature/subscription/importer/ClashYamlParserTest.kt` | `test/modules/subscription/importer/ClashYamlParserTest.kt` |
| `test/feature/subscription/importer/ImportedJsonNodeTest.kt` | `test/modules/subscription/importer/ImportedJsonNodeTest.kt` |
| `test/feature/subscription/importer/SubscriptionConverterTest.kt` | `test/modules/subscription/importer/SubscriptionConverterTest.kt` |
| `test/feature/subscription/importer/SubscriptionImportUrlTest.kt` | `test/modules/subscription/importer/SubscriptionImportUrlTest.kt` |
| `test/feature/subscription/importer/UniversalSubscriptionImportTest.kt` | `test/modules/subscription/importer/UniversalSubscriptionImportTest.kt` |
| `test/shared/model/SpeedTestSchemeTest.kt` | `test/shared/model/SpeedTestSettingsTest.kt` |

</details>
