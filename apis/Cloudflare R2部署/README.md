# Cloudflare R2 的 APK 同步与下载

[同步工作流](../../.github/workflows/sync-apk-to-r2.yml) 从已有 GitHub Release 下载 APK，在 R2 保存版本对象和校验文件。构建 APK、发布 Release、同步对象和修改后台更新配置分别进行。发布边界见[版本管理](../../docs/version-management.md)。

## 发布前核对

- 按 [Android 构建说明](../../android/README.md#常用命令)生成正式 APK。核对包名、签名、版本号和单调递增的版本代码。
- 工作流检出仓库**默认分支**。附件名从 [branding.properties](../../android/branding.properties) 的 `releaseApkName` 读取，当前版本从 [version.properties](../../android/version.properties) 的 `VERSION_NAME` 读取。手动同步历史 Release 时也使用这两个文件。
- 版本号必须是三段式数字，Tag 为 `vMAJOR.MINOR.PATCH`。在取得发布授权后，将名称完全匹配的 APK 作为对应 Release 的附件。不得覆盖历史附件。

## 工作流配置

在仓库的 Actions Secrets 中核对以下值。继续使用既有存储桶和公开域名，文中的 `download.example.com` 仅为示例。

| Secret | 工作流用途 |
| --- | --- |
| `R2_ACCOUNT_ID` | 组成 `https://<ACCOUNT_ID>.r2.cloudflarestorage.com` |
| `R2_BUCKET` | 指定正式对象所在的存储桶 |
| `R2_ACCESS_KEY_ID`、`R2_SECRET_ACCESS_KEY` | 为工作流中的 AWS CLI 提供 R2 访问凭证 |
| `R2_PUBLIC_BASE` | 可选，用于在任务输出中打印下载地址，例如 `https://download.example.com` |

`R2_PUBLIC_BASE` 只影响工作流输出。后端托管模式另有 `R2_PUBLIC_BASE_URL` 和存储配置，见[后台存储手册](../../backend/docs/storage.md#apk-资源来源与安装包管理)。

## 同步规则

Release 的 `published`、`edited` 事件会触发工作流。已授权的手动同步使用 `workflow_dispatch` 并填写现有 Release 的完整 `tag`。

| 情况 | 版本目录 | `latest/` |
| --- | --- | --- |
| Tag 等于默认分支的 `v<VERSION_NAME>` | 同步 APK 和校验文件 | 比较已有校验值，内容变化时更新 |
| 其他有效版本 Tag | 只同步该版本的 APK 和校验文件 | 保持不变 |
| 版本格式错误、附件缺失或版本对象内容冲突 | 停止并报告错误 | 不更新 |

工作流在下载后生成 `<releaseApkName>.sha256`。版本对象使用条件写入。已有对象与本地文件的 SHA-256 一致时可重复同步，内容不同则停止。APK 和校验文件分别写入，重试前应核对两者。

## 下载地址与后台配置

以 `v1.0.0` 和 `lychee-vpn.apk` 为例，公开域名下的地址如下。

```text
https://download.example.com/v1.0.0/lychee-vpn.apk
https://download.example.com/v1.0.0/lychee-vpn.apk.sha256
https://download.example.com/latest/lychee-vpn.apk
https://download.example.com/latest/lychee-vpn.apk.sha256
```

版本目录适合固定到具体版本。使用固定地址时，核对 `latest/` 的缓存策略及实际返回的校验文件，避免客户端拿到旧包。

在 Lychee Admin 打开“客户端管理 → 版本更新”。

- **远程链接**填写对应的应用版本和源文件 URL。保存会立即发布，操作前核对地址实际返回的 APK。
- **Cloudflare R2**从托管清单选择版本化对象，执行后台校验后再显式发布。清单不列出 `latest/`。工作流生成的 `.sha256` 只提供文件摘要，后台仍需核验 APK 身份、版本和签名。

完成授权发布后，核对 `/api/app/update` 返回的 `latestAppVersion` 和 `appDownloadUrl`。工作流本身不会修改这两个字段。

## 常见问题

| 现象 | 优先检查 |
| --- | --- |
| 找不到 Release 附件 | Tag 是否完整，附件名是否与默认分支的 `releaseApkName` 相同 |
| 版本目录有文件，固定地址未更新 | 比对 Tag 和默认分支版本，再核对公开域名的缓存 |
| 任务未打印下载地址 | 检查可选的 `R2_PUBLIC_BASE` 和上传步骤的结果 |
| 后台显示待校验 | 在托管清单核对具体版本并执行校验，不要重新覆盖对象 |

订阅文件的 `apis/nodes` 使用[单独的上传脚本](../README.md#订阅脚本)。
