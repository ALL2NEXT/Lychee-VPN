# Lychee VPN

Lychee VPN 包含 Android 客户端、`lychee-server` TypeScript 后端和随服务部署的 `Lychee Admin` 管理后台。Android 显示名与英文品牌从 [branding.properties](android/branding.properties) 读取。

| 目录 | 内容 |
| --- | --- |
| [android/](android/README.md) | Android Gradle 工程、Kotlin 客户端、JNI 和内核运行器 |
| [backend/](backend/README.md) | Cloudflare Workers 与 Linux 后端、管理后台、SQL 迁移和部署配置 |
| [apis/](apis/README.md) | APK 发布及订阅文件的对象存储部署 |
| [core/](core/README.md)、`hev-socks5-tunnel/` | Android 构建使用的内核和 TUN 子模块 |

开发入口、模块职责、源码路径和构建命令见[工程架构](docs/architecture.md)。Android 的模块边界、迁移清单和验证结果见[客户端重构报告](android/docs/refactor-report.md)。前次全仓重构见[工程重构报告](docs/refactor-report.md)。GitHub Release 与 Cloudflare R2 使用 `lychee-vpn.apk`，旧下载文件名保持兼容，流程见 [R2 部署说明](apis/Cloudflare%20R2部署/README.md)。品牌迁移和线上资源切换步骤见[品牌迁移说明](docs/brand-migration.md)。

Android 客户端的 SemVer 自动提升、迁移兼容和发布规则见[版本管理文档](docs/version-management.md)；当前版本为 `1.0.0`，版本记录见[CHANGELOG.md](CHANGELOG.md)。
