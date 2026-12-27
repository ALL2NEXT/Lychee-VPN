# 原生安全检测

native 安全代码直接放在 `app/src/main/cpp/security/`，不再包含 `detection/`、`handling/` 子目录。每个检测项在自己的文件内完成检测与处置。

| 文件 | 检测与默认处置 |
| --- | --- |
| `screenshot_capture_detector.cpp` | Activity 创建时设置 `FLAG_SECURE`，禁止应用窗口截图和普通录屏；不采集截图事件 |
| `blacklist_detector.cpp` | 命中软件包名单时生成检测代码 |
| `adb_detector.cpp` | USB 调试开关开启时生成检测代码 |
| `developer_mode_detector.cpp` | 开发者选项开启时生成检测代码 |
| `signature_detector.cpp` | 上报签名不匹配或签名信息不可读取 |
| `xposed_detector.cpp` | 检查核心类、ClassLoader/DEX 路径、方法缓存、Hook 回调、调用栈、映射与文件；命中后生成检测代码 |
| `lsposed_detector.cpp` | 检查 LSPosed 类、加载器、调用栈、LSPlant 映射及已知 Java 方法的异常 native 标志；命中后生成检测代码 |
| `root_detector.cpp` | 检查 su/PATH、Magisk/KernelSU/APatch 文件、专属挂载、SELinux 域、有效 capabilities 与 Magisk 服务；命中后生成检测代码 |
| `lspatch_detector.cpp` | 检查 ApplicationInfo 组件工厂/Application、metadata、加载器类、APK assets、私有缓存与映射；命中后生成检测代码 |
| `npatch_detector.cpp` | 检查 NPatch 组件、metadata、加载器类、APK 配置/原始包、私有目录结构与原生库映射；命中后生成检测代码 |
| `capture_proxy_detector.cpp` | 保持系统代理隔离；记录 HTTP/PAC 系统代理或代理检测不可用情况 |
| `security.cpp / security.h` | 调度检测、收集风险代码并写入日志 |
| `detection_utils.cpp / detection_utils.h` | 有界文件/目录读取、arm64 直接系统调用、代码字节对比、ClassLoader、ApplicationInfo、系统设置和软件包查询辅助方法 |

## 执行时机

[NativeSecurityDetector](../app/src/main/java/io/github/all2next/vpn/core/platform/security/NativeSecurityDetector.kt) 管理 JNI 调用、窗口保护和网络检测状态。进程启动时按构建配置注册代理变化监听。窗口保护在 Activity 上应用，完整环境扫描由官方源更新流程触发。

[SecurityMonitoring](../app/src/main/java/io/github/all2next/vpn/modules/security/api/SecurityMonitoring.kt) 整理本次扫描结果，去掉空值和重复代码并排序。原生库不可用或扫描失败也会产生检测代码。截图保护使用 `FLAG_SECURE`，应用不采集截图事件。

## 官方源请求与后台处理

