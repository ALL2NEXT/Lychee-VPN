# Android 第三方源码

父仓库以 Git 子模块记录构建使用的提交。上游地址见 [.gitmodules](../.gitmodules)，源码、许可证与版权文件保留在相应子模块中。

| 路径 | 用途 | Android 入口 |
| --- | --- | --- |
| `sing-box/` | 代理、DNS、分流、策略组和原生 TUN | [singbox-runner](../android/native/singbox-runner/main.go) → `libsingbox.so` |
| `hev-socks5-tunnel/` | 默认入站的 TUN 到 SOCKS 转换 | [hev-runner](../android/native/hev-runner/) → `libhev.so` |

## 初始化与核对

从仓库根目录执行。sing-box 的上游客户端位于 `clients/`，本项目的 Go 运行器不依赖这些嵌套项目。HEV 构建依赖其嵌套源码。

```sh
git submodule update --init -- third_party/sing-box
git submodule update --init --recursive -- third_party/hev-socks5-tunnel
git submodule status
git submodule status --recursive -- third_party/hev-socks5-tunnel
```

状态行以 `-` 开头表示尚未初始化，`+` 表示当前检出与父仓库记录不一致。切换提交前先核对并保留本地修改。

## 升级依赖

选择明确的上游发布提交，核对 [Gradle 构建参数](../android/app/build.gradle.kts) 中的内核版本和编译选项。升级 sing-box 还要同步运行器的 Go 依赖，检查配置字段和启动行为。HEV 由 Gradle 在构建目录暂存源码并应用计数器补丁，升级时核对补丁仍能匹配。

在父仓库中一并提交子模块指针、必要的适配和版本记录。参见[内核验证](../android/docs/native-core-design.md#升级与验证)和[客户端版本管理](../docs/version-management.md)。
