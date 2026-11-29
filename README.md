# Chimera

Chimera 包含 Android VPN 客户端、TypeScript 后端和随服务部署的 Web 管理后台。

| 目录 | 内容 |
| --- | --- |
| [android/](android/README.md) | Android Gradle 工程、Kotlin 客户端、JNI 和内核运行器 |
| [backend/](backend/README.md) | Cloudflare Workers 与 Linux 后端、管理后台、SQL 迁移和部署配置 |
| [apis/](apis/README.md) | 客户端和服务端的接口说明 |
| [core/](core/README.md)、`hev-socks5-tunnel/` | Android 构建使用的内核和 TUN 子模块 |

开发入口、模块职责、源码路径和构建命令见[工程架构](docs/architecture.md)。基线对比和验证结果见[重构报告](docs/refactor-report.md)。
