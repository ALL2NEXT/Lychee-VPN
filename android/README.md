# Lychee VPN Android 客户端

应用 ID 和源码命名空间为 `io.github.all2next.vpn`。项目使用一个 Gradle `:app` 模块，生成 `arm64-v8a` APK。应用版本以 [version.properties](version.properties) 为准，应用名、品牌和正式包文件名见 [branding.properties](branding.properties)。

## 使用客户端

| 底部入口 | 常用操作 |
| --- | --- |
| 首页 | 查看连接状态、当前出口和流量。选择或连接线路后，可单独执行测试项。 |
| 地区 | 点按地区卡片选择分组，长按后可进入详情、定位当前节点或测速。右上角“来源”控制参与分组的官方源和私人源。 |
| 节点源 | 查看官方源和私人源，使用加号新建分组，进入分组管理节点。 |
| 设置 | 管理账户、网络、分流、DNS、局域网共享、节点测试、核心、资源文件和外观。 |

### 添加和更新私人源

在“节点源”点加号。新建时名称可留空。订阅分组优先取链接片段、响应头或订阅正文中的名称，再回退到主机名。普通分组默认名为“普通分组”。自动命名遇到重名时会追加数字。

- **普通分组**可以先建空组。长按分组选择“导入节点”，或从分组详情打开导入窗口。支持手动输入、剪贴板、二维码和文件。导入只追加到目标组，跳过重复节点。远程订阅地址应使用订阅分组。
- **订阅分组**填写一个 HTTP 或 HTTPS 地址。第三方订阅可使用自动匹配或自定义 User-Agent。手动刷新成功后更新订阅节点，保留来源中的重复条目。下载或解析失败时保留原有节点。

支持的输入形式和转换入口见[网络与订阅](docs/network-architecture.md)。设置中可切换按节点名或节点入口地址与本地 GeoIP 数据判定节点地区，无法识别的节点进入“未知地区”。

### 选择线路与测速

点地区卡片选择该分组，长按后进入“详情”可管理该地区的节点。详情页点自动选择卡片可恢复自动选择，点节点卡片可固定线路。全球自动选择直接比较筛选后的全部候选节点。未连接时保存选择，连接后可在已加载的节点池内切换。

更改“来源”后，地区列表会立即刷新。运行中的 VPN 若提示配置有变，点“重建连接并应用”才会载入新配置。

在“设置 → 节点测试设置”中分别配置 TCPing、204 链路测试、带宽测速和解锁测试。地区自动选择的测速间隔、延迟容差和空闲超时位于“204 链路测试”。首页解锁测试未选择服务时，先进入“解锁测试”勾选服务。

## 构建准备

1. 在仓库根目录按[第三方源码说明](../third_party/README.md)初始化 sing-box 和 HEV。已切换分支或更新父仓库时，同样检查子模块提交。
2. 准备 JDK 17、Android SDK Platform 37、NDK `28.0.13004108` 和 CMake `3.22.1`。通过 `android/local.properties` 中的 `sdk.dir` 或 `ANDROID_HOME` 指定 SDK。当前 `minSdk` 为 24，`targetSdk` 为 35。
3. 将 Go 放入 `PATH`，工具链版本以 [singbox-runner/go.mod](native/singbox-runner/go.mod) 的 `go` 行为准。首次构建会解析 Go 依赖并通过 CMake 获取固定版本的 Mbed TLS。
4. 打包前准备 `android/keystore.properties`。Debug 和 Release 都引用 `release` 签名配置。使用现有签名文件，配置 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`。`storeFile` 缺省为 `android/release.jks`。签名材料不提交到仓库。

## 常用命令

以下命令在 `android/` 下执行。Linux 和 macOS 将 `.\gradlew.bat` 替换为 `./gradlew`。

```powershell
.\gradlew.bat :app:validateClientVersion :app:validateBranding
.\gradlew.bat :architectureCheck :architectureCheckTest :app:check
.\gradlew.bat :app:assembleDebug
```

| 任务 | 产物或用途 |
| --- | --- |
| `:app:assembleDebug` | `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk` |
| `:app:stageReleaseApk` | 先构建 Release，再复制到 `app/build/outputs/apk/release/`，文件名取 `releaseApkName` |
| `:app:testDebugUnitTest` | 运行单元测试并导出供原生运行器校验的配置 |
| `:app:compileDebugAndroidTestKotlin` | 编译设备测试代码，实际执行另需 Android 设备或模拟器 |

本地构建不会上传 APK。参见[版本管理](../docs/version-management.md)和[R2 同步流程](../apis/Cloudflare%20R2部署/README.md)。

## 开发入口

- [客户端架构](docs/architecture.md)和[模块边界](docs/module-boundaries.md)说明源码归属、状态读取与依赖检查。
- [单内核架构](docs/native-core-design.md)说明两种 VPN 入站、策略组、内核升级及配置启动验证。
- [原生安全检测](docs/native-security.md)和[加密通信](docs/encrypted-transport.md)说明官方源环境检测、构建选项和客户端与后端的请求流程。
- [客户端重构报告](docs/refactor-report.md)与[旧双内核适配记录](docs/subscription-core-config.md)仅用于追溯历史实现。
