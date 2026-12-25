# Android 4.14.0 协议与核心适配

> 历史记录：4.14.0 曾同时接入 sing-box 与 Xray。当前版本已移除 Xray，仅保留 sing-box；单内核架构见 [native-core-design.md](native-core-design.md)。

## 数据流与依赖

旧流程把 YAML、原生 JSON 编成 URI，随后订阅解析器、核心选择器、显示层和两个生成器各自读取 URI。现在每种输入只在导入边界解码。业务层仍传递 Node，配置生成以其中的 NodeSpec 为准。

1. modules/subscription/importer 中的 SubscriptionTextNormalizer 处理混合文本、标准及 URL-safe Base64、嵌套编码和 gzip。JSON/YAML 块中的地址不会被识别为新订阅。
2. ProtocolInput.uri 读取分享链接。ClashYamlParser 与 JsonSubscriptionParser 从结构化字段创建 ProtocolInput。StructuredInput.export 生成分享链接和既有 MD5 标识，不参与运行参数解析。
3. shared/model/protocol 供上层共同依赖。Parameters 处理别名、数字、布尔、时长、带宽、传输与 TLS。NodeSpec 持有 Endpoint、独立 ProtocolOptions、可选传输、安全、原生扩展与来源。协议自带传输时没有额外的 V2Ray 传输层。未设置值用 null 表达，默认值由映射层决定。
4. NodeValidator 与 core/engine/CoreCompatibility 分别检查节点自身约束和核心限制。CoreRegistry 对所有非 VLESS 协议固定选择 sing-box；VLESS 先尝试 sing-box，仅当 sing-box 无法无损支持其传输层、安全层或扩展参数时回退 Xray，两个核心都无法无损支持时报告双方原因。启动、网络、认证和握手失败不触发核心重选。
5. SingBoxOutboundBuilder 和 XrayConfigGenerator 生成协议出站，SingBoxConfigGenerator 和 XrayVpnConfig 组合 DNS、分流和入站。CoreBackend 调用真实运行器执行 --check。VPN 仅为选定的单条线路生成和校验配置。
6. VpnSessionFactory 管理端口预留、原生会话、TUN 和 HEV。单节点测速、带宽和 IP 检查通过 NodeTestProxyManager。批量测速按核心分组，校验合并配置后再启动，批次失败时沿用有界逐节点回退。

## 能力矩阵

下表列出适配器候选范围。每个具体配置仍需校验。版本来自 Gradle，sing-box 编译标签同时用于 Go 构建和 Kotlin 能力检查。

| 协议 | sing-box 1.15.0-beta.3 | Xray 26.11.9 | 约束 |
|---|---|---|---|
| VLESS | 优先 | 回退 | sing-box 不能无损支持传输层、安全层或扩展参数（XHTTP、mKCP、gRPC authority/multi、Reality spiderX、VLESS encryption、xrayMux、verifyPeerCertByName、ECH 强制查询等）时才使用 Xray |
| VMess | 支持 | 支持 | global padding 和 authenticated length 走 sing-box |
| Trojan | 支持 | 支持 | 未指定时使用 TLS |
| Shadowsocks | 支持 | 支持 | SIP003 插件走 sing-box，支持 obfs-local、v2ray-plugin |
| Shadowsocks 2022 | 支持 | 候选 | AES-128 每段密钥 16 字节，AES-256 和 ChaCha20 每段 32 字节，具体方法需核心校验 |
| AnyTLS | 支持 | 不支持 | 裸数字空闲时长按秒，保留 min_idle_session=0，不接受 max_idle_session |
| Hysteria 1 | 支持 | 不支持 | UDP、TLS，支持 auth_str、Base64 auth 和上下行带宽 |
| Hysteria 2 | 支持 | 支持 | IPv6、跳端口、带宽、salamander。Xray 的跳跃间隔需整秒 |
| TUIC | 支持 | 不支持 | UUID 认证、QUIC、心跳、拥塞控制及 0-RTT |
| WireGuard | endpoint | 支持 | 单对端，保留 allowed IP、预共享密钥、reserved 和 keepalive |
| SOCKS | 4/4a/5 | 5 | UDP over TCP 走 sing-box |
| HTTP / HTTPS | 支持 | 支持 | 自定义代理路径和 Host 走 sing-box |
| Naive | 支持 | 不支持 | Android 编译标签 with_naive_outbound |
| MASQUE | 不支持 | Cloudflare WARP | PKCS#8 或 SEC1 P-256 私钥、PKIX 公钥及客户端 IP |

