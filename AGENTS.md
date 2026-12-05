# AI 开发版本规范

本仓库 Android 客户端采用三段式数字 SemVer。所有参与项目的 AI Agent 都必须遵守本文件。

## 客户端版本与自动提升

- Android 客户端版本的唯一配置来源是 `android/version.properties`。`VERSION_NAME` 必须是无前缀、无后缀且不含前导零的 `MAJOR.MINOR.PATCH` 数字格式；各段为非负整数。禁止 alpha、beta、rc 等预发行后缀和构建元数据。
- 每次完成会改变 Android 客户端产物的实际开发任务后，AI 必须按任务最终代码变更判断一次提升级别并自动更新版本，无需用户手动指定或授权：不向下兼容的重大功能、架构或接口变更提升 MAJOR；新增功能或重大增强提升 MINOR 并将 PATCH 归零；Bug 修复、UI 调整、性能或安全修复、兼容性重构、依赖及随包内核升级提升 PATCH。
- 只修改文档、注释、测试、AI 指令，或只影响后端且不改变客户端产物的任务，不提升客户端版本。任务取消或修改撤销时不提升。
- 一个任务包含多种变更时，只按最高级别提升一次。同一任务中的多轮编辑、修复、构建和提交均不得重复提升。
- 提升前必须重新读取 `android/version.properties` 的最新值；不得用过时值覆盖其他任务的版本更新。每次提升 `VERSION_NAME` 时，`VERSION_CODE` 必须恰好加 1，并且始终大于任何已正式发布 APK 的 `versionCode`。不得重置或回退。
- 每次版本提升都必须在 `CHANGELOG.md` 记录该任务中真实且影响客户端的变更；不得虚构或回填未经核实的历史记录。
- 客户端版本只采用三段式数字 SemVer。正式发布时，Git Tag 使用 `vMAJOR.MINOR.PATCH`，并与 Release、APK 和后端 `latestAppVersion` 保持一致。

## 历史版本兼容

- 当前 SemVer 序列从 `1.0.0` 开始，`VERSION_CODE` 在历史版本基础上持续递增，不得重置。
- 新客户端和后端必须将历史 CalVer `26.12.*` 识别为早于当前 SemVer。旧客户端不认识跨格式比较，因此后端 `/api/app/update` 对未携带 `clientVersion` 的旧请求返回兼容别名 `27.0.0`；携带该参数的新客户端收到配置中的真实 SemVer。此别名不是客户端版本配置、Tag 或 Release 版本。
- 继续按数字点分段比较同一版本序列中的版本；不得把版本比较改成字符串排序。保留历史版本的读取兼容性。
- Android 客户端、TypeScript 后端、sing-box、Xray 和 hev-socks5-tunnel 的版本独立管理，不得相互混用。

## 发布边界

- 自动提升本地客户端版本号不等于发布软件。未经用户明确授权，不得创建、移动或覆盖 Git Tag，不得创建或发布 GitHub Release，不得发布或上传 APK，也不得修改线上后端最新客户端版本配置。
- 获得发布授权后，发布前核对唯一版本配置、递增后的 `VERSION_CODE`、`vMAJOR.MINOR.PATCH` Tag、GitHub Release、APK `versionName` 和后端 `latestAppVersion`。不得覆盖历史 Tag、Release 附件或版本化产物。
- R2 的版本目录保存各自版本；`latest/` 固定下载地址只能由 Tag 与当前 `android/version.properties` 完全对应的 Release 更新。历史版本同步不得覆盖 `latest/`。

继续遵守 `android/AGENTS.md`、`backend/AGENTS.md` 及其他目录范围内的工程约定；本文件定义 Android 客户端的版本和发布规则。

## 品牌与兼容迁移

- 正式品牌为 Lychee VPN，核心英文品牌变量为 Lychee，Android 应用名为 Lychee VPN，管理后台为 Lychee Admin，后端服务目标名为 `lychee-server`，APK 名为 `lychee-vpn.apk`。Android 品牌配置唯一来源是 `android/branding.properties`。
- Android 应用自身访问官方后端的 HTTP User-Agent 使用 `brandName` 品牌变量。第三方机场订阅 UA 必须与品牌变量隔离，保留代理客户端匹配列表、优先级、回退、重试与用户自定义 UA。
- 品牌迁移不得改变 `applicationId`、签名证书、账户设备身份、节点/订阅/账户数据或加密强度。数据库、Keystore、SharedPreferences、浏览器存储、KV 和订阅正文键须安全、幂等迁移；失败时保留原始数据并允许重试。
- 新加密协议由客户端和后端协同升级；后端需按请求协议兼容旧客户端并返回匹配协议。新客户端发布前必须先部署并验证兼容后端。
- 仅在兼容迁移代码、兼容测试、历史记录和仍绑定线上资源的配置中保留旧品牌标识；不得为搜索零命中破坏数据或协议兼容。
- 不得自动重命名远端 GitHub 仓库、域名或线上 Cloudflare/R2/七牛云资源，不得创建替代生产资源或执行线上部署、发布、上传。
