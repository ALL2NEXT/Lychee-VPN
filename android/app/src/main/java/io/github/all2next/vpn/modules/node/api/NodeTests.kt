package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.AutoSelectionPlan
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import kotlinx.coroutines.flow.StateFlow

internal interface NodeTests {
    val allNodeTestResults: StateFlow<Map<String, NodeTestResult>>
    val isAutoSelecting: StateFlow<Boolean>
    val isTesting: StateFlow<Boolean>
    val testingNodeIds: StateFlow<Set<String>>
    val speedTestProgress: StateFlow<SpeedTestProgress?>
    val unlockTestState: StateFlow<UnlockTestUiState>
    val homeTestNode: StateFlow<Node?>
    val lastTestResultSortMode: StateFlow<NodeTestResultSortMode>
    val nodeTestResultDisplaySelection: StateFlow<NodeTestResultDisplaySelection>
    val speedTestSettings: StateFlow<SpeedTestSettings>
    val preferredConnectionSettings: StateFlow<PreferredConnectionSettings>

    fun startCurrentNodeDataTest(displayStages: List<SpeedTestStage>)
    fun startHomeSpeedTest(plan: AutoSelectionPlan, onUnavailable: (String) -> Unit, onConnectBest: suspend (Node) -> Boolean)
    fun runManualGroupTest(groupNodes: List<Node>, stage: ManualGroupTestStage)
    fun clearNodeTestResults(groupNodes: List<Node>, onComplete: (String, Boolean) -> Unit = { _, _ -> })
    fun setSpeedTestSettings(settings: SpeedTestSettings)
    fun setPreferredConnectionSettings(settings: PreferredConnectionSettings)
    fun cancelTests(cancelAuxiliaryTests: () -> Unit)
}

internal data class NodeTestResult(
    val tcpingLatency: Int,
    val urlTestLatency: Int,
    val downloadMbps: Float,
    val lastTestStage: String?,
    val updatedAt: Long,
    val unlockTests: UnlockTestUiState?,
    val bandwidthLowerBound: Boolean = false
)
