# Android 单内核架构

客户端使用 sing-box 处理代理、DNS、策略选择和分流。每个 VPN 会话使用一个 sing-box 进程。“设置 → 核心设置”选择 Android TUN 的接入方式。

| VPN 入站 | 数据路径 |
| --- | --- |
| HEV（默认） | Android TUN → `libhev.so` → 回环 SOCKS5 → `libsingbox.so` |
| sing-tun | Android TUN → `libsingbox.so` 的 TUN 入站 |

[AndroidVpnHost](../app/src/main/java/io/github/all2next/vpn/core/platform/vpn/AndroidVpnHost.kt) 固定配置 IPv4 和 IPv6 地址及默认路由。节点服务器可以是单栈地址。DNS 策略、手机分流与局域网分流分别配置。智能分流使用 SRS 规则集，节点地区识别使用 GeoIP 数据。

## 配置与运行

1. VPN 服务从同一份偏好快照读取入站、路由和策略设置。`RoomConnectionNodeInventory` 提供节点池。
2. `SingBoxOutboundBuilder` 根据节点协议生成出站或端点。`SingBoxConfigGenerator` 组装策略组、DNS、入站和路由。`CoreCompatibility` 做静态检查，`SingBoxBackend` 调用运行器的 `--check` 解析并构建实例。
3. `NativeCoreSession` 和 `SingBoxNativeSession` 经 `ProcessBuilder` 启动 APK 中的独立 PIE 程序，使用私有 Unix 套接字管理会话。`PolicySession` 通过本地 Clash API 切换策略并回读结果。
4. 地区页面展示新筛选结果。已启动的内核仍使用原配置，节点池或自动选择参数变化时需要重建连接。详见[节点分组](../app/src/main/java/io/github/all2next/vpn/modules/node/grouping/README.md)。

## 测试与自动选择

- **自动选择**由运行中的 URLTest 组维护，全球组直接引用筛选后的所有候选节点，地区组只引用本地区节点。
- **手动测试**和运行中的策略选择隔离。TCPing 使用 Socket 连接节点服务器的地址与端口，测量建连耗时。204 链路测试由 `SingBoxUrlTestBatch` 共享无 TUN 的测试进程，通过 `/proxies/{tag}/delay` 发起。带宽和解锁测试使用本地代理进行探测。
- **测试参数**在“设置 → 节点测试设置”维护。204 测试地址、测速间隔、空闲超时和延迟容差会影响运行中的自动选择配置。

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