- sing-box 支持 TCP/RAW、WS、gRPC（service_name、idle_timeout、ping_timeout、permit_without_stream）、HTTP/h2、HTTPUpgrade、V2Ray QUIC（需 TLS）。XHTTP、mKCP、gRPC authority/multiMode、TCP HTTP 伪装头（headerType=http）不能由 sing-box 无损表达，VLESS 使用它们时回退 Xray。KCP 不接受无法生效的旧 seed 和伪装头。
- sing-box 支持 Reality 搭配 RAW、WS、gRPC、HTTP/h2、HTTPUpgrade 等 TLS 传输，但不支持 SpiderX。整证书指纹（pcs/pinSHA256）在 sing-box 中映射为 certificate_sha256，公钥 SHA-256（certificate_public_key_sha256）、自定义 CA、跳过证书验证由 sing-box 处理；verifyPeerCertByName 和 Reality ALPN/版本限制回退 Xray。ECH 可使用配置列表或 DNS，不能与 Reality 同时使用；echForceQuery 回退 Xray。Clash 的 fingerprint 和 client-fingerprint 分别对应证书固定和浏览器指纹。浏览器指纹必须属于 sing-box 内置 uTLS 枚举，否则 VLESS 回退 Xray。
- 原生 multiplex 与 mux 作用域独立。XHTTP extra 限定已映射的字段，未知字段不会直接透传。OriginalConfig 保存单个代理对象或原始链接。代理链、dialerProxy、detour、多对端 WireGuard 无法直接转为单节点。导入器报告不支持的关联，独立出站仍可导入。
- 输入限节点配置。路由、入站、控制面、完整订阅的分组策略与依赖本地文件的证书配置不会替换客户端设置。不能从历史 URI 还原旧版本导入时已丢失的信息。

## 数据和错误

Room 18 → 19 仅为 nodes 增加可空 TEXT 列 nodeSpecJson。沿用 SQLCipher 和现有密钥。按 rowid 每批 128 条转换，保留旧链接、组关系、测速值和所有业务字段。损坏记录保留原文，没有配置列内容时允许读取历史链接。已有配置含 schemaVersion=1，未知版本拒绝直接解释。下次演进应在 NodeSpecCodec 显式增加旧版本转换。更改链接时使用重新导入的 Node 再复制业务字段。仅更改名称、状态和分组时保留原配置。

ImportReport 记录失败位置和字段，兼容性结果区分错误与提示。配置失败只显示节点标识摘要、协议、核心版本及可识别的字段和错误短语。原生校验文件在 finally 清理。不要在日志或工单中粘贴配置、原始订阅或完整原生错误。

## 扩展

- 新协议需增加 NodeType、ProtocolOptions 子类与编码判别，分别接入 URI、结构化字段、分享导出、NodeValidator、显示标签与协议偏好。只在已实现适配和实际校验的核心开放，并加入多格式、回环、错误和原生夹具测试。
- 新核心需声明 ProxyCore、构建版本与能力，提供 CoreBackend、独立出站映射、配置校验和可关闭会话。在 CoreBackends 注册并在 CoreRegistry 声明候选次序，补齐协议设置、批量测速、TUN、HEV、切换及资源释放测试。避免在各业务模块判断链接参数。

## 验证入口

在 android 目录执行以下命令。

~~~powershell
.\gradlew.bat :architectureCheck :architectureCheckTest :app:check :app:assembleDebug
~~~

