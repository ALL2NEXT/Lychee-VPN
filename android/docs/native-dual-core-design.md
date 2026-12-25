# Android 多内核中间层

实现日期：2026-09-05 至 2026-09-06；Xray 接入于 2026-10-14。每次 VPN 连接运行一个内核。所有非 VLESS 协议固定使用 sing-box；VLESS 优先使用 sing-box，只有在其传输层、安全层或扩展参数无法被 sing-box 无损支持时（按随包内置的 sing-box v1.15.0-beta.3 实际能力判断，如 XHTTP、mKCP、gRPC authority/multi、Reality spiderX、VLESS encryption、xrayMux、整证书名称校验等），才使用 Xray。两个内核都无法无损支持时连接失败并列出双方原因，不会静默丢弃参数或改用其他内核。

Cloudflare WARP 节点使用 sing-box 的 `masque-client` 端点和 HTTP/2 CONNECT。运行器从节点的 PKCS#8 私钥生成短期客户端证书，并使用服务端公钥的 SHA-256 摘要校验对端。

## 架构与选择理由

采用 Kotlin 控制层、独立原生适配器、当前会话独占 TUN。控制层统一连接配置、平台资源、启动停止、测速和流量接口；网络数据包由选定内核直接处理。

| 部件 | 职责 | 入口 |
| --- | --- | --- |
| Android 服务 | 前台通知、设置、节点选择、流量持久化 | [BoxVpnService](../app/src/main/java/io/github/all2next/vpn/modules/connection/session/BoxVpnService.kt) |
| 会话控制器 | 串行替换、取消请求、回收迟到的启动结果、停止失败时保留所有权 | [CoreSessionController](../app/src/main/java/io/github/all2next/vpn/core/engine/CoreSessionController.kt) |
| 后端契约与注册表 | `prepare/start/CoreSession`、协议与 TUN 能力、已安装后端发现 | [CoreBackend](../app/src/main/java/io/github/all2next/vpn/core/engine/CoreBackend.kt)、[CoreBackends](../app/src/main/java/io/github/all2next/vpn/core/engine/CoreBackends.kt) |
| Android 平台层 | VpnService.Builder、TUN FD、protect、本应用回环排除、物理网络监测 | [AndroidVpnHost](../app/src/main/java/io/github/all2next/vpn/core/platform/vpn/AndroidVpnHost.kt) |
| sing-box 适配器 | SOCKS5 与 TUN 配置、预检、独立子进程生命周期 | [SingBoxBackend](../app/src/main/java/io/github/all2next/vpn/core/engine/singbox/SingBoxBackend.kt)、[运行器](../native/singbox-runner/main.go) |
| Xray 适配器 | SOCKS5 与 TUN 配置、预检、独立子进程生命周期 | [XrayBackend](../app/src/main/java/io/github/all2next/vpn/core/engine/xray/XrayBackend.kt)、[运行器](../native/xray-runner/main.go) |
| 规则缓存 | 管理 sing-box SRS 缓存和 Xray Geo 文件 | [RuleManager](../app/src/main/java/io/github/all2next/vpn/core/engine/assets/RuleManager.kt)、[RoutingAssetsRepository](../app/src/main/java/io/github/all2next/vpn/core/engine/assets/RoutingAssetsRepository.kt) |
| 测速 | 同一后端契约上的无 TUN 会话 | [NodeTestProxyManager](../app/src/main/java/io/github/all2next/vpn/modules/node/testing/common/NodeTestProxyManager.kt)、[UrlTestManager](../app/src/main/java/io/github/all2next/vpn/modules/node/testing/latency/UrlTestManager.kt) |

实际数据路径：

```text
HEV（默认）：Android TUN → HEV tun2socks → 核心 loopback SOCKS5 → 网络
核心 TUN：Android TUN → 当前核心的 TUN 入站 → 网络

控制关系：UI → BoxVpnService → CoreSessionController → 已注册 CoreBackend
平台资源：AndroidVpnHost → 当前会话的 TUN FD / protect / 底层网络
```

旧实现的 `TUN → sing-box → 本地 SOCKS → Xray` 已移除。连接只构建选中节点，不再因候选列表里存在 Xray 节点而启动 Xray。旧的桥接管理器和端口映射已删除。

原生会话仍提供一个回环 SOCKS 入口，供本应用的出口探测、下载测试及其他显式代理请求使用；普通 VPN 流量直接进入 TUN。中间层不传递业务数据包，不在每包路径引入 Kotlin、JNI 或控制 IPC 调用。

相较把所有内核编进一个 Go/AAR，这种方式允许各内核保留独立依赖和升级路径；相较自建 TCP/IP 层，它避免长期维护额外的传输栈和内核内部出站接口。它适合本项目已确认的“每次连接一个内核”要求。未来若要求同一连接同时混用多个内核，需要另行设计数据层。

