# AI 开发版本规范

本仓库的 Android 客户端正式采用 CalVer。所有后续参与项目的 AI Agent 都必须遵守本文件；不得自行更改版本命名规范。

- 客户端版本的唯一配置来源是 `android/version.properties`。`VERSION_NAME` 必须是纯数字 `YY.M.PATCH`：年份为两位数，月份为不补零的 1–12，PATCH 是当月从 0 起递增的整数；跨月或跨年时 PATCH 重置为 0，同一天可发布多个递增版本。禁止 alpha、beta、rc 等后缀。
- `VERSION_CODE` 独立于 `VERSION_NAME` 管理。每个正式 Android 发布都必须在所有此前发布值之上递增，不得重置或回退。
- 只有用户明确要求发布新版本或提升版本号时，才可修改 `android/version.properties`。功能开发、Bug 修复、重构、UI 调整、内核升级、普通 Git Commit 均不得自动改版本；用户未明确要求时必须原样保留现有版本配置。
- 未经用户明确授权，不得创建、移动或覆盖 Git Tag，不得创建或发布 GitHub Release，不得发布或上传 APK，也不得修改线上后端的最新客户端版本配置。
- 获得发布授权后，按实际发布日期和当月已有正式版本确定 `VERSION_NAME`，递增 `VERSION_CODE`，并确保 `vYY.M.PATCH` Git Tag、GitHub Release、APK `versionName` 与后端 `latestAppVersion` 一致。不得覆盖历史版本标签或历史产物。
- R2 版本目录保存各自版本；`latest/` 固定下载地址只能由 tag 与当前 `android/version.properties` 完全对应的 Release 更新。历史版本同步不得覆盖 `latest/`。
- 客户端、TypeScript 后端、sing-box、Xray、hev-socks5-tunnel 的版本独立管理，不得相互混用。版本比较按点分数字段逐段比较，并保留旧客户端版本的兼容性。
- `CHANGELOG.md` 从 CalVer 基线开始维护；不得虚构或回填未经核实的历史发布记录。

继续遵守 `android/AGENTS.md`、`backend/AGENTS.md` 及其他目录范围内的工程约定；本文件只补充版本与发布规则。
