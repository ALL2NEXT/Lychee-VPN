# 首页解锁测试品牌图标

首页解锁结果和“设置 → 节点测试设置 → 解锁测试”共用本地 Android 图标。支持的服务以 [UnlockTestCatalog](../app/src/main/java/io/github/all2next/vpn/shared/model/UnlockTestCatalog.kt) 为准，[UnlockTestIcons](../app/src/main/java/io/github/all2next/vpn/modules/node/api/ui/UnlockTestIcons.kt) 将服务 ID 映射到 drawable。Sora 和 ChatGPT 共用同一资源，未匹配的 ID 使用通用钥匙图标。

以下是已有的图标来源记录。新增服务时一并核对目录、图标映射和素材来源。

Simple Icons 矢量资源固定取自仓库提交 `9f1c11219a45e1440271e98a143490594a4aba6d`：

- Google、Anthropic、Google Gemini、Netflix、HBO Max、YouTube、TikTok、Spotify、Wikipedia：<https://github.com/simple-icons/simple-icons/tree/9f1c11219a45e1440271e98a143490594a4aba6d/icons>
- ChatGPT：OpenAI 官方品牌包 <https://cdn.openai.com/brand/OpenAI-Logos-2025.zip>，使用其中的黑色单色 Blossom 标志；官方指南 <https://openai.com/brand/>。
- Disney+：Disney+ Press 官方 Logo 素材 <https://press.disneyplus.com/about/logos>。
- Prime Video：Amazon Press Center 的 Prime Video 标志 <https://press.aboutamazon.com/logos?p=3>。

Simple Icons 项目采用 CC0-1.0，但其免责声明说明单个品牌图标可能有各自的许可和商标要求；品牌标志仍归相应权利人所有。使用时应遵循各品牌的指南。
