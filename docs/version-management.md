# 客户端版本管理

Android 客户端采用 CalVer，唯一可信配置位于 [`android/version.properties`](../android/version.properties)，由 Gradle 校验并生成 APK 的 `versionName` 与 `versionCode`。不要在 Gradle、界面或更新请求中另设客户端版本常量；运行时展示和发给后端的版本使用 `BuildConfig.VERSION_NAME`。

## 版本格式

正式版本使用纯数字 `YY.M.PATCH`：

- `YY` 是发布年份后两位。
- `M` 是发布月份 1–12，不补零。
- `PATCH` 是该年月内从 0 开始的正式发布序号。跨月、跨年时归零；同一天允许递增发布多个版本。
- 不使用主版本、次版本、修订版本的语义，也不使用 alpha、beta、rc 等后缀。
- Git Tag 使用 `vYY.M.PATCH`。例如 `26.12.0` 对应 `v26.12.0`。

客户端当前基线从 `versionName=1.0.0`、`versionCode=23` 迁移为 `versionName=26.12.0`、`versionCode=24`。本地 Git 版本配置历史中最高的既有 `versionCode` 是 23；当前 GitHub 仓库 Release 列表为空，因此 24 高于现有已知发布值。应用 ID 与签名配置未更改。

`versionCode` 是 Android 安装与升级使用的独立整数，每次正式发布都必须高于此前所有正式发布值。CalVer 的 PATCH 每月重置，但 `versionCode` 永不重置或回退。

## 发布核对

用户明确授权发布时，按以下顺序核对：

1. 以实际发布日期确定 `YY.M`，并根据该月已有正式发布确定 PATCH；同月递增，跨月从 0 开始。
2. 提升 `VERSION_CODE`，并核实其大于所有已发布 APK 的 `versionCode`。
3. 将 APK、Git Tag 和 GitHub Release 绑定到同一 `YY.M.PATCH`；Tag 为 `vYY.M.PATCH`。不移动或覆盖历史 Tag、Release 附件或版本化下载对象。
4. 后端管理配置中的 `latestAppVersion` 使用相同的 `YY.M.PATCH`，下载地址使用 R2 的固定 `latest/` 地址。线上配置须单独获得发布授权。
5. R2 工作流总是可将 APK 同步到 `<tag>/lizhi.apk`；只有 Tag 与当前 `android/version.properties` 中的 `VERSION_NAME` 完全相同，才可更新 `latest/` 对象。旧 Release 的重同步只补齐自己的版本化对象。

本任务只更新客户端本地版本基线、比较实现、文档和同步保护；没有创建 Git Tag 或 GitHub Release，没有上传 APK，也没有修改线上后端配置。

## 版本比较与兼容性

客户端更新检测和后端订阅版本门槛都按点分数字段逐段比较，而不是按字符串排序。因此 `26.12.10` 大于 `26.12.9`，`27.1.0` 大于 `26.12.99`。后端继续接受旧的数字点分版本；旧客户端 `1.0.0` 会将 `26.12.0` 识别为较新版本。版本比较不接受预发行后缀。

`latestAppVersion` 是后端管理配置，不是客户端构建参数。客户端、后端自身、sing-box、Xray 与 hev-socks5-tunnel 使用各自独立的版本，不得互相替代。

版本变更记录从 [`CHANGELOG.md`](../CHANGELOG.md) 的 `26.12.0` 基线开始；不回填未经核实的历史记录。
