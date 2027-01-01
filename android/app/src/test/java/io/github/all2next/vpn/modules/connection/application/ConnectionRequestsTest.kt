package io.github.all2next.vpn.modules.connection.application

import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.connection.session.ConnectionLifecycle
import io.github.all2next.vpn.modules.node.api.NodeSelection
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.shared.model.outboundTag
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionRequestsTest {
    @Test fun directConnectionDispatchesWithoutANode() = runTest {
        val fixture = Fixture(this)
        fixture.mode = ProxyMode.DIRECT
        fixture.selection.defaultNode = null
        fixture.requests.connect()
        fixture.approvePermission()
        val (id, target) = fixture.dispatched.single()
        assertNull(target.nodeId)
        assertTrue(target.group != null)
        assertNotNull(fixture.lifecycle.acceptStart(id))
        assertEquals(VpnState.CONNECTING, fixture.state)
    }

    @Test fun firstConnectionResolvesTheSavedGroupAndWaitsForServiceReadiness() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        assertEquals(VpnState.PREPARING, fixture.state)
        fixture.approvePermission()
        val (id, target) = fixture.dispatched.single()
        assertEquals(GROUP, target.group)
        assertEquals(NODE.id, target.nodeId)
        assertFalse(target.automatic == true)
        fixture.completeConnection()
        assertEquals(VpnState.CONNECTED, fixture.state)
        assertEquals(NODE, fixture.lifecycle.runtime.value?.exit())
    }

    @Test fun noNodesOrNetworkReturnsFeedbackBeforePermission() = runTest {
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
        assertNull(fixture.requests.permissionRequest.value)
        assertTrue(fixture.dispatched.isEmpty())
    }

    @Test fun permissionDenialAllowsAnotherRequest() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        runCurrent()
        val denied = checkNotNull(fixture.requests.permissionRequest.value)
        fixture.requests.permissionResolved(denied, ConnectionProblem.PERMISSION_DENIED)
        runCurrent()
        assertEquals(ConnectionProblem.PERMISSION_DENIED, fixture.problem)
        fixture.requests.retry(checkNotNull(fixture.lifecycle.feedback.value))
        runCurrent()
        assertNotEquals(denied, fixture.requests.permissionRequest.value)
        fixture.approvePermission()
        fixture.completeConnection()
        assertEquals(VpnState.CONNECTED, fixture.state)
    }

    @Test fun rapidConnectClicksDispatchExactlyOneStart() = runTest {
        val fixture = Fixture(this)
        repeat(20) { fixture.requests.connect() }
        fixture.approvePermission()
        repeat(20) { fixture.requests.connect() }
        assertEquals(1, fixture.dispatched.size)
        fixture.completeConnection()
    }

    @Test fun selectingANodeWhileStartingWaitsForOldSessionAndStartsTheTarget() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val first = fixture.dispatched.single().first
        fixture.lifecycle.acceptStart(first)

        fixture.requests.selectAndConnect(ConnectionTarget(GROUP, OTHER_NODE.id, automatic = false))
        runCurrent()
        assertEquals(VpnState.DISCONNECTING, fixture.state)
        assertEquals(1, fixture.dispatched.size)
        fixture.lifecycle.serviceEnded(first)
        fixture.approvePermission()
        val second = fixture.dispatched.last()
        assertNotEquals(first, second.first)
        assertEquals(OTHER_NODE.id, second.second.nodeId)
        fixture.lifecycle.acceptStart(second.first)
        assertTrue(fixture.lifecycle.connected(second.first, runtime(GROUP, OTHER_NODE)))
        assertEquals(OTHER_NODE.id to GROUP, fixture.selection.saved.last())
    }

    @Test fun connectedNodeAndAutomaticSwitchesOnlyInvokeDynamicSwitchCallback() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val id = fixture.completeConnection()
        val switched = mutableListOf<ConnectionTarget>()
        fixture.lifecycle.switch = { _, target -> switched += target }

        fixture.requests.selectAndConnect(ConnectionTarget(GROUP, OTHER_NODE.id, automatic = false))
        val manual = switched.last()
        assertEquals(GROUP, manual.group)
        assertEquals(OTHER_NODE.id, manual.nodeId)
        assertFalse(manual.automatic == true)

        fixture.requests.switchConnection(ConnectionTarget(GROUP, automatic = true))
        assertEquals(ConnectionTarget(GROUP, automatic = true), switched.last())
        assertEquals(1, fixture.dispatched.size)
        assertEquals(id, fixture.lifecycle.serviceStop.value?.let { null } ?: id)
        assertNull(fixture.lifecycle.serviceStop.value)
        assertEquals(VpnState.CONNECTED, fixture.state)
    }

    @Test fun applyingCandidateChangesUsesTheSameInPlaceSwitchPath() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val id = fixture.completeConnection()
        val automaticRuntime = runtime(GROUP, NODE, automatic = true).copy(
            selectorTarget = io.github.all2next.vpn.shared.model.AUTO_OUTBOUND_TAG,
            automaticExit = NODE.outboundTag
        )
        fixture.lifecycle.publish(id, automaticRuntime)
        val switched = mutableListOf<ConnectionTarget>()
        fixture.lifecycle.switch = { _, target -> switched += target }
        fixture.requests.restart()
        assertEquals(
            ConnectionTarget(GROUP, automatic = true, reload = true),
            switched.single()
        )
        assertNull(fixture.lifecycle.serviceStop.value)
        assertEquals(1, fixture.dispatched.size)
    }

    @Test fun connectionDeadlineStopsAStartingServiceAndRejectsLateReadiness() = runTest {
        val fixture = Fixture(this)
        fixture.requests.connect()
        fixture.approvePermission()
        val id = fixture.dispatched.single().first
        fixture.lifecycle.acceptStart(id)
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(VpnState.DISCONNECTING, fixture.state)
        assertEquals(ConnectionProblem.TIMED_OUT, fixture.problem)
        assertFalse(fixture.lifecycle.connected(id, runtime(GROUP, NODE)))
        fixture.lifecycle.serviceEnded(id)
        assertEquals(VpnState.DISCONNECTED, fixture.state)
    }

    @Test fun homeConnectDispatchesUrlTestWithoutSelectingAnExit() = runTest {
        val fixture = Fixture(this)
        fixture.selection.automatic = true
        fixture.requests.connect()
        fixture.approvePermission()
        assertEquals(ConnectionTarget(GROUP, automatic = true), fixture.dispatched.single().second)
        assertTrue(fixture.selection.saved.isEmpty())
    }

    private class Fixture(
        private val scope: TestScope
    ) {
        val lifecycle = ConnectionLifecycle(scope.backgroundScope)
        val state get() = lifecycle.vpnState.value
        val problem get() = lifecycle.feedback.value?.problem
        val selection = Selection()
        val dispatched = mutableListOf<Pair<Long, ConnectionTarget>>()
        var online = true
        var mode = ProxyMode.RULE
        val requests = ConnectionRequests(
            scope.backgroundScope, lifecycle, selection, { online }, {},
            { mode }
        ) { id, target ->
            if (lifecycle.dispatchStart(id, target)) dispatched += id to target
        }

        fun approvePermission() {
            scope.runCurrent()
            requests.permissionResolved(
                checkNotNull(requests.permissionRequest.value), null
            )
            scope.runCurrent()
        }

        fun completeConnection(): Long {
            val (id, target) = dispatched.last()
            assertEquals(target, lifecycle.acceptStart(id))
            val node = selection.defaultNode ?: if (target.nodeId == NODE.id) NODE else OTHER_NODE
            assertTrue(lifecycle.connected(id, runtime(target.group ?: GROUP, node)))
            return id
        }
    }

    private class Selection : NodeSelection {
        override val currentNode = MutableStateFlow<Node?>(null)
        var automatic = false
        var defaultNode: Node? = NODE
        val saved = mutableListOf<Pair<String, NodeGroupKey?>>()

        override suspend fun canConnect(target: ConnectionTarget) = defaultNode != null

        override suspend fun connectionTargetForConnection() = ConnectionTarget(
            group = GROUP,
            nodeId = if (automatic) null else defaultNode?.id,
            automatic = automatic
        )

        override suspend fun saveConnectionTarget(target: ConnectionTarget) {
            if (target.nodeId != null) {
                saved += target.nodeId to target.group
                defaultNode = if (target.nodeId == OTHER_NODE.id) OTHER_NODE else NODE
            }
        }

    }

    private companion object {
        fun runtime(
            group: NodeGroupKey,
            node: Node,
            automatic: Boolean = false
        ): ConnectionRuntime {
            val pool = ConnectionPool.fromNodes(
                group, "测试分组", listOf(NODE, OTHER_NODE),
                automatic = automatic, selectedNodeId = node.id
            )
            return ConnectionRuntime(
                pool = pool,
                selectorTarget = if (automatic) {
                    io.github.all2next.vpn.shared.model.AUTO_OUTBOUND_TAG
                } else {
                    node.outboundTag
                },
                automaticExit = if (automatic) node.outboundTag else null
            )
        }

        val GROUP = NodeGroupKey.Imported("local")
        val NODE = Node(
            "default", "Default", NodeType.SOCKS, "localhost", 1080,
            "socks5://localhost:1080", source = NodeSource.LOCAL_GROUP
        )
        val OTHER_NODE = NODE.copy(id = "other", name = "Other")
    }
}