## 固定版本与双核心原生接入

- sing-box：`360da27441c6ce16619b2aeb743be3e26b521e55`，`v1.15.0-beta.3`。
- Xray：`676eaf66f8f05d4d558ee7a74b4736623d3feeb9`，官方发布 `v26.11.9`。
- sing-box runner 依赖 `github.com/sagernet/sing` `v0.9.7-0.20261219001901-c2d2d0790875` 与 `github.com/sagernet/sing-tun` `v0.9.7-0.20261217104837-1f4fbb5fdec8`；Xray runner 继续依赖 `github.com/sagernet/sing` `v0.5.1`，使用 Go 1.27.3 工具链，维持独立 Go 构建。

`libsingbox.so` 和 `libxray.so` 都是打包到 `nativeLibraryDir` 的 Android PIE 可执行文件，通过
`ProcessBuilder` 在独立进程中运行。回环 SOCKS5 入口供应用内探测使用，也承接 HEV 模式的流量。

公共进程生命周期位于 [NativeCoreSession](../app/src/main/java/io/github/all2next/vpn/core/engine/NativeCoreSession.kt)，
官方 sing-box 和 Xray 分别由 [SingBoxNativeSession](../app/src/main/java/io/github/all2next/vpn/core/engine/singbox/SingBoxNativeSession.kt)
与 [XrayNativeSession](../app/src/main/java/io/github/all2next/vpn/core/engine/xray/XrayNativeSession.kt) 接入。

控制协议由两个运行器各自实现，当前统一使用 `WATCH` 存活通道：

1. 为会话创建随机抽象 Unix socket 和 token，检查连接方 UID 与 token。
2. HEV 或当前核心用带 token 的 `TUN` 请求接收 Android TUN FD。业务数据直接通过文件描述符传输。
3. `WATCH` 持有父进程存活通道；父进程退出或关闭通道后，运行器退出。
4. stdout 返回就绪和通用错误事件；配置文件保存在私有缓存目录，就绪或失败后删除，不向 UI 转发原始配置及敏感错误。

配置预检使用各核心的 `--check`，只进行 JSON/配置构建，不启动代理服务。

## DNS、IPv6、规则与统计

[XrayVpnConfig](../app/src/main/java/io/github/all2next/vpn/core/engine/xray/XrayVpnConfig.kt) 将 VPN 入站加入 DNS 和分流规则。DNS 53 端口拦截排在私网直连前。节点域名使用独立直连 DNS bootstrap，远程 DoH 经代理出站。两种入站模式共用 Android VpnService 的地址、路由和分应用设置。

智能分流使用当前下载的 `geoip-cn.srs` 和 `geosite-cn.srs`，与 sing-box 共用数据源。规则转换仅在源内容 SHA-256 改变时运行，快照写入应用私有目录。下载替换使用同目录原子 rename，避免旧文件删除与新文件落地之间的空窗。

转换器接受 SRS 1–4 中的正向平面域名/IP 集合，拒绝逻辑、反选及其他不能无损转换的条件。快照 schema 1 的 `domains` 使用 `full:`、`domain:`、`keyword:`、`regexp:` 表达匹配类型，`ips` 使用 CIDR。以点开头的后缀保留“只匹配子域名”语义，不扩大到根域名。当前内置资源包含 8,528 条域名匹配、7,638 个 IP 前缀。

HEV 不提供 ICMP 转发，不能用 ping 成败代替 TCP/UDP 连通判定。Xray DNS 的 A/AAAA 使用内置解析器；SRV/TXT/HTTPS 等其他类型通过所选代理转发到远端 TCP DNS，避免把非地址查询发回虚拟 TUN DNS 地址。

HEV 模式合计 HEV 计数器与核心的局域网入站计数。核心 TUN 模式合计核心的 TUN 和局域网入站计数。核心计数基于入站有效载荷，停止时读取最终计数。

## 生命周期与测速

新请求立即使旧请求过期。原生启动返回后，即使协程已取消，也必须接管并关闭其结果；停止旧会话后才允许新会话读取 TUN。Android 服务销毁后的异步清理与新服务实例启动共用锁及所有者检查，避免旧清理关闭新连接。

VPN 默认接管设备上的应用流量，并将客户端自身排除在 TUN 外，避免核心上游流量回环。Android 通过系统 sticky/always-on 入口重新创建 VPN 时，会同步实际节点，并沿用同一控制层执行连接和通知操作。

