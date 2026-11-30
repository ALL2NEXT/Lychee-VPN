# lizhi 内核源码

此目录包含 lizhi Android 客户端使用的代理内核子模块。父仓库固定每个内核的版本。

- `sing-box/`：SagerNet sing-box 源码，供 Android 构建使用。
- `xray-core/`：XTLS Xray-core 源码，供原生 Xray 运行器使用。

仓库顶层的 `hev-socks5-tunnel/` 为 Android 提供 TUN 适配。Gradle 会将这三个子模块编译为 APK 内的独立运行器。参见 [Android 构建说明](../android/README.md)。

初始化全部源码：

```bash
git submodule update --init --recursive
```

不要直接从会移动的分支构建。更新内核时先检出并审阅明确的标签或提交，确认后再把对应的 gitlink 记录到父仓库。
