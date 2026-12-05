# Lychee VPN Cloudflare R2 部署

客户端正式发布使用三段式数字 SemVer `MAJOR.MINOR.PATCH` 和 `vMAJOR.MINOR.PATCH` Tag。版本与下载同步规则见[版本管理文档](../../docs/version-management.md)。

无论是API文件还是APP文件下载都可以使用Cloudflare R2对象存储！这里用 **自定义域名 `download.example.com`** 做演示，给出**Cloudflare 配置步骤 + 可直接用的 GitHub Actions** （并把下载链接设计成 **稳定的 latest 永久链接**）。

------

> [!CAUTION]
>
> 截止2026年2月12日，按 Cloudflare R2 **官方免费额度**来算，目前**31MB APK** 每月大概能支持的“免费下载次数”主要看 **请求次数（Class B operations）**，不是看流量，因为 **R2 出网（egress）不收费**。
>
> ### R2 免费额度（每月）
>
> - **存储：10GB-month**（31MB 很轻松）
> - **Class B 操作：1000 万次 / 月**（包含 `GetObject/HeadObject` 等读取请求）
> - **Egress：免费**（出网流量不收费）
>
> ### 换算成“下载次数/月”
>
> 一次 APK 下载通常至少触发 **1 次 `GET`**（= 1 次 Class B）。有些客户端下载/浏览器可能会多一个 `HEAD` 或重试（那就算 2 次甚至更多）。
>
> - **最理想（1 次请求/下载）**：`10,000,000 ÷ 1` ≈ **1000 万次下载/月**
> - **更保守（2 次请求/下载）**：`10,000,000 ÷ 2` ≈ **500 万次下载/月**
> - **再保守（3 次请求/下载）**：≈ **333 万次下载/月**
>
> > 注意：31MB 的“流量”本身不是 R2 的瓶颈（因为 egress 免费），真正先到上限的是“每次下载产生的读取请求数”。
>
> ### 超出免费额度会怎样？会不会爆炸扣费？
>
>  超出后是按量计费，R2 的 **Class B** 价格是 **$0.36 / 百万次请求（Standard）**。
>  所以就算你到 2000 万次下载/月（假设 1 请求/次），超出的 1000 万次请求大约也就是 **$3.6/月** 量级（不含存储等极小项）。

------

## 一、Cloudflare R2 + 自定义域名配置（一次性）

### 0) 前提

确保 `example.com` 这个域名已经在 Cloudflare 里（DNS 托管到 Cloudflare）。

> R2 的“自定义域名”能力依赖 Cloudflare 的域名/规则体系。

------

### 1) 创建 R2 Bucket

Cloudflare Dashboard → **R2 Object Storage** → Create bucket
例如新建的 bucket 名为：`lychee-download`。如果线上仍使用旧 bucket，请先按[品牌迁移说明](../../docs/brand-migration.md)复制对象并核对权限；不要直接修改生产密钥变量。

------

### 2) 给 Bucket 绑定自定义域名

进入这个 bucket 的设置页面，找到 **Custom domains**（自定义域名）：

- 添加：`download.example.com`

Cloudflare 会在你的 DNS 里自动生成一个 **R2 只读记录**（通常不用你手动建 CNAME）。

完成后，你的文件就可以用这种形式访问：

- `https://download.example.com/latest/lychee-vpn.apk`
- `https://download.example.com/v1.0.0/lychee-vpn.apk`

------

### 3) 强烈建议：给这个域名开启缓存（否则每次下载都算 R2 请求）

Cloudflare 文档明确提到：默认只缓存部分文件类型，要缓存桶里的所有文件需要设置 **Cache Everything**。

做法（两种任选一种）：

**做法 A：Cache Rules（推荐）**

