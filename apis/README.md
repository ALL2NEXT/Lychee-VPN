# Lychee VPN 对象存储

这里维护 APK 分发说明和订阅文件上传示例。两类文件使用不同路径与发布流程。

| 用途 | 对象路径 | 入口 |
| --- | --- | --- |
| 正式 APK 与 SHA-256 校验文件 | `vMAJOR.MINOR.PATCH/<releaseApkName>` 及同名 `.sha256` | [Release 同步工作流](../.github/workflows/sync-apk-to-r2.yml) |
| 当前版本固定下载地址 | `latest/<releaseApkName>` 及同名 `.sha256` | [R2 同步条件](Cloudflare%20R2部署/README.md#同步规则) |
| 订阅节点文件 | 两份脚本默认写入 `apis/nodes` | [R2 脚本](Cloudflare%20R2部署/upload_r2.sh) · [七牛云脚本](七牛云部署/upload_qiniu.sh) |

## 客户端更新

在 Lychee Admin 的“客户端管理 → 版本更新”选择远程链接、Cloudflare R2 或本机文件。保存远程链接配置会立即发布，托管对象需要先通过后台校验再显式发布。可用来源取决于部署方式和已配置的存储。参见[后端下载配置](../backend/README.md#apk-下载配置)。

## 订阅脚本

脚本会下载来源、处理本地文件并向指定对象存储写入。执行前核对目标存储桶、对象键、来源和加密配置，避免覆盖其他用途的对象。凭证只在实际执行环境配置。不要用订阅脚本分发 APK。

构建和测试无需执行上传脚本。涉及发布、上传或更新线上版本时，先确认已获相应授权。
