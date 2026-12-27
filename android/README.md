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

自动优选根据 204 延迟和下载带宽选择线路。分组手动测试可单独执行解锁测试。

地区组仅使用本地 `geoip.dat`，域名会先解析为 IP。未命中时节点保留在未知地区。升级至 5.5.0 会清空旧地区字段并重新分类。

首页状态卡片只展示当前实际公网 IP：未连接时通过物理网络探测，连接后通过 VPN 代理探测。ipwho.is 提供国家或地区、ASN 和组织；IP 类型与质量参考 FlClash 的多源合并与评分规则，通过 HTTPS 接口实时检测。原始 IP 与入口 IP 不再在首页展示。

在“仓库”页面点击加号，选择普通分组或订阅分组并填写名称。普通分组可以为空。
长按普通分组选择“导入节点”，或在分组详情中打开导入窗口。手动输入、剪贴板、二维码和文件
都只向目标分组追加节点，跳过重复节点和远程订阅链接。支持 URI、Base64、GZIP、Clash YAML 和 JSON 配置。
订阅分组填写单个 HTTP/HTTPS 地址，可设置 UA。下载保留重复节点，重启应用不会自动刷新私人订阅。手动刷新只更新该分组，
下载或解析失败时保留原节点。长按分组可编辑、上移、下移或删除。
远程响应也使用同一个内容转换器。节点统一保存为 URI，只提取连接所需的参数，
丢弃入站、路由、日志和策略组等其他配置；连接或测速时再生成对应内核的配置。
JSON 可使用完整配置、单独的出站对象或对象数组，Xray 同时支持传统列表和简化出站写法。

Kotlin 源码以 `app`、`modules`、`core`、`shared` 组织。公共 HTTP、加密传输和 SOCKS 位于 `core/network`。节点解析集中于 `modules/subscription/importer`，私人源图标位于 `modules/subscription/data/icon`。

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

Android 构建会自动调用根目录 `third_party/sing-box` 中锁定的子模块，并将 sing-box CLI 编译为独立的 Android PIE 运行器 `libsingbox.so`。它由 `ProcessBuilder` 启动，不嵌入 Android 应用进程。首次构建需要 Go 1.26、JDK 17、Android SDK 和 NDK 28.0.13004108。

首次获取源码后执行：

```bash
git submodule update --init --recursive
```

以后要添加或修改协议，直接修改根目录 `third_party/sing-box` 中的 sing-box 源码，然后重新执行 Gradle 构建即可；Android 运行器入口位于 `native/singbox-runner/`。
