# Android 与后端的 AES-GCM 通信

Android 的账号、配置、通知、托管订阅、代理应用名单及流量上报接口通过 `POST /api/transport` 传输。请求方法、路径、查询参数、Content-Type、正文和时间戳一起加密；服务端解密后交给原有路由。响应状态码、响应头和正文也一起加密，校验成功后恢复成原有 Retrofit/OkHttp 响应。

第三方订阅、规则下载和测速仍使用各自的 HTTP 协议。应用和代理节点之间的 VPN 协议由原有核心负责。

## 首次配置服务端

在仓库的 `backend` 目录执行：

```powershell
node scripts/generate-transport-key.mjs
```

脚本生成 RSA-3072 密钥，将 Base64 PKCS#8 私钥写入 `backend/.secrets/client-transport.env`，不会覆盖现有文件或将私钥打印到终端。此目录和 Wrangler 的 `.dev.vars` 已加入 Git 忽略规则。

Cloudflare Workers：将文件内 `CLIENT_TRANSPORT_PRIVATE_KEY` 等号后的值保存为同名 Worker Secret；例如运行下面命令后在提示中输入密钥值。使用分层配置时，为命令添加 `--config wrangler.tiered.jsonc`。

```powershell
npx.cmd wrangler secret put CLIENT_TRANSPORT_PRIVATE_KEY
```

本地 Wrangler 将生成文件中的整行配置放入 `backend/.dev.vars`。Linux 将同一行放入服务的环境文件，例如 `/etc/vpn-backend/backend.env`，然后重启服务。

将 Android 与使用同一版本协议的后端配套运行，配置服务端私钥，按[后端初始化说明](../../backend/README.md#本地验证)准备 `USERS_DB` 与 `SUBSCRIPTIONS_DB`。后端未配置密钥时，公钥接口返回 503，Android 请求失败。已配置密钥时，客户端业务接口的直接明文请求返回 426。管理后台和健康检查使用各自的 HTTP 入口。

## 密钥和报文

- `GET /api/transport/key` 仅返回 DER SPKI 公钥，类型为 `application/pkix-key`。应用通过现有 HTTPS 证书校验取得公钥，按后端地址缓存 30 分钟。仅本地回环开发允许 HTTP。公钥引导与密文请求都禁止重定向。
- 每个 native 会话从系统熵源生成两把独立的 256 位 AES 密钥，分别用于请求和响应，用 RSA-OAEP-SHA256 一起封装。密钥不经 JNI 返回 Kotlin，也不写入持久化存储；native 会话释放或响应校验后清零密钥。
- AES-256-GCM 使用随机 12 字节 IV 和 16 字节认证标签。请求和响应分别使用 UTF-8 AAD `secure-transport-v1/request` 和 `secure-transport-v1/response`，请求 AAD 追加完整报文头。随机数生成器的个性化参数为 `secure-transport-v1`。
- 请求二进制格式为 `REQ1 | RSA密文长度(u16大端) | RSA密文(64字节密钥材料) | IV(12) | 密文 | Tag(16)`。
- 响应二进制格式为 `RES1 | IV(12) | 密文 | Tag(16)`。请求和加密响应的 Content-Type 均为 `application/vnd.secure-transport.v1`。加密响应的外层 HTTP 状态为 200，业务状态码封装在经认证的响应中。
- 请求明文使用 UTF-8 JSON，字段为 `method`、`path`、`contentType`、`body`、`timestamp` 和可选的 `authorization`。`body` 为标准 Base64，`timestamp` 为 Unix 毫秒。受保护请求在 `authorization` 内使用 `Bearer <accessToken>`。响应明文包含 `status`、`headers` 和 `body`，其中 `headers` 是名称和值的二维数组，`body` 为标准 Base64。
- 官方 HTTP 客户端先校验会话和目的地，再进行加密。在解密的 401 指明 Access Token 无效或到期时，可刷新一次后重新封包发起原请求。外层请求没有 Authorization，Refresh Token 只出现在刷新请求加密后的正文中。[客户端鉴权](../../backend/docs/client-auth.md)
- 客户端时间需与服务端相差不超过两分钟。服务端使用 `USERS_DB` 中的 `client_transport_nonces` 表和唯一约束拒绝并发或跨实例重放，自动建表并清理过期记录，不修改账号数据。加密入口不允许访问管理接口或再次进入传输入口。
- 请求明文上限 1 MiB；响应业务正文上限 16 MiB。客户端拒绝明文响应、认证失败和超限报文；单次 native 会话只允许加密一次、解密一次。公钥轮换使缓存失效时，当前请求会失败，下一次请求重新取公钥。

## native 实现与验证

`app/src/main/cpp/transport` 使用静态链接的 [Mbed TLS 3.6.7](https://github.com/Mbed-TLS/mbedtls/releases/tag/v3.6.7)。CMake 固定源码提交和 SHA-256，只编译所需密码模块。首次构建需要下载源码，之后复用 CMake 缓存；可用 `FETCHCONTENT_SOURCE_DIR_TRANSPORT_MBEDTLS` 指向同版本的本地源码。相关 API 见 [GCM 文档](https://mbed-tls.readthedocs.io/projects/api/en/v3.6.4/api/file/gcm_8h/)。许可证副本位于 APK 的 `assets/licenses`。

Kotlin 负责 HTTP 拦截和报文编码，AES、随机数、RSA 和认证校验都在 C++ 中完成。服务端用 WebCrypto，实现由 Worker 和 Linux 共用。

服务端协议测试：

```powershell
Push-Location backend
npm.cmd run build
node --test tests/client-transport.test.mjs
Pop-Location
```

### 验证 C++ 与 WebCrypto 互通

没有设置 `NATIVE_TRANSPORT_TEST_EXE` 时，后端测试会跳过依赖原生程序的用例。以下 PowerShell 命令从仓库根目录执行，假设已完成后端依赖安装和构建，并使用 Visual Studio 多配置生成器。单配置生成器通常直接在构建目录生成可执行文件，按实际路径设置变量。

CMake 缓存包含绝对路径。移动过仓库或更换编译器后，若 `CMakeCache.txt` 中的 `CMAKE_HOME_DIRECTORY` 与当前源码目录不符，选一个新的 `$buildDir`，再重新配置和构建。

```powershell
$buildDir = 'android/.cxx/transport-host'
cmake -S android/app/src/main/cpp/transport -B $buildDir -DTRANSPORT_BUILD_TESTS=ON
cmake --build $buildDir --config Release
$env:NATIVE_TRANSPORT_TEST_EXE = (Resolve-Path "$buildDir/Release/transport-interop.exe").Path
Push-Location backend
node --test tests/client-transport.test.mjs
Pop-Location
```

HTTP 拦截器测试为 `BackendTransportInterceptorTest`，覆盖加密包装、业务错误恢复、公钥缓存、切换后端、第三方请求和重定向拒绝。

HTTPS 继续承担服务端身份验证。公钥目前没有额外的固定指纹；修改系统信任库或控制应用进程的一方仍可能获取业务明文。应用层加密不替代账户鉴权。
