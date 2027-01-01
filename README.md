# Lychee VPN

Lychee VPN 包含 Android 客户端、TypeScript 服务 `vpn-backend` 和管理后台 Lychee Admin。客户端使用 sing-box 处理代理与分流，后端可运行在 Cloudflare Workers 或 Linux 上。

## 从哪里开始

| 目标 | 入口 |
| --- | --- |
| 配置节点源、选择地区、调整节点测试 | [Android 使用说明](android/README.md#使用客户端) |
| 本地构建 ARM64 APK | [工具链与签名](android/README.md#构建准备) · [第三方源码](third_party/README.md) |
| 理解节点导入、分组连接和 VPN 入站 | [网络与订阅](android/docs/network-architecture.md) · [单内核架构](android/docs/native-core-design.md) |
| 运行后端和管理后台 | [后端开发说明](backend/README.md) · [存储与升级](backend/docs/storage.md) |
| 排查登录、设备切换和官方订阅 | [客户端鉴权](backend/docs/client-auth.md) · [单账户单会话](backend/docs/device-login-sessions.md) · [官方源环境检测](android/docs/native-security.md) |
| 核对更新和下载流程 | [版本管理](docs/version-management.md) · [对象存储](apis/README.md) |

## 版本与构建

检出代码的客户端版本以 [android/version.properties](android/version.properties) 为准。变更内容见 [CHANGELOG](CHANGELOG.md)。应用名、英文品牌和正式 APK 文件名来自 [branding.properties](android/branding.properties)。本地构建、Release 附件同步和后台发布是独立操作。

在仓库根目录初始化 Android 构建使用的源码。仅开发后端时可跳过这一步。

```sh
git submodule update --init -- third_party/sing-box
git submodule update --init --recursive -- third_party/hev-socks5-tunnel
```

## 工程文档

[工程架构](docs/architecture.md) 汇总目录和验证命令。客户端与后端分别维护[客户端模块边界](android/docs/module-boundaries.md)和[后端模块边界](backend/docs/module-boundaries.md)。[Android 验证工作流](.github/workflows/android.yml)和[后端验证工作流](.github/workflows/backend.yml)记录 CI 实际执行的步骤。

[客户端重构报告](android/docs/refactor-report.md)和[工程重构报告](docs/refactor-report.md)记录当时的源码布局和验证结果。