- Rules → Cache Rules → Create rule
  - When incoming requests match:
    - Hostname equals `download.example.com`
  - Cache eligibility: **Eligible for cache**（或 “Cache everything” 类似选项）
  - 版本目录可使用较长的 Edge TTL，例如 7 天。为 `/latest/*` 设置较短的 TTL，以便及时分发更新。
  - 也可以加 “Tiered Cache/Smart Tiered Cache”（加速回源）

**做法 B：Page Rules（老方式）**

- Rules → Page Rules
  - URL pattern：`https://download.example.com/*`
  - Setting：**Cache Level: Cache Everything**

> 这样大多数下载会命中 Cloudflare 边缘缓存，R2 的 Class B 请求数会大幅下降（更不容易触免费额度上限）。

------

## 二、生成 R2 S3 API 凭证（给 GitHub Actions 用）

Cloudflare R2 → **API / Tokens**（R2 tokens）创建一个 **R2 Access Key**：

你会得到三样东西：

- **Access Key ID**
- **Secret Access Key**（创建时只显示一次，务必保存）
- **Account ID**（仪表盘可见）

并且 S3 endpoint 是：
 `https://<ACCOUNT_ID>.r2.cloudflarestorage.com` 

------

## 三、在 GitHub 仓库里添加 Secrets（必做）

GitHub → Settings → Secrets and variables → Actions → New repository secret

新增这些：

- `R2_ACCOUNT_ID`：你的 Cloudflare Account ID
- `R2_ACCESS_KEY_ID`：R2 Access Key ID，即访问密钥 ID
- `R2_SECRET_ACCESS_KEY`：R2 Secret Access Key，即机密访问密钥
- `R2_BUCKET`：`lychee-download`（新建 bucket 示例；已有线上 bucket 继续保留原值）
- `R2_PUBLIC_BASE`：`https://download.example.com`  你自定义的域名

## 四、同步 GitHub Release

仓库已配置 [GitHub Actions 工作流](../../.github/workflows/sync-apk-to-r2.yml)。附件名读取 [branding.properties](../../android/branding.properties) 的 `releaseApkName`，也可以用 GitHub Actions 仓库变量 `RELEASE_APK_NAME` 覆盖。如需在其他仓库使用，可将[模板](sync-apk-to-r2.yml)保存到该仓库的 `.github/workflows/sync-apk-to-r2.yml` 并设置该变量。

按 [Android 构建说明](../../android/README.md) 生成 Release APK，并以 `lychee-vpn.apk` 为文件名上传到 GitHub Release。发布或编辑 Release 会触发同步。旧 Release 的 `lizhi.apk` 和 `Chimera.apk` 附件仍可作为同步来源。

工作流上传以下对象及各自的 `.sha256` 校验文件。

- `/<tag>/lychee-vpn.apk` 是指定版本的标准下载地址。
- `/latest/lychee-vpn.apk` 是新的固定下载地址。只有 Tag 与当前 `android/version.properties` 版本完全一致的 Release 才能更新 `latest/`。
- 为兼容已配置旧地址的客户端，每次匹配当前版本的 Release 也会更新 `/latest/lizhi.apk` 和 `/latest/Chimera.apk`。历史 Release 只写入版本目录，不会改写任何 `latest/` 对象。

工作流按对象路径比较 SHA-256，重跑时可跳过已同步的文件，也能为旧 Release 补齐版本路径。旧版 Release 的附件仍可作为同步来源，但只写入其版本目录，不会覆盖 `latest/` 地址。

## 五、配置下载地址

将 `https://download.example.com/latest/lychee-vpn.apk` 中的域名替换为自己的下载域名。可在 Lychee Admin 的「客户端配置」→「更新管理」填写该地址。保留的旧文件名别名可继续服务尚未改配置的安装。

## 六、上传其他订阅文件

`backupNodes` 可直接上传到 R2 存储桶的 `apis/`。先填写存储桶、凭证、订阅来源与加密配置，即可用脚本更新 `apis/nodes`。 [R2 上传脚本](upload_r2.sh)
