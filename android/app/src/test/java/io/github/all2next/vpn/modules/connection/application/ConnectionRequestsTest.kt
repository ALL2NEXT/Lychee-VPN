package io.github.all2next.vpn.modules.connection.application

import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.connection.session.ConnectionLifecycle
import io.github.all2next.vpn.modules.node.api.NodeSelection
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.modules.node.grouping.domain.buildPolicyPool
import io.github.all2next.vpn.shared.model.GLOBAL_AUTO
import io.github.all2next.vpn.shared.model.GLOBAL_SELECTOR
import io.github.all2next.vpn.shared.model.GLOBAL_MANUAL
import io.github.all2next.vpn.shared.model.outboundTag
import io.github.all2next.vpn.shared.model.PolicyRuntime
import io.github.all2next.vpn.shared.model.PolicyPool
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionRequestsTest {
    @Test fun firstConnectionPreparesImmediatelyAndWaitsForServiceReadiness() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        assertEquals(VpnState.PREPARING, fixture.state)
        assertEquals(0L, testScheduler.currentTime)
        assertTrue(fixture.dispatched.isEmpty())
        fixture.approvePermission()
        assertEquals(VpnState.CONNECTING, fixture.state)
        assertNull(fixture.lifecycle.runtime.value?.exit())
        fixture.completeConnection()
        assertEquals(VpnState.CONNECTED, fixture.state)
        assertEquals(NODE, fixture.lifecycle.runtime.value?.exit())
        assertTrue(fixture.selection.saved.isEmpty())
    }

    @Test fun noNodesOrNetworkReturnsFeedbackBeforeRequestingPermission() = runTest {
        val fixture = Fixture(this)
        fixture.selection.defaultNode = null
        fixture.requests.connect()
        runCurrent()
        assertEquals(ConnectionProblem.NO_NODES, fixture.problem)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
        assertNull(fixture.requests.permissionRequest.value)

        fixture.selection.defaultNode = NODE
        fixture.online = false
        fixture.requests.connect()
        runCurrent()
        assertEquals(ConnectionProblem.NO_NETWORK, fixture.problem)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
        assertNull(fixture.requests.permissionRequest.value)
        assertTrue(fixture.dispatched.isEmpty())

        fixture.online = true
        fixture.requests.retry(checkNotNull(fixture.lifecycle.feedback.value))
        fixture.approvePermission()
        fixture.completeConnection()
        assertEquals(VpnState.CONNECTED, fixture.state)
    }

    @Test fun serviceDispatchProceedsAfterTheIpBudgetEvenIfTheProbeIsStillRunning() = runTest {
        val detector = OriginalIpDetection<String>(backgroundScope, { true }) { _, _ ->
            delay(1_000)
            IpAddressSnapshot(IpAddressDetectionStatus.COMPLETE)
        }
        val fixture = Fixture(this) { detector.await("wifi", IpAddressTestSettings.DEFAULT) }
        fixture.requests.connect()
        fixture.approvePermission()
        advanceTimeBy(299)
        runCurrent()
        assertEquals(VpnState.PREPARING, fixture.state)
        assertTrue(fixture.dispatched.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(VpnState.CONNECTING, fixture.state)
        assertEquals(1, fixture.dispatched.size)
        fixture.completeConnection()
    }

    @Test fun vpnPermissionDenialAllowsAnotherRequestAndIgnoresLateApproval() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        runCurrent()
        val denied = checkNotNull(fixture.requests.permissionRequest.value)
        fixture.requests.permissionResolved(denied, ConnectionProblem.PERMISSION_DENIED)
        runCurrent()
        assertEquals(ConnectionProblem.PERMISSION_DENIED, fixture.problem)
        assertEquals(VpnState.DISCONNECTED, fixture.state)

        fixture.requests.retry(checkNotNull(fixture.lifecycle.feedback.value))
        runCurrent()
        val retry = checkNotNull(fixture.requests.permissionRequest.value)
        assertNotEquals(denied, retry)
        fixture.requests.permissionResolved(denied, null)
        runCurrent()
        assertTrue(fixture.dispatched.isEmpty())
        fixture.approvePermission()
        fixture.completeConnection()
        assertEquals(VpnState.CONNECTED, fixture.state)
    }

    @Test fun disconnectAndImmediateReconnectUseSeparateOperations() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val first = fixture.completeConnection()
        fixture.requests.disconnect()
        fixture.requests.connect()
        assertEquals(VpnState.DISCONNECTING, fixture.state)
        assertEquals(first, fixture.lifecycle.serviceStop.value)
        assertNull(fixture.requests.permissionRequest.value)
        assertEquals(1, fixture.dispatched.size)

        fixture.lifecycle.serviceEnded(first)
        fixture.requests.connect()
        fixture.approvePermission()
        val second = fixture.completeConnection()
        assertNotEquals(first, second)
        fixture.lifecycle.serviceEnded(first)
        assertEquals(VpnState.CONNECTED, fixture.state)
    }

    @Test fun connectionDeadlineStopsTheServiceAndRejectsLateReadiness() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val id = fixture.dispatched.single().first
        assertEquals(NODE, fixture.lifecycle.acceptStart(id)?.node)
        advanceTimeBy(14_999)
        assertEquals(VpnState.CONNECTING, fixture.state)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(VpnState.DISCONNECTING, fixture.state)
        assertEquals(ConnectionProblem.TIMED_OUT, fixture.problem)
        assertFalse(fixture.lifecycle.connected(id, runtime(NODE)))
        fixture.lifecycle.serviceEnded(id)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
        fixture.requests.retry(checkNotNull(fixture.lifecycle.feedback.value))
        assertEquals(VpnState.PREPARING, fixture.state)
    }

    @Test fun timeoutBeforeIntentDeliveryDoesNotWaitForAServiceThatNeverStarted() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val id = fixture.dispatched.single().first
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(ConnectionProblem.TIMED_OUT, fixture.problem)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
        assertNull(fixture.lifecycle.acceptStart(id)?.node)
    }

    @Test fun cancelDuringIpWaitCancelsPreparationAndNeverDispatches() = runTest {
        var cancelled = 0
        val fixture = Fixture(this) {
            try {
                awaitCancellation()
            } finally {
                cancelled++
            }
        }
        fixture.requests.connect()
        fixture.approvePermission()
        fixture.requests.cancel()
        runCurrent()
        assertEquals(1, cancelled)
        assertEquals(ConnectionProblem.CANCELLED, fixture.problem)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
        assertTrue(fixture.dispatched.isEmpty())
    }

    @Test fun cancelAfterDispatchRejectsObsoleteStartIntent() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val id = fixture.dispatched.single().first
        fixture.requests.cancel()
        assertNull(fixture.lifecycle.acceptStart(id)?.node)
        assertEquals(ConnectionProblem.CANCELLED, fixture.problem)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
    }

    @Test fun rapidConnectClicksDispatchExactlyOneStart() = runTest {
        val fixture = Fixture(this)
        repeat(20) { fixture.requests.connect() }
        fixture.approvePermission()
        repeat(20) { fixture.requests.connect() }
        assertEquals(1, fixture.dispatched.size)
        fixture.completeConnection()
    }

    @Test fun newestNodeSelectionWaitsForOldNativeSessionToStop() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val first = fixture.dispatched.single().first
        assertEquals(NODE, fixture.lifecycle.acceptStart(first)?.node)

        fixture.requests.selectNode(NODE.copy(id = "obsolete"), GROUP)
        fixture.requests.selectNode(OTHER_NODE, GROUP)
        runCurrent()
        assertEquals(VpnState.DISCONNECTING, fixture.state)
        assertEquals(1, fixture.dispatched.size)
        assertTrue(fixture.selection.saved.isEmpty())
        fixture.lifecycle.serviceEnded(first)
        fixture.approvePermission()
        val current = fixture.completeConnection()
        assertFalse(fixture.lifecycle.connected(first, runtime(NODE)))
        fixture.lifecycle.stopService(first, ConnectionProblem.INTERRUPTED)
        assertEquals(OTHER_NODE, fixture.lifecycle.runtime.value?.exit())
        assertEquals(VpnState.CONNECTED, fixture.state)
        assertNotEquals(first, current)
        assertEquals(listOf(OTHER_NODE.id to GROUP), fixture.selection.saved)
    }

    @Test fun directConnectionAndReconnectUseDisplayedNodeWithoutFallback() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect(OTHER_NODE)
        fixture.approvePermission()
        fixture.completeConnection()
        fixture.requests.connect(OTHER_NODE)
        fixture.approvePermission()
        fixture.completeConnection()
        assertEquals(listOf(OTHER_NODE, OTHER_NODE), fixture.dispatched.map { it.second })
        assertTrue(fixture.selection.saved.isEmpty())
    }

    @Test fun newWinnerReplacesActiveConnectionWithoutChangingManualSelection() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect(NODE)
        fixture.approvePermission()
        fixture.completeConnection()
        fixture.requests.connectTestWinner(OTHER_NODE, fixture.lifecycle.revision)
        fixture.approvePermission()
        fixture.completeConnection()
        assertEquals(OTHER_NODE, fixture.lifecycle.runtime.value?.exit())
        assertTrue(fixture.selection.saved.isEmpty())
    }

    @Test fun testWinnerIsUsedOnlyForThisConnection() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connectTestWinner(OTHER_NODE, fixture.lifecycle.revision)
        fixture.approvePermission()
        val id = fixture.completeConnection()
        assertEquals(OTHER_NODE, fixture.lifecycle.runtime.value?.exit())
        assertTrue(fixture.selection.saved.isEmpty())
        fixture.requests.disconnect()
        fixture.lifecycle.serviceEnded(id)
        fixture.requests.connect()
        fixture.approvePermission()
        assertEquals(NODE, fixture.dispatched.last().second)
    }

    @Test fun automaticSpeedTestResultCannotOverrideManualConnectionOrSelection() = runTest {
        val fixture = Fixture(this)
        val beforeTest = fixture.lifecycle.revision
        fixture.requests.connect()
        fixture.requests.connectTestWinner(OTHER_NODE, beforeTest)
        fixture.approvePermission()
        val first = fixture.completeConnection()
        fixture.requests.disconnect()
        fixture.lifecycle.serviceEnded(first)
        fixture.requests.connectTestWinner(OTHER_NODE, beforeTest)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
        assertEquals(1, fixture.dispatched.size)
        assertTrue(fixture.selection.saved.isEmpty())
    }

    @Test fun networkLossWhilePermissionIsOpenBlocksDispatchAndAllowsRetry() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        runCurrent()
        fixture.online = false
        fixture.approvePermission()
        assertEquals(ConnectionProblem.NO_NETWORK, fixture.problem)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
        assertTrue(fixture.dispatched.isEmpty())
    }

    @Test fun kernelFailureRollsBackAfterCleanupAndPreservesItsReason() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val id = fixture.dispatched.single().first
        fixture.lifecycle.acceptStart(id)
        fixture.lifecycle.stopService(id, ConnectionProblem.CORE_INIT_FAILED)
        assertEquals(VpnState.DISCONNECTING, fixture.state)
        assertFalse(fixture.lifecycle.connected(id, runtime(NODE)))
        fixture.lifecycle.serviceEnded(id)
        assertEquals(ConnectionProblem.CORE_INIT_FAILED, fixture.problem)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
    }

    @Test fun unexpectedServiceExitClearsTheActiveNodeAndAllowsReconnect() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val id = fixture.completeConnection()
        fixture.lifecycle.serviceEnded(id)
        assertEquals(ConnectionProblem.INTERRUPTED, fixture.problem)
        assertNull(fixture.lifecycle.runtime.value?.exit())
        fixture.requests.connect()
        assertEquals(VpnState.PREPARING, fixture.state)
    }

    @Test fun loadedNodeAndPolicyChangesDoNotDispatchAnotherStartOrPublishIntentAsState() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect(NODE)
        fixture.approvePermission()
        val id = fixture.dispatched.single().first
        val lifecycle = fixture.lifecycle
        assertNotNull(lifecycle.acceptStart(id))
        val pool = buildPolicyPool(listOf(NODE, OTHER_NODE))
        val initial = PolicyRuntime(pool, pool.path(GLOBAL_MANUAL, NODE.outboundTag), emptyMap(), emptyMap())
        assertTrue(lifecycle.connected(id, initial))
        val switched = mutableListOf<Map<String, String>>()
        lifecycle.switch = { _, target -> switched.add(pool.selection(target)) }
        fixture.requests.selectNode(OTHER_NODE, GROUP)
        assertEquals(NODE, lifecycle.runtime.value?.exit())
        assertEquals(OTHER_NODE.outboundTag, switched.single()[GLOBAL_MANUAL])
        lifecycle.publish(id, initial.copy(selectors = switched.single()))
        assertEquals(OTHER_NODE, lifecycle.runtime.value?.exit())
        fixture.requests.selectPolicy(pool.path(GLOBAL_SELECTOR, GLOBAL_AUTO))
        assertEquals(GLOBAL_AUTO, switched.last()[GLOBAL_SELECTOR])
        assertEquals(1, fixture.dispatched.size)
        assertEquals(VpnState.CONNECTED, fixture.state)
        assertNull(fixture.requests.permissionRequest.value)
        lifecycle.publish(id, initial.copy(reachable = false))
        assertNull(lifecycle.runtime.value?.exit())
        fixture.requests.disconnect()
        assertEquals(id, lifecycle.serviceStop.value)
        lifecycle.serviceEnded(id)
        lifecycle.publish(id, initial)
        assertNull(lifecycle.runtime.value)
    }

    private class Fixture(private val scope: TestScope, beforeIp: suspend () -> Unit = {}) {
        val lifecycle = ConnectionLifecycle(scope.backgroundScope)
        val state get() = lifecycle.vpnState.value
        val problem get() = lifecycle.feedback.value?.problem
        val selection = Selection()
        val dispatched = mutableListOf<Pair<Long, Node>>()
        var online = true
        val requests = ConnectionRequests(
            scope.backgroundScope, lifecycle, selection, { online }, beforeIp, { ProxyMode.SMART }
        ) { id, node, _ -> if (lifecycle.dispatchStart(id, node)) dispatched.add(id to checkNotNull(node.node)) }

        fun approvePermission() {
            scope.runCurrent()
            requests.permissionResolved(checkNotNull(requests.permissionRequest.value), null)
            scope.runCurrent()
        }

        fun completeConnection(): Long {
            val (id, node) = dispatched.last()
            assertEquals(node, lifecycle.acceptStart(id)?.node)
            assertNull(lifecycle.acceptStart(id)?.node)
            assertTrue(lifecycle.connected(id, runtime(node)))
            return id
        }
    }

    private class Selection : NodeSelection {
        override val currentNode = MutableStateFlow<Node?>(null)
        var defaultNode: Node? = NODE
        val saved = mutableListOf<Pair<String, NodeGroupKey?>>()
        override suspend fun selectedNodeForConnection() = defaultNode
        override suspend fun saveSelectedNode(nodeId: String, group: NodeGroupKey?) {
            saved += nodeId to group
        }
    }

    private companion object {
        fun runtime(node: Node) = PolicyRuntime(PolicyPool.single(node), emptyMap(), emptyMap(), emptyMap())
        val NODE = Node("default", "Default", NodeType.SOCKS, "localhost", 1080, "socks5://localhost:1080")
        val OTHER_NODE = NODE.copy(id = "other")
        val GROUP = NodeGroupKey.Imported("local")
    }
}
