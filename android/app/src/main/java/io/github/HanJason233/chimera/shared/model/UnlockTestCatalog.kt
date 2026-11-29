package io.github.HanJason233.chimera.shared.model

internal enum class UnlockTestCategory(val title: String) {
    NETWORK("网络安全"),
    AI("AI 服务"),
    STREAMING("流媒体"),
    OTHER("音乐与知识")
}


internal data class UnlockTestDefinition(
    val id: String,
    val name: String,
    val category: UnlockTestCategory,
    val testingDescription: String
)


internal object UnlockTestCatalog {
    val definitions = listOf(
        UnlockTestDefinition("google_cn", "Google 送中检测", UnlockTestCategory.NETWORK, "检测 Google 请求是否被重定向到 google.cn。"),
        UnlockTestDefinition("chatgpt", "ChatGPT / OpenAI", UnlockTestCategory.AI, "使用 OpenAI 地区与代理检测接口判断可用性。"),
        UnlockTestDefinition("copilot", "Microsoft Copilot", UnlockTestCategory.AI, "检测 Copilot 网页端地区可用性。"),
        UnlockTestDefinition("claude", "Claude", UnlockTestCategory.AI, "检测 Claude 登录页的地区限制与风控。"),
        UnlockTestDefinition("gemini", "Google Gemini", UnlockTestCategory.AI, "检测 Gemini 网页端的地区开放状态。"),
        UnlockTestDefinition("llama", "Meta Llama API", UnlockTestCategory.AI, "检测 Llama API 端点是否受地区限制。"),
        UnlockTestDefinition("perplexity", "Perplexity", UnlockTestCategory.AI, "检测 Perplexity API 端点和地区状态。"),
        UnlockTestDefinition("sora", "Sora", UnlockTestCategory.AI, "检测 OpenAI 视频 API 的地区可用性。"),
        UnlockTestDefinition("grok", "Grok", UnlockTestCategory.AI, "检测 xAI 网页端地区可用性。"),
        UnlockTestDefinition("netflix", "Netflix", UnlockTestCategory.STREAMING, "区分完整版权库、仅自制内容和不可用。"),
        UnlockTestDefinition("disney", "Disney+", UnlockTestCategory.STREAMING, "检测 Disney+ 的地区访问限制。"),
        UnlockTestDefinition("bilibili", "哔哩哔哩港澳台", UnlockTestCategory.STREAMING, "通过番剧播放接口检测港澳台内容权限。"),
        UnlockTestDefinition("dazn", "DAZN", UnlockTestCategory.STREAMING, "检测 DAZN 启动接口返回的地区权限。"),
        UnlockTestDefinition("abema", "AbemaTV", UnlockTestCategory.STREAMING, "检测 AbemaTV 日本区服务可访问性。"),
        UnlockTestDefinition("bahamut", "巴哈姆特动画疯", UnlockTestCategory.STREAMING, "通过设备和播放令牌接口检测地区权限。"),
        UnlockTestDefinition("steam", "Steam 商店区", UnlockTestCategory.OTHER, "读取 Steam 商店按出口地区返回的货币。"),
        UnlockTestDefinition("max", "Max (HBO)", UnlockTestCategory.STREAMING, "检测 Max 的地区访问限制。"),
        UnlockTestDefinition("prime", "Prime Video", UnlockTestCategory.STREAMING, "检测 Prime Video 的地区访问限制。"),
        UnlockTestDefinition("youtube", "YouTube Premium", UnlockTestCategory.STREAMING, "检测 Premium 是否开放并识别区域。"),
        UnlockTestDefinition("tiktok", "TikTok", UnlockTestCategory.STREAMING, "检测国际版内容访问与人机风控。"),
        UnlockTestDefinition("spotify", "Spotify", UnlockTestCategory.OTHER, "检测 Spotify 的地区访问限制。"),
        UnlockTestDefinition("wikipedia", "Wikipedia", UnlockTestCategory.OTHER, "检测访问以及匿名编辑限制。")
    )

}
