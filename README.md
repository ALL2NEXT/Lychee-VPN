# Lychee VPN

Lychee VPN 包含 Android 客户端、`vpn-backend` TypeScript 后端和随服务部署的 Lychee Admin 管理后台。Android 品牌配置见 [branding.properties](android/branding.properties)。

| 目录 | 内容 |
| --- | --- |
| [android/](android/README.md) | Android Gradle 工程、Kotlin 客户端、JNI 和内核运行器 |
| [backend/](backend/README.md) | Cloudflare Workers 与 Linux 后端、管理后台、SQL 迁移和部署配置 |
| [apis/](apis/README.md) | APK 发布及订阅文件的对象存储部署 |
| [third_party/](third_party/README.md) | Android 构建使用的 sing-box、Xray 和 HEV 外部源码 |

开发入口、模块职责、源码路径和构建命令见[工程架构](docs/architecture.md)。历史重构和验证记录见[客户端重构报告](android/docs/refactor-report.md)和[工程重构报告](docs/refactor-report.md)。GitHub Release 与 Cloudflare R2 使用 `lychee-vpn.apk`。[R2 部署说明](apis/Cloudflare%20R2部署/README.md)

从旧开发版本切换到 2.0.0 时，使用独立的测试数据重新初始化 Android 和后端。Android 重新登录或绑定测试设备，再导入所需的私人源。后端从现有部署升级时，按[存储迁移手册](backend/docs/storage.md)保留应用设置、订阅和历史日志。[Android 构建说明](android/README.md) · [后端开发说明](backend/README.md)

Android 客户端的 SemVer 自动提升、迁移兼容和发布规则见[版本管理文档](docs/version-management.md)；当前版本为 `5.14.1`，版本记录见[CHANGELOG.md](CHANGELOG.md)。
