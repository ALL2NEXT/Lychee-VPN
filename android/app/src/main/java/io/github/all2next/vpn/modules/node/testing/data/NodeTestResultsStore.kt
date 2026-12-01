package io.github.all2next.vpn.modules.node.testing.data

import io.github.all2next.vpn.core.database.NodeDao
import io.github.all2next.vpn.core.database.NodeLatencyUpdate
import io.github.all2next.vpn.modules.node.api.LinkTypeTestResult
import io.github.all2next.vpn.modules.node.api.UnlockTestUiState
import io.github.all2next.vpn.modules.node.testing.latency.LatencyResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalCoroutinesApi::class)
internal class NodeTestResultsStore(private val openDao: suspend () -> NodeDao) {
    private val dao = flow { emit(openDao()) }

    val all = dao.flatMapLatest { it.observeAllHomeNodeTestResults() }
        .map { rows -> rows.associate { it.nodeId to it.toNodeTestResult() } }

    fun observe(nodeId: String) = dao.flatMapLatest { it.observeHomeNodeTestResults(nodeId) }
        .map { it?.toNodeTestResult() }

    suspend fun read(nodeId: String) = openDao().getHomeNodeTestResults(nodeId)?.toNodeTestResult()

    suspend fun clear(nodeIds: List<String>) = openDao().clearNodeTestResults(nodeIds)

    suspend fun backfillLastStage(stage: String) = openDao().initializeMissingLastTestStages(stage)

    suspend fun updateDownloadMbps(nodeId: String, result: Float) = openDao().updateDownloadMbps(nodeId, result)

    suspend fun updateUrlTest(result: LatencyResult, testedAt: Long): Int =
        openDao().updateUrlTestResults(listOf(result.toUpdate()), testedAt)

    suspend fun updateTcping(result: LatencyResult, testedAt: Long): Int =
        openDao().updateTcpingResults(listOf(result.toUpdate()), testedAt)

    suspend fun saveLinkType(nodeId: String, result: LinkTypeTestResult) {
        openDao().saveLinkTypeTestResult(nodeId, HomeTestResultCodec.encodeLinkType(result))
    }

    suspend fun saveUnlockTests(nodeId: String, result: UnlockTestUiState) {
        openDao().saveUnlockTestResult(nodeId, HomeTestResultCodec.encodeUnlockTests(result))
    }

    private fun LatencyResult.toUpdate() = NodeLatencyUpdate(nodeId, latency, isAvailable)
}
