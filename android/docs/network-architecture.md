# 网络与订阅代码组织

应用源码命名空间为 `io.github.all2next.vpn`。公共 HTTP 与传输层在 `core/network`，各功能维护自己的 Retrofit 接口和数据类型。

```text
core/network/
├── NetworkClient.kt            Retrofit 实例、通用拦截器和转换器
├── auth/                       Android Keystore、设备证明和后端会话续签
├── socks/                      本机 SOCKS 端点与 HTTP 探测
├── security/                   业务 HTTP 请求的网络策略
└── transport/                  加密通信拦截和密钥引导

modules/
├── account/data/               账号 API、账号偏好和设备标识
├── subscription/
│   ├── official/               后端订阅列表加载与刷新
│   ├── importer/               混合输入、格式转换与二维码
│   └── SubscriptionParser.kt  下载与节点构建
├── node/
│   ├── location/               节点地区和 GeoIP
│   ├── grouping/data/          私人源和图标
│   └── testing/                延迟、带宽、链路类型与解锁测试
├── notification/data/          公告 API 与模型
└── settings/update/            客户端应用更新查询
```

## 订阅导入流程

自有后端的受保护请求在应用拦截层获取会话、生成设备证明，再封装进 native AES-256-GCM 报文。认证凭据与 Android 配置的后端地址绑定。托管订阅会携带当前账户的会话，第三方源沿用原有 UA 选择和请求流程。 [加密通信说明](encrypted-transport.md) · [账户认证](../../backend/docs/account-authentication.md)

1. 输入框接收手动输入、剪贴板、二维码或文件内容。
2. `SubscriptionInputDetector` 使用 `SubscriptionTextNormalizer` 递归解码并拆成明文片段，区分配置之外的远程订阅地址与本地配置。
3. 本地配置保存为 `LocalSubscriptionContent`，直接携带片段列表进入转换器。多份 YAML/JSON 的边界保留在列表中，不拼接后再次解码。
4. 远程响应使用 `SubscriptionConverter` 的字符串入口，先归一化，再复用同一套片段转换流程。
5. YAML/JSON 解析器读取节点字段，`NodeUriEncoder` 统一编码节点 URI，并补充连接参数。
6. `SubscriptionParser` 将 URI 解析成应用节点；`PersonalSources` 负责私人源导入和更新，`PersonalSourceStore` 保存组及成员。

## 依赖边界

- `SubscriptionTextNormalizer` 只处理文本与配置边界，不调用格式解析器。
- `SubscriptionConverter` 调度格式解析器；`NodeUriEncoder` 不反向依赖转换器或解析器。
- `JsonSubscriptionParser` 将 JSON 字段映射到编码器使用的连接参数。`ClashYamlParser` 的原生出站 YAML 分支可以复用 JSON 适配器。
- `SubscriptionParser` 提供本地内容与远程抓取入口，格式适配器不发起网络请求。
- 节点测试共用 `modules/node/testing/common` 的测试会话和 `core/network/socks` 的探测能力，各测试类型在自己的子包内维护。
- 私人源图标属于节点分组的数据能力。远程图标加载使用公共客户端，本地图标存储管理应用私有文件。

相关单元测试按生产代码的包结构组织于 `app/src/test/java`。
