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

## 版本比较

- `/api/app/update` 返回后端配置中的真实 SemVer。客户端更新检查和后端订阅版本范围均按点分隔的数字段比较。
- Android 客户端、TypeScript 后端、sing-box、Xray 和 hev-socks5-tunnel 的版本独立管理，不得相互混用。

## 发布边界

- 自动提升本地客户端版本号不等于发布软件。未经用户明确授权，不得创建、移动或覆盖 Git Tag，不得创建或发布 GitHub Release，不得发布或上传 APK，也不得修改线上后端最新客户端版本配置。
- 获得发布授权后，发布前核对唯一版本配置、递增后的 `VERSION_CODE`、`vMAJOR.MINOR.PATCH` Tag、GitHub Release、APK `versionName` 和后端 `latestAppVersion`。不得覆盖历史 Tag、Release 附件或版本化产物。
- R2 的版本目录保存各自版本；`latest/` 固定下载地址只能由 Tag 与当前 `android/version.properties` 完全对应的 Release 更新。历史版本同步不得覆盖 `latest/`。

继续遵守 `android/AGENTS.md`、`backend/AGENTS.md` 及其他目录范围内的工程约定；本文件定义 Android 客户端的版本和发布规则。

## 产品品牌、技术标识和部署资源

- 产品品牌、技术标识和部署资源标识独立管理。正式产品名称为 Lychee VPN，管理后台显示 Lychee Admin，后端服务名为 `vpn-backend`。Android 应用名、英文品牌变量 `Lychee` 和 APK 名 `lychee-vpn.apk` 统一从 `android/branding.properties` 读取。
- Android 应用自身访问官方后端的 HTTP User-Agent 使用 `brandName` 品牌变量。第三方机场订阅 UA 必须与品牌变量隔离，保留代理客户端匹配列表、优先级、回退、重试与用户自定义 UA。
- 产品更名时，数据库、加密协议、密钥别名、存储键、设备身份、内部接口、`applicationId` 和签名证书保持稳定。协议变更由 Android 和后端同步实现，发布客户端前验证配套后端。
- 开发阶段默认移除废弃开发版本的兼容代码，仅在确有明确需求时保留。继续保留正常的数据库结构迁移、业务并发控制和数据保护。
- 遵循最小必要原则，禁止为简单功能添加多余的抽象、迁移层、回退机制和重复配置。
- 保留真实历史记录中的品牌名称，继续执行上述 SemVer 自动提升规范。
- Cloudflare Worker、D1、KV、R2 和七牛云资源使用各自的部署配置。保留现有部署名称、资源 ID 和绑定关系。不得擅自创建、重命名、迁移或删除线上资源、域名及远端 GitHub 仓库，不得清空线上数据或执行线上部署、发布、上传。
