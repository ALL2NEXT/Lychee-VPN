# 首页 IP 网络归属

节点先匹配名称，再查本地 geoip.dat，仍缺地区时查询 [ipwho.is](https://ipwhois.io/documentation)。首页原始 IP 仅允许本地归属查询。如果入口或出口也是这个地址，沿用相同限制。入口和出口仅通过 ipwho.is 补充本地缺失的地区和网络归属，只接受与目标 IP 相同的成功响应。原始 IP 探测本身仍使用既有探测路径。

## 数据和授权

[DB-IP IP to ASN Lite](https://db-ip.com/db/download/ip-to-asn-lite) 月度快照依据 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) 分发，已在详情和 assets/licenses/network-asn.txt 署名。将 CSV 转为按地址排序的二进制索引并去重组织字典。未选用 GeoLite2-ASN，原因是 [GeoLite EULA](https://www.maxmind.com/en/geolite/eula) 有再分发及新版可用后清理旧库的要求，离线安装无法保证及时更新。无需 MMDB 阅读器依赖。

| 输入 | SHA-256 |
| --- | --- |
| [DB-IP 2026-12 CSV.gz](https://download.db-ip.com/free/dbip-asn-lite-2026-12.csv.gz) | a376057e9bccfdce28dc9e64e9912a5a12d0bc56ef1989eddcbcb9056b940be1 |
| [Google 2026-12-14 仅 Google Cloud](https://www.gstatic.com/ipranges/cloud.json) | cd66af0178f89dc1c1473d79a62998ca80ed5a7998ff131faf198715d7fc8e85 |
| [Microsoft 2026-12-07 仅 AzureCloud](https://download.microsoft.com/download/7/1/d/71d86715-5596-4529-9b13-da13a5de5b63/ServiceTags_Public_20261207.json) | 5441cba8d2c6f5b6cfb8f41e76e0190c09d9dba39c89a8daf0ea9d6cb160cfe1 |

NetworkBrands.kt 内各编号可按上述 DB-IP CSV 第三列查第四列组织名。品牌是显示简称，组织字段独立保留。例如 AS4134 对应 Chinanet、AS4837 对应 CHINA UNICOM China169 Backbone、AS9808 对应 China Mobile Communications Group Co., Ltd。AS16509、AS14618 对应 Amazon.com, Inc.，按 AWS 展示。仅在网段证据一致时将 Google 或 Microsoft 细分到 Google Cloud 或 Azure。组织别名只做忽略大小写的全名匹配。新增映射时核对当前 CSV 和运营方公开信息，禁止按名称片段、国家或路由猜测。

CDN 证据只来自 src/main/resources/cdn-ip-ranges.json 内记录的 ProjectDiscovery 和 Cloudflare 网段，仍按最长前缀查询。云网段和 CDN 可以同时命中。网段命中不能说明某次连接实际使用了该服务。

## 更新

在 android 目录运行 Python 3。先从发布者下载上述三种文件，核实官方校验值、月份和 [Azure 发布文件](https://www.microsoft.com/en-us/download/details.aspx?id=56519) 的日期。Google 使用滚动地址，后续下载可能已改变，需更新上表及随包声明。第二个参数为解压后 CSV 的 SHA-1。

```powershell
python scripts/build-network-asn.py 2026-12 a3c2ba998d20b803bdf49303ee37f67fd4220e84 dbip-asn-lite-2026-12.csv.gz cloud.json ServiceTags_Public_20261207.json
.\gradlew.bat :architectureCheck :architectureCheckTest :app:check :app:assembleDebug
```

当前 network-asn.gzip 的 SHA-256 为 71da9c3be3425d4b28b74a6565d60d3c877084f46eaf36187ef647da6793f62c。ASN1 文件采用大端格式，前 32 字节为剩余内容的 SHA-256，随后为格式标记、年月、四张表的条数、ASN 和云网段各自的 IPv4 与 IPv6 区间表以及组织字典。校验和用于检测损坏，可信来源依赖 APK 签名。

随客户端升级更新，无后台数据库下载。首次查询在 IO 线程解压到应用私有 noBackupFilesDir，校验后替换，进程内复用只读映射。更新失败时保留可验证的旧版，缺库时继续已有地区与 CDN 查询。新快照需复核数据来源、映射和测试样本。
