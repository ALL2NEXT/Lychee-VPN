package io.github.all2next.vpn.modules.subscription.importer

import io.github.all2next.vpn.shared.model.protocol.*
import com.google.gson.Gson
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

/** 提取 YAML 节点，与原生 JSON 共用结构化字段映射。 */
internal object ClashYamlParser {
    private val proxiesMarker = Regex("(?m)^\\s*proxies\\s*:")

    /** 非 YAML 返回 null；格式匹配时只提取节点，丢弃其余配置。 */
    fun inputs(content: String, unsupported: (String) -> Unit = {}): List<ProtocolInput>? {
        if (!proxiesMarker.containsMatchIn(content) &&
            !SubscriptionTextNormalizer.isYamlContent(content)
        ) return null

        return runCatching {
            val loaderOptions = LoaderOptions().apply {
                maxAliasesForCollections = 100
                codePointLimit = 4 * 1024 * 1024
            }
            val loaded = Yaml(SafeConstructor(loaderOptions)).load<Any?>(content)
            if (loaded is List<*>) {
                return@runCatching loaded.mapNotNull { entry ->
                    entry.asStringMap()?.let { StructuredInput.read(it) }
                }
            }
            val root = loaded.asStringMap() ?: return@runCatching emptyList()
            if (!root.containsKey("proxies")) {
                if (root.containsKey("server") && root.containsKey("port") && root.containsKey("type")) {
                    return@runCatching listOfNotNull(StructuredInput.read(root))
                }
                // YAML 表示的原生出站配置由 JSON 适配器读取；编码器不反向依赖解析器。
                if (root.containsKey("outbounds") || root.containsKey("type") || root.containsKey("protocol")) {
                    return@runCatching JsonSubscriptionParser.inputs(Gson().toJson(root), unsupported).orEmpty()
                }
                return@runCatching emptyList()
            }
            val globalFingerprint = root.value("global-client-fingerprint").scalarText()
            val proxies = root.value("proxies") as? List<*> ?: emptyList<Any?>()
            proxies.mapNotNull { it.asStringMap() }.mapNotNull { proxy ->
                if (proxy.value("dialer-proxy") != null || proxy.value("detour") != null) {
                    unsupported("dialer-proxy")
                    null
                } else runCatching { StructuredInput.read(proxy, globalFingerprint) }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun Any?.asStringMap(): Map<String, Any?>? = (this as? Map<*, *>)
        ?.entries?.associate { it.key.toString() to it.value }

    private fun Map<String, Any?>.value(key: String): Any? =
        entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    private fun Any?.scalarText(): String? = when (this) {
        null -> null
        is String -> trim().takeIf(String::isNotEmpty)
        is Number, is Boolean -> toString()
        else -> null
    }
}
