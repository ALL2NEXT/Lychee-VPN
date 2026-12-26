package io.github.all2next.vpn.modules.subscription.application

import io.github.all2next.vpn.modules.subscription.ParsedSubscription
import io.github.all2next.vpn.modules.subscription.api.GroupSettings
import io.github.all2next.vpn.modules.subscription.data.PersonalSource
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionImportUrl
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupStorageType
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import java.util.UUID

// 旧版无地址的本地组也可能标为 SUBSCRIPTION，保留原始 ID 和存储标记。
internal fun GroupSettings.prepare(id: String, old: PersonalSource?): PersonalSource? {
    if (name.isBlank() || id.isBlank()) return null
    if (old != null && old.subscriptionUrl.isNullOrBlank() != (subscription == null)) return null
    val group = old?.copy(name = name.trim()) ?: PersonalSource(
        id, name.trim(),
        type = if (subscription == null) NodeGroupStorageType.IMPORTED.name else NodeGroupStorageType.SUBSCRIPTION.name,
        createdAt = System.currentTimeMillis()
    )
    val options = subscription ?: return group
    val raw = options.url.trim()
    val url = if (raw == old?.subscriptionUrl) raw else {
        if (raw.any(Char::isWhitespace) || Regex("""[,;，；]https?://""", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
            return null
        }
        SubscriptionImportUrl.detect(raw) ?: return null
    }
    val custom = if (options.userAgentMode == PersonalSourceUserAgentMode.CUSTOM) {
        options.customUserAgent?.trim()?.takeIf { it.isNotEmpty() && it.all { c -> c in ' '..'~' } } ?: return null
    } else null
    return group.copy(subscriptionUrl = url, userAgentMode = options.userAgentMode.name, customUserAgent = custom)
}

internal fun PersonalSource.withMetadata(parsed: ParsedSubscription) = copy(
    subscriptionUploadBytes = parsed.userInfo?.uploadBytes,
    subscriptionDownloadBytes = parsed.userInfo?.downloadBytes,
    subscriptionTotalBytes = parsed.userInfo?.totalBytes,
    subscriptionExpireAt = parsed.userInfo?.expireAtMillis,
    subscriptionUpdatedAt = System.currentTimeMillis()
)

private fun PersonalSource.local(node: Node, index: Int, nodeId: String) = node.copy(
    id = nodeId, source = NodeSource.LOCAL_GROUP, subscriptionSourceId = id,
    subscriptionSourceName = name, sortOrder = index
)

internal fun PersonalSource.appendNodes(existing: List<Node>, incoming: List<Node>, offset: Int): List<Node> {
    require(subscriptionUrl.isNullOrBlank())
    val seen = existing.mapTo(hashSetOf(), Node::getRawLinkPlain)
    return incoming.filter { seen.add(it.getRawLinkPlain()) }.mapIndexed { i, node ->
        local(node, offset + i, id + "_" + UUID.randomUUID())
    }
}

internal fun PersonalSource.refreshNodes(existing: List<Node>, incoming: List<Node>, deduplicate: Boolean): List<Node> {
    require(!subscriptionUrl.isNullOrBlank() && incoming.isNotEmpty())
    // 旧版下载节点使用组 ID + 数字下标，手动追加使用 UUID。保留未知来源的旧记录。
    val prefix = id + "_"
    val (remote, manual) = existing.partition {
        val suffix = it.id.removePrefix(prefix)
        it.id.startsWith(prefix) && (suffix.toIntOrNull() != null || suffix.startsWith("remote_"))
    }
    val previous = remote.groupBy(Node::getRawLinkPlain).mapValues { it.value.iterator() }
    val seen = manual.mapTo(hashSetOf(), Node::getRawLinkPlain)
    val nodes = if (deduplicate) incoming.filter { seen.add(it.getRawLinkPlain()) } else incoming
    val refreshed = nodes.mapIndexed { i, node ->
        val match = previous[node.getRawLinkPlain()]?.takeIf { it.hasNext() }?.next()
        local(match ?: node, i, match?.id ?: prefix + "remote_" + UUID.randomUUID())
    }
    return refreshed + manual.mapIndexed { i, node -> local(node, refreshed.size + i, node.id) }
}
