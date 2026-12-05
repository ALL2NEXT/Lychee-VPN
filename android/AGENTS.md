# Android 修改约定

Android 使用一个 Gradle `:app`。源码职责、依赖边界和检查入口见[客户端架构](docs/architecture.md)及[模块边界](docs/module-boundaries.md)。

- Android 显示名、英文品牌和 Release APK 文件名统一从 `branding.properties` 读取。`brandName` 同时作为应用自身 HTTP User-Agent；第三方订阅 UA 必须独立使用代理客户端兼容列表或用户自定义值。
- 更换品牌时保持 `applicationId`、实际签名证书和用户数据连续。数据库文件、Keystore 别名及偏好文件须经可重试迁移；迁移失败时保留原文件和密钥，不允许静默清空后新建。

- 先选定业务状态、规则或数据的所有者，在对应的 `modules/<owner>/` 扩展实现。依赖组装、Android 组件入口和跨页面导航放在 `app/`。
- 跨业务引用使用目标模块 `api/` 公开的能力。公开契约用业务模型和只读流。Room 查询、DataStore 键和底层网络调用由数据层维护。
- 保持 `app → modules → core → shared` 的依赖方向，检查新增的文件与业务模块依赖有无循环。领域规则只使用纯类型和规则。`shared/` 用于多个所有者确实共同使用的能力。
- 新的组合入口需更新 `scripts/architecture/BoundaryRules.java` 中对应的文件边界并解释用途。调整规则时同时添加能检出相关违规的检查器用例。
- 调整持久化时核对现有 Room 表和迁移、DataStore 文件与键、默认值、类型、写入次序及原子性。VPN 启动从同一个偏好快照解码运行参数。
- 调整包路径时核对 Manifest、应用 ID、R8、JNI 类名、签名和序列化字段。保留原有服务生命周期、原生构建及协议。
- 在本目录运行 `./gradlew :architectureCheck :architectureCheckTest :app:check`。涉及构建、启动、Room 或内核时，另验证对应 APK 和设备路径。