- 获取官方目录和下载托管订阅时，客户端在业务请求中携带 `securityStatus` 和 `securityCodes`。检测结果随请求进入[加密传输](encrypted-transport.md)。
- 后端按已认证设备更新最近检查状态和时间。发现异常时按设备和代码累计记录，管理员可在“环境异常”页面复核。该写入流程不改变账号的 `identity_type`。
- 后端按订阅安全策略和设备状态决定是否下发官方内容。请求参数、返回错误与处理条件见[官方源环境检测](../../backend/docs/client-auth.md#官方源环境检测)。

## 抓包防护

开启相应网络保护后，以下情况会拒绝对应的网络请求并记录风险代码，应用进程继续运行。

- TLS 证书、信任链或主机名验证失败。
- 业务请求试图通过不允许的外部代理路由发送。
- 业务请求试图向外部地址发送未加密 HTTP。
- HTTPS 连接尝试重定向降级到 HTTP。

API、订阅、测速下载、公网 IP 查询、分应用规则及 Geo/规则资源下载接入统一网络策略。固定回环地址和显式的 HTTP 节点连通性探测保留原用途，不承载应用账户请求；HTTPS 节点探测同样禁止降级。VPN/TUN 接口本身不作为抓包证据。

网络检测事件由 Kotlin 维护在进程内。系统 HTTP/PAC 代理仍会被隔离；这些网络安全措施只影响对应请求，不触发进程退出。

## 注入与提权检查

参考并独立实现以下项目中的检测思路，固定阅读版本，未引入上游运行时代码、二进制或构建插件：

- [Catched](https://github.com/cnfatal/Catched/tree/c0ecaac9ea7dfd160ad16792f223be3e65977ff4)：ClassLoader、方法缓存、ART 方法标志、Root、LSPatch/NPatch。

ClassLoader 检查覆盖应用、系统、当前扫描线程的 context loader 及其父链，查找已知框架核心类与明确的框架路径；不会仅因应用使用自定义加载器而判定异常。类探测使用 `Class.forName(name, false, loader)`，避免主动执行待查类的初始化；读取已存在的 Xposed 静态缓存可能触发该类初始化。未启用 VMDebug 全堆实例枚举。

ART 检查通过 JNI 反射读取 `Runtime.exec`、`ClassLoader.loadClass`、`Activity.onCreate`、`ContextWrapper.attachBaseContext` 等已知 Java 方法的 modifiers，检查异常 native 位。不会把 `jmethodID` 当指针、猜测 ArtMethod 偏移，也不会仅凭编译控制标志判定 Hook。反射不可访问的可选字段跳过，已支持的文件/映射检查继续执行。

Root 检查不执行 su、不发起提权请求。管理器安装记录仍属于软件名单；su、Root 专属挂载或实际进程提权痕迹作为风险信号上报。`test-keys`、普通 `overlay/tmpfs`、开发者选项本身不作为 Root 证据。受系统权限隐藏的 Root 文件不可见时，不能据此保证设备未 Root。

LSPatch/NPatch 只检查本应用的组件、metadata、资产、私有目录和已加载映射，不会仅因安装了对应管理器而上报风险。普通自定义 AppComponentFactory、仅 sourceDir 位于 cache、只读 profile 或通用 Seccomp/SIGSYS 状态均不单独作为重打包证据。

## 构建开关

Release 默认开启检测、截图和代理防护。Debug 默认关闭这三类开关。下表列出 Release 默认值。

| Gradle 属性 | 默认值 | 行为 |
| --- | --- | --- |
| `security.blockScreenshots` | true | 预先禁止窗口截图，不依赖截图回调开关 |
| `security.blockHttpProxy` | true | 保持代理绕过及网络发送路径防护 |
| `security.reportFindings` | true | 生成 `BuildConfig.SECURITY_REPORT_FINDINGS`。当前官方源请求直接使用本次扫描结果，未读取此字段 |

检测开关为 `detectCapture`、`detectXposed`、`detectLsposed`、`detectRoot`、`detectLspatch`、`detectNpatch`、`verifySignature`、`detectBlacklist`、`detectAdb`、`detectDeveloperMode`，均使用 `security.` 前缀。代理防护开启时，即使关闭 `detectCapture`，仍会检查系统代理。

`expectedCertSha256` 使用预期签名证书的 64 位十六进制 SHA-256，通过 `-Psecurity.expectedCertSha256=<值>` 设置。继续使用原签名证书和密钥。

默认构建：

```powershell
.\gradlew.bat :app:assembleDebug
```

窗口截图保护通过 `FLAG_SECURE` 独立启用；应用不采集 Android 截图回调事件。Android 自身的系统提示由系统控制。

客户端无法识别所有被动抓包，对方仍可记录加密报文、目标 IP 和流量时间。当前没有绑定后端 SPKI 公钥；系统信任库遭特权修改或进程遭 Hook 时，不能保证业务明文始终不可获取。