URL 测速不再依赖正在运行的 VPN 或 Clash API，每个节点通过内核选择器选定的后端建立临时无 TUN 会话。计时从 HTTP 请求开始，不把运行器启动耗时算入节点延迟。原生 URL 探测同时最多运行 4 个会话，避免较高的网络探测并发设置同时创建大量 Go 运行器；用户设置低于 4 时仍按用户设置执行。

核心输出管道关闭、读取失败或事件解析异常会转换为会话失败，避免从 `SupervisorJob` 下的独立 `launch` 传播到 Android 未捕获异常处理器。读取线程不等待子进程退出，以便失败回调及时停止运行器。单节点启动及清理失败由测速层隔离；整批异常在界面层显示错误，协程取消仍正常向上传播。

## VPN 入站

- **HEV（TUN2SOCKS）** 通过回环 SOCKS5 连接核心。会话先停止 HEV，再停止核心。
- **核心 TUN** 将 TUN FD 交给当前核心。sing-box 省略已弃用的 `stack` 字段，使用 sing-tun 原生协议栈，Xray 使用自带的协议栈。会话停止核心后关闭 Android TUN。
- 「核心设置 → VPN 入站」按核心保存选项。修改正在运行的核心时重连。旧的 sing-box 协议栈选项统一按 sing-tun 读取。节点测速使用回环 SOCKS5。

## 验证与构建

Android 构建需要 JDK 17、Go（允许按各运行器的 go.mod 自动选择工具链，sing-box 至少需要 1.26.11）、Android SDK 35 和 NDK `28.0.13004108`。sing-box 官方构建器检查 JDK 主版本，JDK 21 不能代替此处的 JDK 17。构建前初始化固定子模块。

进程管理经 [NativeProcess](../app/src/main/java/io/github/all2next/vpn/core/platform/process/NativeProcess.kt) 兼容 Android 7；`Process.isAlive`、超时 `waitFor` 和 `destroyForcibly` 从 API 26 才提供，不能无条件调用。参见 [Android Process API](https://developer.android.com/reference/java/lang/Process)。

```powershell
# 在 android/ 下，JAVA_HOME 指向 JDK 17
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug

# 在 android/native/xray-runner/ 下
go test ./...

# 在 android/native/singbox-runner/ 下
go test ./...
```

既有 JVM 测试覆盖双核心注册、会话取消/替换/停止失败、DNS 顺序及 HEV 配置；Go 测试验证 Xray runner 不提前启动、统计缓冲所有权、socket protect 和规则内容。规则测试的 JSON 基准由 sing-box CLI decompile 生成，仅存在于测试资源，不随 APK 打包。

此前的本机验证包括 Android JVM 测试、sing-box/Xray 两个 Go 运行器测试和双 ABI 原生构建。另用真实 Xray Router 验证了“域名未命中 geosite、解析结果命中国内 IP”仍选择直连；配置依靠首个代理出站兜底，避免显式全匹配规则阻断 `IPIfNonMatch` 的二次匹配。

此前的 APK 输出为 `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`，包含官方 sing-box、Xray 和 HEV。TUN FD、UDP/QUIC 连通、IPv6、网络切换、always-on 恢复及吞吐/功耗仍需在 Android 设备上验证。

测速异常修复曾通过 `:app:testDebugUnitTest :app:assembleDebug` 验证。历史 APK 包含 `arm64-v8a` 下的 `libsingbox.so`、`libxray.so` 和 `libhev.so`。

消除串联转发和无用内核实例是可由代码确认的结构改善，不能据此宣称实测“性能最强”。性能比较应固定节点、服务器与网络，分别记录两个核心的连接耗时、TCP/UDP 吞吐、P95 延迟、CPU/RSS 及耗电，并与旧版本对照。

## HEV tun2socks compatibility adapter

HEV is suitable as a compatibility data plane when a core exposes a local SOCKS5 inbound but does not provide a reliable Android TUN integration. The implemented path is:

```text
AndroidVpnHost TUN -> hev-runner (HEV 2.16.0) -> core loopback SOCKS5 -> selected core outbound
```

`TunAdapter` and `TunAdapterSession` keep this path independent from the core control contract. `CombinedCoreSession` owns both objects, reports the HEV TUN counters once, and closes HEV before the proxy core. Both sing-box and Xray provide a local SOCKS5 inbound and use the same HEV data plane.

The HEV runner is a standalone Android PIE executable. It exchanges the TUN descriptor, liveness, and statistics through a private abstract Unix socket; packet data does not cross Kotlin or JNI. The build pins HEV 2.16.0, stages the source to resolve Git symlink headers on Windows, and currently packages `libhev.so` for `arm64-v8a` only. URL Test never starts HEV.

HEV is the default VPN inbound mode. Selecting Core TUN hands the Android TUN descriptor to the active core. Both modes keep node probes on loopback SOCKS5.
