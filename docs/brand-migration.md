# Lychee VPN 品牌迁移与兼容

本仓库新品牌为 Lychee VPN，英文品牌变量为 Lychee，Android 显示名为 Lychee VPN，后台显示名为 Lychee Admin，后端服务目标名为 `lychee-server`，Release APK 名为 `lychee-vpn.apk`。Android 品牌配置只维护在 `android/branding.properties`。`applicationId` 保持 `io.github.all2next.vpn`。

客户端访问官方后端时使用 `brandName` 作为 HTTP User-Agent，即 `Lychee`。机场订阅请求与该变量隔离：自动识别列表及顺序保持原样；未设置 UA 模式时使用现有兼容列表中的 `v2rayN/7.8.2`；自定义模式继续逐字发送用户填写的 UA。

## Android 本地数据

- 数据库新文件为 `lychee_vpn.db`。升级时按启动时唯一存在的来源文件迁移 `vpn.db` 或 `firefly_vpn.db`，并一并移动 WAL、SHM 和 journal 文件。目标与来源同时存在，或多个来源并存时，启动会停止并保留全部文件，避免误选或覆盖；修复冲突后可以重试。
- SQLCipher 数据库密钥继续使用原封装 passphrase。旧 Keystore 别名解封成功后，用新 `lychee_sqlcipher_wrap_key_v1` 重新封装，验证新密文可解封后才提交偏好值。旧别名暂时保留以支持恢复；任何解封失败均保留数据库与密钥，不生成替代 passphrase。
- `lychee_app_config` 从历史配置文件复制全部已知类型的值，目标同名项优先。迁移完成标记可阻止已删除的旧值在后续启动时复活。提交失败时继续读取旧文件，下次启动重试；用户自定义后端地址不改。已知旧默认地址会迁移到当前应用配置中的默认地址。
- 设备 ID 的哈希命名空间保持不变。更改它会让服务端把已登录设备识别为新设备，因此这项标识不随品牌改名。
- `applicationId` 与 `keystore.properties` 的显式签名文件优先级保持不变。旧签名文件名仍列入 Gradle 兼容候选，构建不会生成新证书。`*.jks`、`*.keystore` 和 `keystore.properties` 继续被 Git 忽略。

## 后端存储与浏览器设置

新状态键为 `lychee:state:v1`。读取会同时检查新键和历史状态键，按 `updatedAt` 选较新状态；时间相同时优先新键。迁移先重新读取再写新键，失败时不删除旧数据。成功后新请求只写新键，旧快照保留作人工回滚来源。写入在 Worker 实例内串行，并拒绝时间戳落后的慢请求；同一秒内的顺序写入会递增毫秒。Cloudflare KV 没有跨 Worker 实例的比较交换操作，因此应用层不能保证两个仍在运行的 Worker 同时写入时绝不发生覆盖。严格切换前应先停止旧 Worker 的写入，或安排短暂写入维护窗口；随后比对新旧键的 `updatedAt` 和业务配置。发现冲突时保留较新快照并人工恢复，确认稳定前不删除旧键。

订阅缓存和托管正文的新键分别使用 `lychee:subscription-cache:v1:`、`lychee:subscription-content:v1:`。旧缓存值迁移成功后保留来源，写入新缓存失败时可重试。D1 中引用旧正文键的行只有在仍指向旧键时才更新，避免覆盖并发修改；旧对象不自动删除。系统日志设置读取新键优先，在缺少新值时迁移旧值并只写新键。

Lychee Admin 的自动刷新、自动保存和用户列表列配置使用 `lychee.admin.*` 键。首次读取会将原浏览器本地值复制到新键，迁移失败时继续读旧值；完成标记防止用户删除新值后旧设置复活。新设置只写新键，历史值暂留供回滚。

## 加密传输协议

新客户端使用 `application/vnd.lychee.encrypted`、`lychee-transport-v1` 请求/响应 AAD 和 `LYM1` / `LYR1` 报文标识。后端同时接受旧客户端的 `application/vnd.chimera.encrypted`、旧 AAD 与 `CHM1` / `CHR1`，并按收到的协议返回响应。RSA-OAEP、AES-256-GCM、认证头、重放检测和密钥参数不变，没有明文降级。

发布顺序是先部署同时支持两套协议的后端，再发布 Lychee 客户端。只有确认仍受支持的旧客户端不再发起旧协议请求后，才可讨论移除旧协议配置。

## Cloudflare、对象存储与 Linux 部署

Wrangler 文件已记录目标名：`lychee-server`、`lychee-server-tiered`、`lychee-tiered-users` 和 `lychee-tiered-subscriptions`。KV 和 D1 绑定 ID 保持现值。改动仅更新本地配置，不创建资源、不部署。线上切换需人工按以下顺序完成：

1. 备份绑定的 KV、用户 D1、订阅 D1 和 R2 对象，并保存当前 Worker 路由、Secret 名称、资源 ID 和检查和。
2. 在 Cloudflare 控制台核实资源是否支持原位改名。只原位改名并保留原 ID；如果 Worker 改名会建立新 Worker，则暂停该项，先获批正式切换方案，不自动复制生产资源。
3. 更新 Wrangler 中的显示名，仍引用原 KV/D1 ID；核对 D1 迁移状态、Worker 路由、Cron、Secrets 和管理入口后再安排部署。
4. 对 R2 当前 bucket 做对象清单与 SHA-256 核对，再复制到目标 `lychee-download` bucket。只有当前 Tag 与 `android/version.properties` 一致的 Release 才可更新 `latest/`。
5. 在预发布环境验证状态、订阅正文、缓存和账户访问后，安排生产切换及回滚窗口。不要把 DNS、证书、官方后端地址或管理域名改名当作本次代码迁移的一部分。

R2 发布同步继续接受旧 Release 附件 `lizhi.apk`、`Chimera.apk`，标准附件为 `lychee-vpn.apk`。当前版本 Release 可同步更新 `latest/lychee-vpn.apk` 和已使用的旧 `latest/` 文件名；历史 Tag 只写版本目录。七牛云脚本继续通过用户填写的 bucket、凭证和远端 key 工作，不携带密钥或自动切换线上 bucket。

Linux 新安装使用 `lychee-server.service` 和 `/opt/lychee-server`、`/etc/lychee-server`、`/var/lib/lychee-server`。已有实例迁移时先停止旧服务并备份 SQLite 文件，再复制用户库、订阅库、配置库，保持 `LINUX_DATA_DIR` 指向数据副本并核对所有权与完整性，最后切换 systemd 单元；验证后才移除旧目录。仓库没有自动执行此迁移。

GitHub 仓库建议名称为 `lychee-vpn-android`。本次不改远端仓库名、Git 历史、线上域名、Cloudflare/R2/七牛云资源、Secrets 或运行中的后端。

## 保留的历史标识

旧名称只保留在兼容所需的 Android 数据迁移常量、账号设备 ID 派生规则、Gradle 旧签名/安全属性读取回退、后端 KV 键迁移、旧传输协议配置、浏览器存储迁移、Release 旧附件别名和对应测试中。`backend/wrangler.tiered.jsonc`、历史部署记录以及上游子模块中的名字是当前资源身份或真实历史信息，不能仅为搜索零命中而改写。
