# Android 双核心架构

在「核心设置 → VPN 入站」分别设置 sing-box 和 Xray 的数据路径。连接会读取当前节点所用核心的设置。

```text
HEV（默认）：Android TUN → HEV → 本地 SOCKS5 → sing-box 或 Xray 出站
核心 TUN：Android TUN → sing-box 或 Xray 自带 TUN 入站 → 所选出站
```

## 独立 PIE 子进程

sing-box 和 Xray 都编译为 Android PIE 可执行文件。Android 服务使用私有 Unix 套接字将 TUN 文件描述符传给所选的数据面进程。sing-box 提供 HEV 和 sing-tun 原生入站。Xray 提供 HEV 和自带的 TUN 栈。回环 SOCKS5 供应用内探测使用，局域网 SOCKS5 可独立开启。修改正在运行的核心时会重连 VPN。

所有非 VLESS 协议（包括 VMess 和 Cloudflare WARP MASQUE）默认使用官方 sing-box。VLESS 优先使用 sing-box，仅当传输层、安全层或扩展参数无法被 sing-box 无损支持时（如 XHTTP、mKCP、gRPC authority/multiMode、Reality spiderX、VLESS `encryption`、xrayMux、`verifyPeerCertByName`、ECH 强制查询等）才回退到 Xray。AmneziaWG 参数、非 Cloudflare MASQUE profile，以及当前两个核心均不支持的 TLS 扩展会在连接前被拒绝。

Xray-core `v26.10.10` 支持 Cloudflare WARP MASQUE。应用将 `masque://` URI 转成 Xray outbound 配置，并从 URI 读取密钥、客户端地址、服务器、公钥、SNI 和传输选项。

Xray `v26.3.27` 已移除 `allowInsecure`。带自签名证书的 Hysteria2/HTTPS 节点如需使用 Xray，应由服务端链接提供 `pcs` 或 `pinSHA256`（SHA-256 证书指纹）；否则配置会在启动前被明确拒绝，而不会静默关闭证书校验。

## 构建

Android Gradle 构建为 `arm64-v8a` 生成 `libsingbox.so` 和 `libxray.so`，并随对应 split APK 打包。sing-box、Xray 和 HEV 源码位于根目录 `third_party/`，分别由 Git Submodule 固定版本。

首次拉取仓库后执行：

```bash
git submodule update --init --recursive
```

构建环境需要 JDK 17、Go 1.27+、Android SDK 和项目指定的 NDK。可单独构建 Xray：

```powershell
cd android
.\gradlew.bat :app:buildXrayCore
```

## 运行时保护

Xray 与应用共享 UID。VPN Builder 会将本应用排除在 TUN 捕获范围之外，防止 Xray 的上游连接再次进入 VPN 并形成路由环。
