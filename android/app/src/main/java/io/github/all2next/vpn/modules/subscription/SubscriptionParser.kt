package io.github.all2next.vpn.modules.subscription

import io.github.all2next.vpn.modules.subscription.importer.LocalSubscriptionContent
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionTextNormalizer
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionConverter

import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.all2next.vpn.shared.model.Node
import java.net.URLDecoder
import kotlinx.coroutines.withTimeout
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import io.github.all2next.vpn.shared.model.BackendSessionRef
import io.github.all2next.vpn.modules.security.api.OfficialSecurityAssessment
import io.github.all2next.vpn.modules.security.api.OfficialSourceAccessDeniedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** 第三方机场订阅专用 UA，不能与项目客户端的品牌 UA 共用。 */
internal object ThirdPartySubscriptionUserAgents {
    private const val DEFAULT_USER_AGENT = "v2rayN/7.8.2"

    val automatic = listOf(
        "NekoBox/Android/1.4.2 (Prefer ClashMeta Format)",
        "sing-box/1.15.0",
        "Singbox/1.14",
        "clash-meta",
        DEFAULT_USER_AGENT,
        "Throne/1.0.0",
        "sing-box/1.14.0"
    )

    fun forMode(mode: PersonalSourceUserAgentMode, custom: String?): List<String> = when (mode) {
        PersonalSourceUserAgentMode.AUTO -> automatic
        PersonalSourceUserAgentMode.CUSTOM -> listOfNotNull(custom?.trim()?.takeIf(String::isNotBlank))
    }
}

/**
 * 本地配置和远程响应共享结构化节点导入。
 */
