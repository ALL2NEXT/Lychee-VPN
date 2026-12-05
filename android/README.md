# Lychee VPN Android 客户端

本目录是 Lychee VPN 的独立 Gradle 工程。构建前请在仓库根目录执行 `git submodule update --init --recursive`。

应用 ID 和源码命名空间为 `io.github.all2next.vpn`。同应用 ID 和签名的 APK 可覆盖安装并继续使用原有应用数据。

## 应用名称与品牌

[branding.properties](branding.properties) 是 Android 品牌配置的唯一来源：`appName` 为 `Lychee VPN`，`brandName` 为 `Lychee`，同时作为项目自身请求的 HTTP User-Agent；`releaseApkName` 为 `lychee-vpn.apk`。私人源独立使用常见代理客户端 UA 自动匹配，也可以保留用户自定义 UA。

也可以在一条构建命令中临时覆盖显示名和品牌变量。

```powershell
.\gradlew.bat :app:assembleDebug '-Pbranding.appName=示例应用' '-Pbranding.brandName=example'
```

## 客户端版本管理

客户端 `versionName` 与 `versionCode` 统一读取本目录的 [`version.properties`](version.properties)。当前 SemVer 序列从 `1.0.0` 开始，Tag 使用 `vMAJOR.MINOR.PATCH`。每次会改变客户端产物的开发任务完成后，AI 按变更级别自动提升一次版本；只改文档、注释、测试或 AI 指令时不提升。格式、递增规则、旧版本兼容及发布边界见[版本管理文档](../docs/version-management.md)。

## 安全防护构建配置

`Debug` 构建默认关闭安全检测、截图拦截和代理拦截，风控上报通道保持开启。`Release` 构建默认开启检测、上报及相关防护。检测命中后，后台会将关联账号身份标记为机器人，客户端继续运行。使用 `lychee.security.*` Gradle 属性覆盖单项开关；既有 `security.*` 和 `chimera.security.*` 属性仅作为迁移回退读取。详见[安全检测文档](docs/native-security.md)。

## 测速与订阅导入

测速方案编辑页按执行顺序直接展示五个测试项目，每项的开关和参数都在各自项目卡片中。前三项为连接前测试：
第一项使用主页当前选中的节点组作为候选节点，每项测试完成后按质量保留前 X 个或百分比作为下一项的输入；关闭阶段时跳过该项并承接最近的可用结果。
后两项为连接后测试，检测当前 VPN 会话对应的节点。编辑页只配置测试开关、结果保留方式和测试参数，旧方案仍可读取。
分组内手动单项测试会测试当前分组全部节点。
批量测试仅为正在执行的节点显示“测试中”，排队节点保留已有结果；各节点完成后立即保存并展示结果。
URL Test 的首轮和优胜节点复测均按节点实时更新，取消测试后清除正在执行的状态。
完整顺序为 TCPing、204 URL、带宽测速、链路类型检测、流媒体与 AI 解锁检测。
第四项只有开关，连接后通过当前 VPN 会话获取落地点 IP，与节点服务器地址解析出的 IPv4/IPv6
比较：匹配任一地址显示直连，否则显示中转点和落地点，并查询中转 IP 所属的已知 CDN 地址段。
只开启第四、第五项时复用当前连接；尚未连接时连接已选节点或当前组第一个节点。

CDN 地址库打包在 `app/src/main/resources/cdn-ip-ranges.json`，包括 Cloudflare、CloudFront、
Fastly、Gcore、百度云加速等。数据来自 [cdncheck](https://github.com/projectdiscovery/cdncheck)
与 [Cloudflare 官方 IP API](https://developers.cloudflare.com/api/resources/ips/methods/list/)，
排除普通云主机地址段与 Google 通用地址段。未命中时显示“普通中转 / 未命中已知 CDN 地址段”；
这不保证该中转点未使用尚未收录的 CDN。执行 `python scripts/refresh-cdn-ranges.py` 可刷新地址库。
域名有多个地址时展示所有候选中转 IP；本检测按入口与出口 IP 比较，不测量实际跳数。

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

应用模块位于 `app/`。通过 `local.properties` 的 `sdk.dir` 或 `ANDROID_HOME` 指定 Android SDK。安装平台 37、NDK `28.0.13004108` 和 CMake `3.22.1`。在本目录下的 `keystore.properties` 配置 APK 签名。

ARM64 APK 位于 `app/build/outputs/apk/`，Release 文件名为 `lychee-vpn.apk`。同步与旧下载地址兼容说明见 [R2 部署文档](../apis/Cloudflare%20R2部署/README.md)。

### sing-box 源码构建

Android 构建会自动调用根目录下锁定的 `core/sing-box` 子模块，并将 sing-box CLI 编译为独立的 Android PIE 运行器 `libsingbox.so`。它和 `libxray.so` 一样由 `ProcessBuilder` 启动，不嵌入 Android 应用进程。首次构建需要 Go 1.26、JDK 17、Android SDK 和 NDK 28.0.13004108。

首次获取源码后执行：

```bash
git submodule update --init --recursive
```

以后要添加或修改协议，直接修改根目录 `core/sing-box` 中的 sing-box 源码，然后重新执行 Gradle 构建即可；Android 运行器入口位于 `native/singbox-runner/`。
