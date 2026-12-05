# Android 客户端版本管理

Android 客户端采用三段式数字 SemVer。唯一可信配置位于 [`android/version.properties`](../android/version.properties)，Gradle 从该文件读取并校验 APK 的 `versionName` 与 `versionCode`。运行时展示及发送给后端的客户端版本使用 `BuildConfig.VERSION_NAME`；不要在其他位置另设客户端版本常量。

## 版本格式与自动提升

`VERSION_NAME` 使用 `MAJOR.MINOR.PATCH`，每段为非负十进制整数，不允许前导零、`v` 前缀、预发行后缀或构建元数据。Tag 使用 `vMAJOR.MINOR.PATCH`。

每次完成会改变 Android 客户端产物的开发任务后，AI 根据最终变更自动选择并提升一次版本：

- **MAJOR**：不向下兼容的重大功能、架构或接口变更；递增 MAJOR，并把 MINOR 和 PATCH 归零。
- **MINOR**：新增功能或现有功能的重大增强；递增 MINOR，并把 PATCH 归零。
- **PATCH**：Bug 修复、UI 调整、性能或安全修复、兼容性重构、依赖及随包内核升级。
- 只修改文档、注释、测试、AI 指令或不影响客户端产物的内容，不提升客户端版本；任务取消或撤销时也不提升。

同一任务包含多类变更时只按最高级别提升一次；同一任务的多轮文件修改、测试修复、构建和提交不重复提升。提升前重新读取最新 `version.properties`，避免覆盖并行任务的变更。

每次提升 `VERSION_NAME` 时，`VERSION_CODE` 恰好加 1，且必须高于此前所有正式发布 APK 的 `versionCode`；它永不重置或回退。每次提升都在 [`CHANGELOG.md`](../CHANGELOG.md) 记录该任务确认过的真实客户端变更。

## 从 CalVer 迁移及旧客户端兼容

当前 SemVer 序列从 `1.0.0` 开始。历史配置包括 `1.0.0` / `versionCode=23` 和 CalVer `26.12.0` / `versionCode=24`；本次将 SemVer 基线设为 `1.0.0`，并将代码递增到 `26`。Android 安装使用单调递增的 `versionCode`，允许安装较低 `versionName` 的迁移版本。

新客户端和后端的版本比较会将历史 CalVer `26.12.*` 排在当前 SemVer 之前，并在同一序列内按数字段比较。新客户端检查更新时会向 `/api/app/update` 发送 `clientVersion`，接收后台配置中的真实 SemVer。旧客户端没有该参数，后端会在配置值为 SemVer 时返回兼容别名 `27.0.0`，使仍按数字比较的旧版检查器能够发现 APK 更新；该别名仅用于旧 API 响应，不是 APK `versionName`、Tag 或后台配置值。历史 `1.0.0` 客户端也能通过此别名识别更新。

## 发布与下载同步

版本号自动提升只更新本地配置和变更记录，不自动发布软件。创建 Git Tag、GitHub Release、上传 APK 或修改线上 `latestAppVersion` 都需要用户明确授权。获得发布授权后，核对以下内容一致：

1. `android/version.properties` 中的 `VERSION_NAME`、递增后的 `VERSION_CODE`。
2. Tag `vMAJOR.MINOR.PATCH`、GitHub Release 和 APK 的 `versionName`。
3. 后端管理配置中的 `latestAppVersion`（保存真实 SemVer，不保存旧客户端 API 的兼容别名）。

不得覆盖历史 Tag、Release 附件或版本化下载对象。R2 的版本目录保存各自版本；只有 Tag 与当前 `VERSION_NAME` 完全匹配的 Release 才能更新 `latest/`。历史版本同步只更新该版本目录，不得覆盖 `latest/`。

`latestAppVersion` 是线上管理配置，不由客户端构建或版本提升自动修改。客户端、TypeScript 后端、sing-box、Xray 和 hev-socks5-tunnel 使用各自独立版本，不得互相替代。