class SubscriptionParser internal constructor(
    private val subscriptionApi: (SubscriptionRequestDestination) -> SubscriptionApi
) {
    constructor() : this({ destination ->
        when (destination) {
            SubscriptionRequestDestination.OFFICIAL_BACKEND -> NetworkClient.service(SubscriptionApi::class.java)
            SubscriptionRequestDestination.THIRD_PARTY -> NetworkClient.externalService(SubscriptionApi::class.java)
        }
    })

    
    private val gson = Gson()
    private val tag = "SubscriptionParser"

    suspend fun fetchAndParse(
        url: String,
        timeoutMs: Long = 25000L
    ): Result<List<Node>> = fetchAndParseWithMetadata(
        url = url,
        timeoutMs = timeoutMs,
        userAgentMode = PersonalSourceUserAgentMode.AUTO,
        requestDestination = SubscriptionRequestDestination.THIRD_PARTY
    )
        .map(ParsedSubscription::nodes)

    internal suspend fun fetchAndParseForDestination(
        url: String,
        requestDestination: SubscriptionRequestDestination,
        timeoutMs: Long = 25000L,
        userAgentMode: PersonalSourceUserAgentMode = PersonalSourceUserAgentMode.AUTO,
        customUserAgent: String? = null,
        session: BackendSessionRef? = null,
        officialSecurityAssessment: OfficialSecurityAssessment? = null
    ): Result<List<Node>> = fetchAndParseWithMetadata(
        url = url,
        timeoutMs = timeoutMs,
        userAgentMode = userAgentMode,
        customUserAgent = customUserAgent,
        requestDestination = requestDestination,
        session = session,
        officialSecurityAssessment = officialSecurityAssessment
    ).map(ParsedSubscription::nodes)

    internal suspend fun fetchAndParseWithMetadata(
        url: String,
        timeoutMs: Long = 25000L,
        userAgentMode: PersonalSourceUserAgentMode = PersonalSourceUserAgentMode.AUTO,
        customUserAgent: String? = null,
        requestDestination: SubscriptionRequestDestination = SubscriptionRequestDestination.THIRD_PARTY,
        session: BackendSessionRef? = null,
        officialSecurityAssessment: OfficialSecurityAssessment? = null,
        deduplicate: Boolean = true
    ): Result<ParsedSubscription> {
        val userAgents = when (requestDestination) {
            SubscriptionRequestDestination.OFFICIAL_BACKEND -> listOf(AppConfig.HTTP_USER_AGENT)
            SubscriptionRequestDestination.THIRD_PARTY ->
                ThirdPartySubscriptionUserAgents.forMode(userAgentMode, customUserAgent)
        }
        if (userAgents.isEmpty()) {
            return Result.failure(IllegalArgumentException("固定 User-Agent 不能为空"))
        }
        if (requestDestination == SubscriptionRequestDestination.OFFICIAL_BACKEND && officialSecurityAssessment == null) {
            return Result.failure(IllegalStateException("official_security_assessment_missing"))
        }

        var lastFailure: Throwable? = null
        for (userAgent in userAgents) {
            try {
                val response = withTimeout(timeoutMs.coerceIn(5000L, 60000L)) {
                    val protectedSession = session.takeIf { requestDestination == SubscriptionRequestDestination.OFFICIAL_BACKEND }
                    subscriptionApi(requestDestination).getSubscription(
                        url,
                        userAgent,
                        protectedSession,
                        officialSecurityAssessment?.status,
                        officialSecurityAssessment?.let { gson.toJson(it.codes) },
                    )
                }
                if (!response.isSuccessful) {
                    val errorText = response.errorBody()?.use { it.string() }.orEmpty()
                    val errorObject = runCatching { JsonParser.parseString(errorText).asJsonObject }.getOrNull()
                    val errorCode = errorObject?.get("error")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    if (errorCode in setOf("security_environment_blocked", "security_check_required", "device_banned")) {
                        val message = errorObject?.get("message")?.takeIf { it.isJsonPrimitive }?.asString
                            ?: "检测到设备环境异常，官方订阅获取已被安全策略拦截。"
                        throw OfficialSourceAccessDeniedException(errorCode, message)
                    }
                    throw IllegalStateException("订阅请求返回 HTTP ${response.code()}")
                }
                val raw = withContext(Dispatchers.IO) {
                    response.body()?.use { body ->
                        val source = body.source()
                        if (source.request(2) && source.peek().readShort().toInt() == 0x1f8b) {
                            SubscriptionTextNormalizer.inflate(source.inputStream()).toString(Charsets.UTF_8)
                        } else body.string()
                    }
                        ?: throw IllegalStateException("订阅接口返回空内容")
                }
                val report = withContext(Dispatchers.Default) {
                    SubscriptionConverter.read(LocalSubscriptionContent(SubscriptionTextNormalizer.fragments(raw)), deduplicate)
                }
                if (report.nodes.isEmpty()) {
                    throw IllegalStateException("订阅内容未解析到可用节点 " + report.issues.firstOrNull()?.code.orEmpty())
                }
                val userInfo = SubscriptionUserInfo.parse(
                    response.headers()[SUBSCRIPTION_USERINFO_HEADER]
                )
                val name = parseSubscriptionName(
                    response.headers()["Profile-Title"],
                    response.headers()["Subscription-Name"],
                    response.headers()["Content-Disposition"]
                )
                return Result.success(ParsedSubscription(report.nodes, userInfo, name, report.issues))
            } catch (error: CancellationException) {
                if (error !is TimeoutCancellationException || !currentCoroutineContext().isActive) {
                    throw error
                }
                lastFailure = error
            } catch (error: Exception) {
                lastFailure = error
            }

            if (
                requestDestination == SubscriptionRequestDestination.OFFICIAL_BACKEND ||
                userAgentMode == PersonalSourceUserAgentMode.CUSTOM
            ) {
                break
            }
        }

        val error = lastFailure ?: IllegalStateException("订阅请求失败")
        Log.e(tag, "Subscription fetch failed: " + error.javaClass.simpleName)
        return Result.failure(error)
    }

    /**
     * 解析订阅内容
     */
    fun parseSubscription(content: String): List<Node> =
        parseSubscription(LocalSubscriptionContent(SubscriptionTextNormalizer.fragments(content)))

    internal fun parseSubscription(content: LocalSubscriptionContent): List<Node> = SubscriptionConverter.nodes(content)

    fun parseNodeLink(link: String): Node? = SubscriptionConverter.uri(link)?.let(SubscriptionConverter::node)

    private fun parseSubscriptionName(
        profileTitle: String?,
        subscriptionName: String?,
        contentDisposition: String?
    ): String? {
        decodeSubscriptionTitle(profileTitle)
            ?.let { return it }
        decodeSubscriptionTitle(subscriptionName)
            ?.let { return it }

        val extendedFilename = CONTENT_DISPOSITION_EXTENDED_FILENAME.find(contentDisposition.orEmpty())
        val filename = extendedFilename?.groupValues?.getOrNull(1)
            ?: CONTENT_DISPOSITION_FILENAME.find(contentDisposition.orEmpty())?.groupValues?.getOrNull(1)
            ?: return null
        val unquotedFilename = filename.trim().removeSurrounding("\"")
        val decodedFilename = if (extendedFilename != null) {
            runCatching { URLDecoder.decode(unquotedFilename.replace("+", "%2B"), "UTF-8") }
                .getOrNull()
                ?: return null
        } else {
            unquotedFilename
        }
        return decodedFilename.substringAfterLast('/').substringAfterLast('\\')
            .replace(FILENAME_EXTENSION, "")
            .trim()
            .takeIf(String::isNotEmpty)
    }

    private fun decodeSubscriptionTitle(value: String?): String? {
        val title = value?.trim()?.removeSurrounding("\"")?.takeIf(String::isNotEmpty)
            ?: return null
        if (!title.startsWith("base64:", ignoreCase = true)) return title

        val decoded = runCatching {
            String(Base64.decode(title.substringAfter(':').trim(), Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()?.trim()
        return decoded?.takeIf(String::isNotEmpty)
    }

    private companion object {
        private const val SUBSCRIPTION_USERINFO_HEADER = "Subscription-Userinfo"
        val CONTENT_DISPOSITION_EXTENDED_FILENAME =
            Regex("""(?i)(?:^|;)\s*filename\*\s*=\s*UTF-8''([^;]+)""")
        val CONTENT_DISPOSITION_FILENAME =
            Regex("""(?i)(?:^|;)\s*filename\s*=\s*"?([^";]+)"?""")
        val FILENAME_EXTENSION = Regex("""\.(?:yaml|yml|txt|conf)$""", RegexOption.IGNORE_CASE)
    }
}
