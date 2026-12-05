# Lychee VPN 对象存储部署

此目录提供 APK 分发和订阅文件上传的部署示例。TypeScript 后端与管理接口见[后端说明](../backend/README.md)。

GitHub Actions 将 Release 中的 `lychee-vpn.apk` 和 SHA-256 校验文件同步到 Cloudflare R2，并继续更新历史 `lizhi.apk` 与 `Chimera.apk` 下载别名。管理后台可以在「客户端配置」的「更新管理」中填写 R2 下载地址。参见 [Cloudflare R2 部署说明](Cloudflare%20R2部署/README.md)。

订阅节点文件可以使用 R2 或七牛云上传。填写脚本顶部的存储桶、凭证、来源与加密配置后运行对应脚本。 [R2 上传脚本](Cloudflare%20R2部署/upload_r2.sh) · [七牛云上传脚本](七牛云部署/upload_qiniu.sh)
