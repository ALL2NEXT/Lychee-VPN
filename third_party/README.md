# 第三方源码

此目录仅保存 Android 客户端使用的外部源码。父仓库通过 Git Submodule 固定每个项目的提交；源码、许可证和上游版权文件均保留在各自项目中。

- `sing-box/`：SagerNet sing-box，供 Android 原生运行器构建使用。
- `xray-core/`：XTLS Xray-core，供 Android 原生运行器构建使用。
- `hev-socks5-tunnel/`：Android TUN 适配及其上游依赖。

在仓库根目录初始化源码：

```bash
git submodule update --init --recursive
```

不要直接从会移动的分支构建。更新依赖时先检出并审阅明确的标签或提交，再更新父仓库中的 gitlink。