ProtocolPipelineTest 读取替换服务器、名称、密钥和认证信息的 92 条样例。两套配置分别位于 app/build/singbox-config-fixtures 和 app/build/native-config-fixtures。运行原生测试时使用独立目录，只放入本次生成的合成配置，并保持上述目录与 app/src/main/assets/rule-sets、app/src/test/resources/routes-cn.json 的相对位置。Windows 主机不含 Android Naive 运行库，Naive 应使用 Android 编译产物校验。不要把工作区历史私人配置加入夹具。

~~~powershell
# 在全新检出且已初始化两个内核子模块的 android 目录运行
.\gradlew.bat --no-build-cache :app:testDebugUnitTest
Push-Location native/singbox-runner
go test -count=1 '-tags=with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api,with_conntrack' '-ldflags=-checklinkname=0' .
Pop-Location
Push-Location native/xray-runner
go test -count=1 .
Pop-Location
~~~

Android CI 在单元测试后依次运行两个内核，避免监听端口冲突。除了协议样例，还需保留同一次测试生成的 core-tun-config-fixtures、inbound-routing-fixtures 和 remote-rule-set-fixtures。后者包含从 BuildConfig 导出的 sing-box 版本，供内核判断已移除的配置字段。TUN、手机与局域网分流组合、远程规则集仅做配置构建检查，不创建设备或下载规则。

配置校验、核心启动、端到端连通分别记录。主机测试不会建立 Android VPN，也不证明远程节点可连接。

## 4.14.0 本地验收记录

- 新增 NodeSpec.kt、ProtocolInput.kt、Parameters.kt、NodeValidator.kt、StructuredInput.kt 和 ConfigFailure.kt。修改 Node、NodeEntity、AppDatabase、订阅导入器、CoreBackend、CoreCompatibility、两个核心生成器、VpnSessionFactory、连接与测速入口。删除 NodeUriEncoder.kt、SubscriptionTls.kt、SingBoxConfigParsing.kt，清除生成器对 URI 查询参数的重复解析。
- 兼容性修复覆盖 AnyTLS 裸数字时长和零值、VLESS XHTTP 与 Reality 组合、SS 2022 密钥长度、IPv6 地址、证书校验参数和 MASQUE 默认配置。真实核心还发现 Hysteria2 跳端口列表中的单端口需要写作 443:443，已修复并添加断言。
- 92 条脱敏样本包含 AnyTLS 68、Shadowsocks 11、VLESS 5、Hysteria2 5、VMess 2、Trojan 1。Android ARM64 运行器逐份执行 --check，sing-box 91 份、Xray 19 份通过，18 条由两个核心共同覆盖。另有 8 份合成配置通过，共 118 份。未连接原始节点。
- Windows 主机使用锁定源码运行 Go 测试。含子测试，sing-box 148 项、Xray 48 项通过。两套核心都对各自支持的脱敏配置实际创建、启动和关闭实例。Xray 其他导出配置仅加载构建，Naive 只在 Android 做配置校验。
- Android 单元测试 307 项通过，零跳过。架构检查 300 个文件、1128 条依赖、零违规，9 个检查器用例通过。Lint 0 错误、125 条警告。Debug ARM64 产物版本为 4.14.0，versionCode 为 81。
- NodeMigrationTest 用 Robolectric SQLite 在简化表上迁移 130 条记录，覆盖跨批次、损坏数据、分组及业务字段。CorePreparationTest 使用测试后端验证候选选择和无效备用隔离。未在存量 SQLCipher 数据库或真实故障切换场景中验证。
- 未做 Android 全流程界面、远程订阅更新、真实 VPN 建连断开、TUN/HEV、在线测速、IP 质量和实际 DNS 分流回归。配置校验不能证明远程认证、握手和网络可达。导入诊断及核心预检已接入，网络阶段仍沿用部分原有错误处理，未覆盖所有原生扩展和错误类型。
