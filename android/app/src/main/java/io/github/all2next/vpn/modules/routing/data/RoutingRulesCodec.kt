package io.github.all2next.vpn.modules.routing.data

import io.github.all2next.vpn.shared.model.RoutingRule
import io.github.all2next.vpn.shared.model.RoutingRuleAction
import io.github.all2next.vpn.shared.model.decodeRoutingRuleValues

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class RoutingPreset(val assetName: String, val title: String) {
    CHINA_WHITELIST("china-whitelist.json", "中国白名单"),
    CHINA_BLACKLIST("china-blacklist.json", "中国黑名单"),
    IRAN_WHITELIST("iran-whitelist.json", "伊朗白名单"),
    RUSSIA_WHITELIST("russia-whitelist.json", "俄罗斯白名单")
}

/** v2rayNG 路由规则 JSON 编解码，保证剪贴板和二维码数据可以互通。 */
object RoutingRulesCodec {
    fun decode(json: String, allowEmpty: Boolean = false): List<RoutingRule> {
        val array = runCatching { JSONArray(json) }
            .getOrElse { throw IllegalArgumentException("路由规则 JSON 格式错误") }
        val rules = buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                if (item.optString("type") in setOf("DOMESTIC_DOMAIN", "DOMESTIC_IP") ||
                    item.optString("id") in setOf("builtin_smart_domestic_domain", "builtin_smart_domestic_ip")) continue
                add(decodeRule(item))
            }
        }
        if (rules.isEmpty() && (!allowEmpty || array.length() > 0)) throw IllegalArgumentException("没有找到有效的路由规则")
        return rules
    }

    fun encode(rules: List<RoutingRule>): String = JSONArray().apply {
        rules.forEach { rule ->
            put(JSONObject().apply {
                put("id", rule.id)
                put("remarks", rule.name)
                put("outboundTag", rule.outboundTag)
                if (rule.domains.isNotEmpty()) put("domain", JSONArray().apply { rule.domains.forEach(::put) })
                if (rule.ips.isNotEmpty()) put("ip", JSONArray().apply { rule.ips.forEach(::put) })
                if (rule.processes.isNotEmpty()) put("process", JSONArray().apply { rule.processes.forEach(::put) })
                if (rule.ports.isNotBlank()) put("port", rule.ports)
                if (rule.network.isNotBlank()) put("network", rule.network)
                if (rule.protocols.isNotEmpty()) put("protocol", JSONArray().apply { rule.protocols.forEach(::put) })
                put("enabled", rule.enabled)
                put("locked", rule.locked)
            })
        }
    }.toString()

    private fun decodeRule(item: JSONObject): RoutingRule {
        fun readList(arrayKey: String, stringKey: String = arrayKey): List<String> {
            // v2rayNG 使用单数键保存数组，并兼容历史上被再次序列化的数组字符串。
            val array = item.optJSONArray(arrayKey)
                ?: if (stringKey != arrayKey) item.optJSONArray(stringKey) else null
            if (array != null) {
                return buildList {
                    for (index in 0 until array.length()) {
                        addAll(decodeRoutingRuleValues(array.optString(index)))
                    }
                }.distinct()
            }
            val text = item.optString(arrayKey).takeUnless { it.isBlank() || it == "null" }
                ?: item.optString(stringKey).takeUnless { it == "null" }.orEmpty()
            return decodeRoutingRuleValues(text)
        }

        val rawType = item.optString("type")
        val rawAction = item.optString("action")
        val outboundTag = item.optString("outboundTag")
            .takeUnless { it.isBlank() || it == "null" }
            ?: runCatching { RoutingRuleAction.valueOf(rawAction).configTag }
                .getOrDefault(RoutingRuleAction.PROXY.configTag)
        val action = runCatching { RoutingRuleAction.valueOf(rawAction) }
            .getOrElse { RoutingRuleAction.fromOutboundTag(outboundTag) }
        val domains = readList("domains", "domain")
        val ips = readList("ips", "ip")
        val legacyValues = readList("values")
        val resolvedDomains = domains.ifEmpty {
            if (rawType == "CUSTOM_DOMAIN") legacyValues else emptyList()
        }
        val resolvedIps = ips.ifEmpty {
            if (rawType == "CUSTOM_IP") legacyValues else emptyList()
        }
        val name = item.optString("name")
            .takeUnless { it.isBlank() || it == "null" }
            ?: item.optString("remarks").takeUnless { it.isBlank() || it == "null" }
            ?: "导入规则"
        val id = item.optString("id")
            .takeUnless { it.isBlank() || it == "null" }
            ?: UUID.randomUUID().toString()

        return RoutingRule(
            id = id,
            name = name,
            action = action,
            outboundTag = outboundTag,
            enabled = item.optBoolean("enabled", true),
            locked = item.optBoolean("locked", false),
            domains = resolvedDomains,
            ips = resolvedIps,
            ports = item.optString("ports")
                .takeUnless { it == "null" || it.isBlank() }
                ?: item.optString("port").takeUnless { it == "null" }.orEmpty(),
            network = item.optString("network").takeUnless { it == "null" }.orEmpty(),
            protocols = readList("protocols", "protocol"),
            processes = readList("processes", "process")
        )
    }
}
