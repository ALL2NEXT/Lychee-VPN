package io.github.all2next.vpn.shared.model

internal data class UnlockTestDefinition(
    val id: String,
    val name: String,
    val testingDescription: String
)


internal object UnlockTestCatalog {
    val definitions = listOf(
        UnlockTestDefinition("google_cn", "Google 送中检测", "检测 Google 请求是否被重定向到 google.cn。"),
        UnlockTestDefinition("chatgpt", "ChatGPT / OpenAI", "使用 OpenAI 地区与代理检测接口判断可用性。"),
        UnlockTestDefinition("copilot", "Microsoft Copilot", "检测 Copilot 网页端地区可用性。"),
        UnlockTestDefinition("claude", "Claude", "检测 Claude 登录页的地区限制与风控。"),
        UnlockTestDefinition("gemini", "Google Gemini", "检测 Gemini 网页端的地区开放状态。"),
        UnlockTestDefinition("llama", "Meta Llama API", "检测 Llama API 端点是否受地区限制。"),
        UnlockTestDefinition("perplexity", "Perplexity", "检测 Perplexity API 端点和地区状态。"),
        UnlockTestDefinition("sora", "Sora", "检测 OpenAI 视频 API 的地区可用性。"),
        UnlockTestDefinition("grok", "Grok", "检测 xAI 网页端地区可用性。"),
        UnlockTestDefinition("netflix", "Netflix", "区分完整版权库、仅自制内容和不可用。"),
        UnlockTestDefinition("disney", "Disney+", "检测 Disney+ 的地区访问限制。"),
        UnlockTestDefinition("bilibili", "哔哩哔哩港澳台", "通过番剧播放接口检测港澳台内容权限。"),
        UnlockTestDefinition("dazn", "DAZN", "检测 DAZN 启动接口返回的地区权限。"),
        UnlockTestDefinition("abema", "AbemaTV", "检测 AbemaTV 日本区服务可访问性。"),
        UnlockTestDefinition("bahamut", "巴哈姆特动画疯", "通过设备和播放令牌接口检测地区权限。"),
        UnlockTestDefinition("steam", "Steam 商店区", "读取 Steam 商店按出口地区返回的货币。"),
        UnlockTestDefinition("max", "Max (HBO)", "检测 Max 的地区访问限制。"),
        UnlockTestDefinition("prime", "Prime Video", "检测 Prime Video 的地区访问限制。"),
        UnlockTestDefinition("youtube", "YouTube Premium", "检测 Premium 是否开放并识别区域。"),
        UnlockTestDefinition("tiktok", "TikTok", "检测国际版内容访问与人机风控。"),
        UnlockTestDefinition("spotify", "Spotify", "检测 Spotify 的地区访问限制。"),
        UnlockTestDefinition("wikipedia", "Wikipedia", "检测访问以及匿名编辑限制。")
    )

}
