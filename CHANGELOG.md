# Changelog

## 2.0.0 — 技术标识去品牌化

- Android 与后端改用单一的 `secure-transport-v1` 加密通信协议。此次协议切换需要配套后端。
- 本地数据库、Keystore 包装密钥、应用配置和设备 ID 派生命名空间改用固定技术标识。历史开发安装需重新初始化数据。
- 更新检查直接读取真实 SemVer，按数字分段比较。Gradle 安全选项统一为 `security.*`，默认签名文件名为 `release.jks`。

## 1.0.2 — User-Agent 分流与私人源编辑

- 官方后端托管订阅下载按实际请求目标使用 `Lychee`；后台配置中的第三方订阅仍按代理客户端 UA 兼容规则请求。
- 私人源 UA 模式明确默认自动模式，自定义模式沿用已保存设置及用户填写值；自动模式的七个 UA、顺序和重试逻辑保持不变。
- 编辑私人源弹窗将模式标题和选项简化为「UA 模式」「自动」「自定义」，仅在自定义模式显示输入框。

此文件记录已确认的 Android 客户端变更。自动更新版本号不代表已创建 Git Tag、GitHub Release 或发布 APK。

## 1.0.1 — Lychee 品牌迁移

- Android 显示名统一为 `Lychee VPN`，官方后端通信 User-Agent 使用品牌变量 `Lychee`；第三方机场 UA 自动匹配列表、优先级、回退、重试和自定义值保持兼容。
- 新建本地数据库、应用偏好和 SQLCipher Keystore 包装键使用 Lychee 标识；旧数据库、密钥别名和偏好设置保留并安全迁移，失败时保留原数据。
- Android 加密传输切换至 Lychee 协议标识；后端按请求标识处理新旧协议并返回匹配格式，兼容旧客户端。
- Release APK 标准文件名设为 `lychee-vpn.apk`。

## 1.0.0 — SemVer 基线

- 以 `1.0.0` 开始客户端 SemVer 序列，`VERSION_CODE` 从 25 递增到 26。
- 新客户端和后端识别旧 CalVer；旧版更新接口获得兼容别名，避免旧检查器因版本比较而跳过迁移 APK。
- 更新 Gradle 版本校验、GitHub Actions、R2 发布说明、版本管理文档及版本比较测试。

## 26.12.0 — CalVer 配置基线

- 建立客户端 CalVer 配置基线。本条记录不表示已创建 Git Tag、GitHub Release 或发布 APK。
