package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import kotlinx.coroutines.flow.StateFlow

internal interface NodeTests {
    val allNodeTestResults: StateFlow<Map<String, NodeTestResult>>
    val isAutoSelecting: StateFlow<Boolean>
    val isTesting: StateFlow<Boolean>
    val testingNodeIds: StateFlow<Set<String>>
    val speedTestProgress: StateFlow<SpeedTestProgress?>
    val unlockTestState: StateFlow<UnlockTestUiState>
    val linkTypeTestResult: StateFlow<LinkTypeTestResult>
    val homeTestNode: StateFlow<Node?>
    val lastTestResultSortMode: StateFlow<NodeTestResultSortMode>
    val nodeTestResultDisplaySelection: StateFlow<NodeTestResultDisplaySelection>
    val homeSpeedTestSettings: StateFlow<SpeedTestSettings>
    val groupManualSpeedTestSettings: StateFlow<SpeedTestSettings>

    fun startCurrentNodeDataTest(displayStages: List<SpeedTestStage>)
    fun startHomeSpeedTest(onUnavailable: (String) -> Unit, onConnectBest: (Node) -> Unit)
    fun runManualGroupTest(groupNodes: List<Node>, stage: ManualGroupTestStage)
    fun clearNodeTestResults(groupNodes: List<Node>, onComplete: (String, Boolean) -> Unit = { _, _ -> })
    fun setHomeSpeedTestSettings(settings: SpeedTestSettings)
    fun setGroupManualSpeedTestSettings(settings: SpeedTestSettings)
    fun cancelTests(cancelAuxiliaryTests: () -> Unit)
}

internal data class NodeTestResult(
    val tcpingLatency: Int,
    val urlTestLatency: Int,
    val downloadMbps: Float,
    val lastTestStage: String?,
    val updatedAt: Long,
    val linkType: LinkTypeTestResult?,
    val unlockTests: UnlockTestUiState?
)
