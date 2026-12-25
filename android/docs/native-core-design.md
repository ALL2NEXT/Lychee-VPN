# Android 单内核架构

Android 客户端只使用官方 sing-box 作为代理内核。每次 VPN 连接运行一个 sing-box 原生进程，数据路径为：

```text
HEV（默认）：Android TUN -> HEV tun2socks -> 核心回环 SOCKS5 -> sing-box -> 网络
核心 TUN：Android TUN -> sing-box sing-tun 入站 -> 网络
```

- **协议与配置**：`SingBoxOutboundBuilder` 负责节点协议出站，`SingBoxConfigGenerator` 组合 DNS、分流、TUN/HEV 入站与局域网入站。`CoreCompatibility` 仅按随包 sing-box 的能力做静态拒绝，运行前仍由 `libsingbox.so --check` 校验。
- **原生运行**：`libsingbox.so` 是打包在 `nativeLibraryDir` 的 Android PIE 可执行文件，由 `NativeCoreSession` / `SingBoxNativeSession` 通过私有 Unix 套接字、token 和 `ProcessBuilder` 管理生命周期。`SingBoxBackend` 负责准备、校验与启动。
- **VPN 入站**：核心设置中仅保留 HEV（TUN2SOCKS）与 sing-tun（核心 TUN）两种模式；修改正在运行的核心入站会触发重连。
- **节点测速**：204 测速批次中的节点共享一个无 TUN 的 sing-box 进程，应用通过内核 Clash API 的 `/proxies/{tag}/delay` 发起单次延迟测试。TCPing、带宽测试和 IP/解锁检测继续复用本地 SOCKS 入口。
- **资源**：智能分流使用随包和可更新的 sing-box SRS 规则集；GeoIP 数据文件仅用于节点归属国家识别。
