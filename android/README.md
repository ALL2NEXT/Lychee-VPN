# Lychee VPN Android 客户端

本目录是 Lychee VPN 的独立 Gradle 工程。构建前请在仓库根目录执行 `git submodule update --init --recursive`。

应用 ID 和源码命名空间为 `io.github.all2next.vpn`。从旧开发版本切换到 2.0.0 时，请先备份所需的私人源，再在测试设备上初始化应用数据、重新绑定测试账号并导入订阅。

## 应用名称与品牌

`appName` 设置应用显示名 `Lychee VPN`。`brandName` 设置官方后端的 HTTP User-Agent `Lychee`。`releaseApkName` 设置 Release 文件名 `lychee-vpn.apk`。私人源可选择代理客户端 UA 自动匹配或自定义 UA。[branding.properties](branding.properties)

## 客户端版本管理

客户端 `versionName` 与 `versionCode` 统一读取本目录的 `version.properties`，Tag 使用 `vMAJOR.MINOR.PATCH`。每次会改变客户端产物的开发任务完成后，AI 按变更级别自动提升一次版本。[版本管理文档](../docs/version-management.md)

## 安全防护构建配置

`Debug` 构建默认关闭安全检测、截图拦截和代理拦截，风控上报通道保持开启。`Release` 构建默认开启检测、上报及相关防护。检测命中后，后台会将关联账号身份标记为机器人，客户端继续运行。使用 `security.*` Gradle 属性覆盖单项开关。[安全检测文档](docs/native-security.md)

## 测速与订阅导入

自动优选按 TCPing、204 URL、丢包率和带宽测速的顺序执行，关闭的项目会跳过。分组手动测试可单独执行解锁测试。

地区组仅使用本地 `geoip.dat`，域名会先解析为 IP。未命中时节点保留在未知地区。升级至 5.5.0 会清空旧地区字段并重新分类。

首页原始 IP 通过物理网络探测，入口取服务器地址或 DNS 结果，出口通过 VPN 代理探测。原始和出口共用 ipwho.is 和 IPLark 服务开关。首页按开关自动向对应服务查询原始、入口和出口公网地址。IPLark 使用后台 WebView 读取网页，核对 IP 后补充地区、ASN、组织、评分和标签。

添加私人源时，手动输入、剪贴板、二维码和文件共用同一个识别流程：
先递归展开混合文本中的 Base64，再提取配置之外的 HTTP/HTTPS 订阅地址。
每个不同地址分别创建远程私人源；剩余 URI、Clash YAML、sing-box JSON、
Xray JSON 中的代理节点聚合为一个本地私人源。配置字段内的 URL 不作为订阅地址。
远程响应也使用同一个内容转换器。节点统一保存为 URI，只提取连接所需的参数，
丢弃入站、路由、日志和策略组等其他配置；连接或测速时再生成对应内核的配置。
JSON 可使用完整配置、单独的出站对象或对象数组，Xray 同时支持传统列表和简化出站写法。

Kotlin 源码以 `app`、`modules`、`core`、`shared` 组织。公共 HTTP、加密传输和 SOCKS 位于 `core/network`。智能导入集中于 `modules/subscription/importer`，私人源图标位于 `modules/subscription/data/icon`。

代码定位见[客户端架构](docs/architecture.md)、[模块边界](docs/module-boundaries.md)及[网络架构](docs/network-architecture.md)。基线对比和实际验证见[客户端重构报告](docs/refactor-report.md)。

## 常用命令

在本目录执行 Windows 构建任务。

```powershell
.\gradlew.bat :architectureCheck :architectureCheckTest
.\gradlew.bat :app:check
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:stageReleaseApk
```

Linux 或 macOS 使用 Gradle Wrapper。

```bash
./gradlew :architectureCheck :architectureCheckTest
./gradlew :app:check
./gradlew :app:assembleDebug
./gradlew :app:stageReleaseApk
```

应用模块位于 `app/`。通过 `local.properties` 的 `sdk.dir` 或 `ANDROID_HOME` 指定 Android SDK。安装平台 37、NDK `28.0.13004108` 和 CMake `3.22.1`。在本目录下的 `keystore.properties` 配置签名，`storeFile` 默认指向 `release.jks`，可显式指定现有的签名文件。

ARM64 APK 位于 `app/build/outputs/apk/`，Release 文件名为 `lychee-vpn.apk`。[R2 部署说明](../apis/Cloudflare%20R2部署/README.md)

### sing-box 源码构建

Android 构建会自动调用根目录下锁定的 `core/sing-box` 子模块，并将 sing-box CLI 编译为独立的 Android PIE 运行器 `libsingbox.so`。它和 `libxray.so` 一样由 `ProcessBuilder` 启动，不嵌入 Android 应用进程。首次构建需要 Go 1.26、JDK 17、Android SDK 和 NDK 28.0.13004108。

首次获取源码后执行：

```bash
git submodule update --init --recursive
```

以后要添加或修改协议，直接修改根目录 `core/sing-box` 中的 sing-box 源码，然后重新执行 Gradle 构建即可；Android 运行器入口位于 `native/singbox-runner/`。
