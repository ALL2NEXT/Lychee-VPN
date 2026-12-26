package io.github.all2next.vpn.modules.subscription.importer

import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.modules.subscription.ParsedSubscription
import io.github.all2next.vpn.modules.subscription.SubscriptionParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal class SubscriptionImportService(
    private val subscriptionParser: SubscriptionParser = SubscriptionParser()
) {
    suspend fun parseLocalNodes(value: String): List<Node> = withContext(Dispatchers.Default) {
        val content = when (val input = SubscriptionInputDetector.detect(value, localNodes = true)) {
            is SubscriptionImportInput.FullContent -> input.content
            is SubscriptionImportInput.MixedSubscription -> input.content
            else -> return@withContext emptyList()
        }
        SubscriptionConverter.nodes(content)
    }

    // 旧版编辑可在同一组保存多个地址。全部成功后才允许替换这一个组。
    suspend fun download(
        urls: List<String>,
        userAgentMode: PersonalSourceUserAgentMode,
        customUserAgent: String?,
        deduplicate: Boolean
    ): Result<ParsedSubscription> = coroutineScope {
        val results = urls.map { url ->
            async(Dispatchers.IO) {
                subscriptionParser.fetchAndParseWithMetadata(
                    url = url,
                    userAgentMode = userAgentMode,
                    customUserAgent = customUserAgent,
                    deduplicate = deduplicate
                )
            }
        }.awaitAll()
        results.firstNotNullOfOrNull { it.exceptionOrNull() }?.let {
            return@coroutineScope Result.failure(it)
        }
        val parts = results.map { it.getOrThrow() }
        Result.success(parts.singleOrNull() ?: ParsedSubscription(parts.flatMap { it.nodes }))
    }

    internal suspend fun parseSingleNode(rawLink: String): Node? = withContext(Dispatchers.Default) {
        subscriptionParser.parseSubscription(rawLink).singleOrNull()
    }
}
