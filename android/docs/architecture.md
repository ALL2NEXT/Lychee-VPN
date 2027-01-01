# Android 客户端架构

客户端的生产应用和测试均在 Gradle `:app` 下。生产源码以 `app/src/main/java/io/github/all2next/vpn/` 为根。业务状态随业务能力维护，通过参数或只读流传给页面。模块地图、公开契约和依赖检查见[模块边界](module-boundaries.md)。历史目录和迁移清单见[重构报告](refactor-report.md)。

| 顶层源码 | 职责 |
| --- | --- |
| `app/` | `MainActivity` 处理 VPN 和通知权限。`initialization/` 管理进程启动。`composition/` 创建业务实例。`navigation/` 组装 Compose 路由及多模块页面。 |
| `modules/` | 账户、连接、首页、节点、公告、路由、安全、设置及订阅的业务规则、状态、数据访问与 UI。 |
| `core/` | Room/SQLCipher、DataStore、HTTP 与加密传输、Android 平台及 JNI，以及 sing-box 和 HEV/TUN 适配。 |
| `shared/` | 引擎和业务使用的节点及运行参数契约、主题和跨模块 Compose 组件，以及通用工具。 |

```mermaid
flowchart LR
    App["app"] --> Modules["modules"]
    App --> Core["core"]
    Modules --> Core
    Modules --> Shared["shared"]
    Core --> Shared
    App --> Shared
```

## 页面与源码

| 页面 | 主要入口 |
| --- | --- |
| 底部导航与首页 | `modules/home/ui/HomeNavigation.kt` 定义标签和图标，`HomeViewModel.kt` 聚合首页状态 |
| 地区 | `modules/subscription/ui/grouping/ConnectionGroupingScreen.kt` 组合候选分组和运行快照，`modules/node/grouping/domain/ConnectionGroups.kt` 生成地区重构分组 |
| 节点源 | `modules/subscription/ui/grouping/SubscriptionGroupSelectionScreen.kt` 管理来源列表，`SubscriptionGroupingScreen.kt` 展示详情 |
| 设置 | `app/navigation/settings/SettingsScreen.kt` 组织入口，`modules/node/testing/ui/SpeedTestSettingsScreen.kt` 管理节点测试设置 |

## 状态与生命周期

`ClientViewModel` 使用 Activity 的 `viewModelScope` 组装账户、节点、测试、订阅、路由及设置。Room 在 IO 调度器预打开，节点和订阅的数据层共享打开结果。各控制器保存自己的任务句柄和只读投影。首页 `HomeViewModel` 从 `NodeGroups`、`NodeTests` 和 `ConnectionActions` 读取节点、测试及连接状态。首页测试通过节点模块执行，测试结果与连接选择分别管理。分应用代理和规则资源页面沿用目标页面的 ViewModel 作用域。

首次显示时节点释放原有初始化门控，订阅加载缓存，再根据账户状态执行启动刷新。账户切换在账号写入成功后刷新官方源。账户注销还通过应用组装点执行原有的本地清理顺序。应用内公告按后台地址与账号作用域加载、更新未读状态和处理乐观已读。官方源更新时通过安全模块调用 JNI，检测结果随官方目录和订阅请求提交。

## 数据和配置

- `core/database` 保存 SQLCipher 打开流程、Room schema、迁移和事务。`NodeEntity` 按原有 `nodes` 列写入。Room 读取使用无注解的 `shared/model/Node` 投影。节点数据层把测试表 JSON 转成带类型的结果，订阅数据层管理私人分组属性、订阅用量和节点成员事务。
- `core/datastore/SettingsDataStore.kt` 维护唯一的 `settings` 委托。节点选择与分组、节点测试、连接、路由与入站、订阅缓存与刷新、首页显示、外观与请求超时各有读写实现。引擎配置维护 VPN 入站模式。
- 节点来源筛选、局域网与本机代理模式、首页显示偏好分别由对应模块维护。VPN 启动先取得一个 `Preferences` 快照，再用连接分组设置和路由的解码器读取该快照中的字段。各页面通过所属业务动作保存设置。
- Backend Retrofit 接口、传输模型和缓存读取位于业务数据路径。`account/data` 保留设备标识与账户资料的 SharedPreferences，并用 Android Keystore 保护独立凭证文件。官方 HTTP 请求在加密前注入 Access Token。网络失败时可保留账户资料、订阅缓存和本地 VPN 配置。[客户端鉴权](../../backend/docs/client-auth.md)

## VPN 服务和引擎

`modules/connection/session/BoxVpnService` 是 Manifest 中的 Android VPN 前台服务。连接模块管理启停 intent、分组运行状态、系统通知及流量上报。Activity 权限回调触发连接动作。系统通知从应用取得显式 Activity intent。连接模块经节点 API 只加载当前连接分组的可用兼容节点，生成 `proxy -> auto + 节点` 单层出站。同组切换经本地 Clash API 修改 Selector；跨分组时校验新配置并替换内核，同时保留现有 TUN 数据面。

`core/platform/vpn/AndroidVpnHost` 管理 Android 网络与 VPN 平台接口。`core/engine` 的 `CoreSessionController` 管理原生会话切换，`VpnSessionFactory` 准备引擎和通道，sing-box 适配器生成运行配置并控制进程，`core/engine/tun` 管理 HEV 和 TUN 文件描述符。进程、JNI 和安全检测桥接继续使用原有原生构建入口。

[网络与订阅](network-architecture.md)说明导入流程和请求归属。[单内核架构](native-core-design.md)说明双栈 TUN、内核升级和配置验证。
