package io.github.all2next.vpn.modules.node.data

import android.app.Application
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.modules.connection.data.ConnectionPreferences
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.NodeGroupingMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class SelectedNodeGroupSettingsTest {
    private lateinit var repository: NodeSelectionPreferences
    private lateinit var store: MemoryPreferences

    @Before
    fun resetSelection() = runBlocking {
        // DataStore 1.0 的文件替换依赖 POSIX rename；Windows JVM 使用内存存储。
        store = MemoryPreferences()
        repository = NodeSelectionPreferences(RuntimeEnvironment.getApplication(), store)
        repository.setSelectedNodeGroupId(null)
        repository.setSelectedNodeId(null)
        repository.setSelectedSubscriptionSourceId(null)
    }

    @Test
    fun manualSelectionSurvivesReloadAndCanBeChanged() = runBlocking {
        val group = NodeGroupKey.Region("JP")
        repository.setSelectedNodeGroup(group, "manual")
        val restored = NodeSelectionPreferences(RuntimeEnvironment.getApplication(), store)
        assertEquals("manual", restored.selectedNodeId.first())
        restored.setSelectedNodeGroup(group, "other")
        assertEquals("other", repository.selectedNodeId.first())
    }

    @Test
    fun personalGroupSurvivesUnrelatedPreferenceChangesAndRepositoryReload() = runBlocking {
        repository.setSelectedNodeGroup(NodeGroupKey.Subscription("official-first"))
        repository.setSelectedNodeGroup(NodeGroupKey.Imported("personal-selected"))
        ConnectionPreferences(RuntimeEnvironment.getApplication(), store).setProxyMode(ProxyMode.GLOBAL)

        val reloaded = NodeSelectionPreferences(RuntimeEnvironment.getApplication(), store)
        assertEquals("imported:personal-selected", reloaded.selectedNodeGroupId.first())
        assertNull(reloaded.selectedSubscriptionSourceId.first())
        assertEquals(NodeGroupingMode.WAREHOUSE, reloaded.nodeGroupingMode.first())
    }

    @Test
    fun regionSelectionSurvivesAStoredOfficialSource() = runBlocking {
        repository.setSelectedNodeGroup(NodeGroupKey.Subscription("official-first"))
        repository.setSelectedNodeGroup(NodeGroupKey.Region("JP"))
        ConnectionPreferences(RuntimeEnvironment.getApplication(), store).setProxyMode(ProxyMode.RULE)

        assertEquals("region:JP", repository.selectedNodeGroupId.first())
        assertEquals(NodeGroupingMode.REGION, repository.nodeGroupingMode.first())
    }

    @Test
    fun selectingTheSameGroupKeepsTheChosenNode() = runBlocking {
        val group = NodeGroupKey.Imported("personal-selected")
        repository.setSelectedNodeGroup(group)
        repository.setSelectedNodeId("chosen-node")
        repository.setSelectedNodeGroup(group)

        assertEquals("chosen-node", repository.selectedNodeId.first())
    }

    @Test
    fun changingRegionKeepsThePreviousGroupsManualPreference() = runBlocking {
        repository.setSelectedNodeGroup(NodeGroupKey.Region("US"))
        repository.setSelectedNodeId("us-node")
        repository.setSelectedNodeGroup(NodeGroupKey.Region("JP"))

        assertEquals("region:JP", repository.selectedNodeGroupId.first())
        assertNull(repository.selectedNodeId.first())
        assertEquals(
            "us-node",
            repository.connection.first().manualNodeId(NodeGroupKey.Region("US"))
        )
    }

    @Test
    fun explicitlySelectingAnOfficialGroupSynchronizesItsFilters() = runBlocking {
        repository.setSelectedNodeGroup(NodeGroupKey.Region("JP"))
        repository.setSelectedNodeId("jp-node")
        repository.setSelectedNodeGroup(NodeGroupKey.Subscription("official-second"))

        assertEquals("subscription:official-second", repository.selectedNodeGroupId.first())
        assertEquals("official-second", repository.selectedSubscriptionSourceId.first())
        assertEquals(NodeGroupingMode.WAREHOUSE, repository.nodeGroupingMode.first())
        assertNull(repository.selectedNodeId.first())
    }
}
