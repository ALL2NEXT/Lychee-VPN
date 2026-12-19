package io.github.all2next.vpn.modules.node.testing.data

import io.github.all2next.vpn.modules.node.api.UnlockTestUiState
import io.github.all2next.vpn.shared.model.UnlockTestCatalog
import io.github.all2next.vpn.modules.node.api.UnlockTestResult
import io.github.all2next.vpn.modules.node.api.UnlockTestState
import org.json.JSONArray
import org.json.JSONObject

/** 负责首页节点测试结果与 Room JSON 字段之间的编解码。 */
internal object HomeTestResultCodec {
    fun encodeUnlockTests(state: UnlockTestUiState): String = JSONObject().apply {
        put("message", state.message)
        put("items", JSONArray().apply {
            state.items.forEach { result ->
                put(JSONObject().apply {
                    put("definitionId", result.definition.id)
                    put("state", result.state.name)
                    put("statusText", result.statusText)
                    put("description", result.description)
                    put("region", result.region)
                    result.delayMs?.let { put("delayMs", it) }
                })
            }
        })
    }.toString()

    fun decodeUnlockTests(json: String): UnlockTestUiState? = runCatching {
        val value = JSONObject(json)
        val definitions = UnlockTestCatalog.definitions.associateBy { it.id }
        val items = value.optJSONArray("items")?.let { storedItems ->
            buildList {
                for (index in 0 until storedItems.length()) {
                    val stored = storedItems.optJSONObject(index) ?: continue
                    val storedDefinitionId = stored.optString("definitionId")
                    val definitionId = if (storedDefinitionId == "openai") "chatgpt" else storedDefinitionId
                    val definition = definitions[definitionId] ?: continue
                    val testState = runCatching {
                        UnlockTestState.valueOf(stored.optString("state"))
                    }.getOrDefault(UnlockTestState.IDLE)
                    if (testState == UnlockTestState.IDLE || testState == UnlockTestState.TESTING) continue
                    add(
                        UnlockTestResult(
                            definition = definition,
                            state = testState,
                            statusText = stored.optString("statusText"),
                            description = stored.optString("description"),
                            region = stored.optString("region"),
                            delayMs = if (stored.has("delayMs")) stored.optInt("delayMs") else null
                        )
                    )
                }
            }
        }.orEmpty()
        UnlockTestUiState(
            items = items,
            isRunning = false,
            message = value.optString("message")
        )
    }.getOrNull()
}

internal fun io.github.all2next.vpn.core.database.HomeNodeTestResultsEntity.toNodeTestResult() =
    io.github.all2next.vpn.modules.node.api.NodeTestResult(
        packetLossPercent = packetLossPercent,
        linkLossPercent = linkLossPercent,
        jitterMs = jitterMs,
        bandwidthLowerBound = bandwidthLowerBound,
        tcpingLatency = tcpingLatency,
        urlTestLatency = urlTestLatency,
        downloadMbps = downloadMbps,
        lastTestStage = lastTestStage,
        updatedAt = updatedAt,
        unlockTests = unlockTestResultJson.takeIf(String::isNotBlank)?.let(HomeTestResultCodec::decodeUnlockTests)
    )
