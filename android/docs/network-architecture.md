# 网络与订阅

以下路径相对于 [Android 源码根目录](../app/src/main/java/io/github/all2next/vpn/)。公共 HTTP 客户端位于 `core/network/NetworkClient.kt`，具体业务维护自己的 Retrofit 接口。订阅请求按目标地址选择凭证和 User-Agent，导入后再统一生成节点。

## 请求边界

[SubscriptionRequests.kt](../app/src/main/java/io/github/all2next/vpn/modules/subscription/SubscriptionRequests.kt) 将相对地址解析到后端，再比较协议、主机和端口。界面上的“官方源”和“私人源”分类不能代替目标地址判断。

| 请求 | 客户端行为 | 关键实现 |
| --- | --- | --- |
| 官方后端 | 应用 UA 取 `brandName`。受保护接口使用账户会话，经加密传输发送。 | `core/network/auth/`、`core/network/transport/` |
| 官方订阅目录与下载 | 读取 `/api/client` 的来源、版本和设置，再按需获取 `/api/subscription/<id>`。两类请求均携带环境检测结果。 | `modules/subscription/official/`、`SubscriptionApi.kt` |
| 第三方订阅 | 自动模式按 `ThirdPartySubscriptionUserAgents.automatic` 的顺序尝试。自定义模式只使用指定 UA。第三方请求不携带官方会话。 | `modules/subscription/SubscriptionParser.kt` |
| 应用更新 | 请求 `/api/app/update`，比较数值版本并读取下载地址。 | `modules/settings/update/` |

第三方 UA 中的版本字符串用于订阅格式匹配。升级随包内核时，应独立核对这些匹配规则。官方源权限及错误处理见[客户端鉴权](../../backend/docs/client-auth.md)和[原生安全检测](native-security.md)。

## 从输入到节点

1. `SubscriptionInputDetector` 区分远程地址和本地内容。`SubscriptionTextNormalizer` 负责解码与分片，保留多份文档之间的边界。远程响应经 `SubscriptionParser` 读取，必要时解压 GZIP。
2. [SubscriptionConverter](../app/src/main/java/io/github/all2next/vpn/modules/subscription/importer/SubscriptionConverter.kt) 逐片尝试 JSON、Clash YAML 和 URI。格式适配器统一产出 `ProtocolInput`。
3. `ProtocolInput.normalize()` 生成 `NodeSpec`。`StructuredInput.export` 提供可导出的链接，`NodeSpecCodec` 将结构化参数保存在 `nodeSpecJson`。导入报告分别记录可读节点与字段问题。
4. `NodeValidator` 检查参数，`CoreCompatibility` 检查随包内核的协议能力。最终运行配置还要通过 [sing-box 运行器校验](native-core-design.md#升级与验证)。导入成功不保证远端可连接。

## 来源与持久化

- `modules/subscription/application/PersonalSources.kt` 处理私人分组的创建、编辑、导入和刷新。`PersonalGroup.kt` 定义合并规则，`data/PersonalSourceStore.kt` 保存分组及成员。
- 普通分组按原始链接去重后追加。订阅分组刷新时按链接逐条匹配旧记录，保留重复条目并复用可匹配的节点 ID。获取失败时保留已有分组内容。
- `modules/node/location/NodeLocationResolver.kt` 按设置使用节点名或服务器入口地址批量识别地区。`modules/node/grouping/domain/ConnectionGroups.kt` 将来源筛选后的原始节点引用动态汇总为全球和各国家与地区重构分组。

## 相关验证

[ProtocolPipelineTest](../app/src/test/java/io/github/all2next/vpn/core/engine/ProtocolPipelineTest.kt) 覆盖跨格式导入和协议参数。[SingBoxGeneratedConfigTest](../app/src/test/java/io/github/all2next/vpn/core/engine/SingBoxGeneratedConfigTest.kt) 导出探测与 VPN 配置。账户凭证和请求包装见[加密通信](encrypted-transport.md)。
