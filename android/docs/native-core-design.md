# Android 单内核架构

客户端使用 sing-box 处理代理、DNS、分组连接和分流。每个 VPN 会话使用一个 sing-box 进程。“设置 → 核心设置”选择 Android TUN 的接入方式。

| VPN 入站 | 数据路径 |
| --- | --- |
| HEV（默认） | Android TUN → `libhev.so` → 回环 SOCKS5 → `libsingbox.so` |
| sing-tun | Android TUN → `libsingbox.so` 的 TUN 入站 |

[AndroidVpnHost](../app/src/main/java/io/github/all2next/vpn/core/platform/vpn/AndroidVpnHost.kt) 固定配置 IPv4 和 IPv6 地址及默认路由。节点服务器可以是单栈地址。本机与局域网共用 DNS 和规则，分别选择直连、规则或全局模式。应用分流仅决定进入 Android VPN 的应用。规则模式使用 SRS 规则集，节点地区可按节点名或入口地址与本地 GeoIP 数据识别。

## 运行时切换

- sing-box 只有一个实例级 Clash Mode。未启用 LAN 或两个入口同模式时使用 Direct、Rule、Global。启用 LAN 且模式不同时使用“本机-LAN”组合名，例如 Direct-Global。路由和 DNS 的原生逻辑规则同时匹配模式与入站。
- 会话按顺序处理首页和通知请求。读取当前组合，仅更改目标入口，PATCH 后回读确认。模式由 DataStore 持久化，运行器保留内核规则集缓存，防止缓存的模式覆盖启动快照。
- 切换后新建连接使用新模式，已有 TCP 和 UDP 会话保留原出口。无节点启动直连时，未加载代理的入口拒绝代理流量，新增节点后需应用连接分组变更。
- 原全局规则可在路由规则菜单复制备份，再按需导入。原有应用范围取交集，空白名单需要重新选择应用。每种 DNS 出口使用一个地址，旧列表继续使用首个地址。


## 配置与运行

1. VPN 服务从同一份偏好快照读取入站、路由和分组连接设置。`RoomConnectionNodeInventory` 只解析当前连接分组中可用且兼容的节点。
2. `SingBoxOutboundBuilder` 根据节点协议为每个实际节点生成一个出站，再生成直接引用这些节点的 `auto` URLTest 出站和统一 `proxy` Selector 出站。`SingBoxConfigGenerator` 组装 DNS、入站和路由。`CoreCompatibility` 做静态检查，`SingBoxBackend` 调用运行器的 `--check` 解析并构建实例。
3. `NativeCoreSession` 和 `SingBoxNativeSession` 经 `ProcessBuilder` 启动 APK 中的独立 PIE 程序，使用私有 Unix 套接字管理会话。`RuntimeSession` 通过本地 Clash API 修改 `proxy` 并同时回读实际选择和 `auto` 当前出口，供 URLTest 虚拟卡片展示真实自动节点与延迟。
4. 同一分组内切换节点或 URLTest 不重启内核。跨分组或当前分组候选集合变化时，`BoxVpnService` 先校验替换配置，再替换 sing-box 进程并复用现有 TUN。详见[节点分组](../app/src/main/java/io/github/all2next/vpn/modules/node/grouping/README.md)。
5. `proxy` Selector 固定启用 `interrupt_exist_connections`：手动切换目标会中断仍绑定旧节点的外部连接，使后续流量立即使用新节点，但不会关闭 VPN 隧道或重启 sing-box。

## 测试与自动选择

- **自动选择**是当前连接分组的 URLTest 模式。内置 `auto` 出站直接引用该组所有候选节点，全球和地区分组各自使用同一套连接机制。
- **手动测试**和运行中的策略选择隔离。TCPing 使用 Socket 连接节点服务器的地址与端口，测量建连耗时。204 链路测试由 `SingBoxUrlTestBatch` 共享无 TUN 的测试进程，通过 `/proxies/{tag}/delay` 发起。带宽和解锁测试使用本地代理进行探测。
- **测试参数**在“设置 → 节点测试设置”维护。204 测试地址、测速间隔、空闲超时和延迟容差变化后，当前连接分组标记为待应用并重新加载内核配置。

## 升级与验证

父仓库的 [sing-box 子模块](../../third_party/README.md) 锁定源码。[Gradle](../app/build.gradle.kts) 的 `singBoxCoreVersion` 同时传给 Go 链接器和 Android `BuildConfig`。`singBoxBuildTags` 决定编译功能。运行器通过 [go.mod](../native/singbox-runner/go.mod) 的本地 `replace` 使用该源码。

升级时先核对源码提交、版本字符串与标签，检查新版本的配置字段和 Go 接口。依赖变化时在 `android/native/singbox-runner/` 执行 `go mod tidy` 并审阅 `go.mod` 和 `go.sum`。例如 WARP 使用 `disable_capsule_context_id=true`，单对端 WireGuard 默认交由内核选择双栈路由，订阅显式指定的 `allowed_ips` 仍需保留。

从 `android/` 开始执行下列 PowerShell 命令。使用干净的构建目录，先导出当前客户端配置，再运行 Go 测试。已有目录中的旧 JSON 也会被运行器读取。

```powershell
.\gradlew.bat --no-build-cache :app:testDebugUnitTest
Push-Location native/singbox-runner
go mod verify
go test -count=1 '-tags=with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api,with_conntrack' '-ldflags=-checklinkname=0' .
Pop-Location
.\gradlew.bat :app:assembleDebug
```

[Android CI](../../.github/workflows/android.yml) 在 Linux 上检查导出文件并运行宿主测试。[运行器测试](../native/singbox-runner/generated_config_test.go) 对协议样本启动和关闭实例，对 TUN、远程规则和入站组合执行构建校验。宿主测试跳过 Android 专用 Naive 样本。验证打包版本还需检查 ARM64 APK 中的 `lib/arm64-v8a/libsingbox.so`，在目标设备运行配置检查。配置校验不会建立 VPN。实际隧道、网络切换和流量统计需在设备上另行验证。
