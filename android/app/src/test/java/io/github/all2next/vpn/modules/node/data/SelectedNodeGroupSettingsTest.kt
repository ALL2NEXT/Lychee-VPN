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
        repository.setSelectedCountryCode(null)
        repository.setSelectedSubscriptionSourceId(null)
    }

    @Test
    fun autoSelectionSurvivesReloadUntilManualSelection() = runBlocking {
        val group = NodeGroupKey.Country("JP")
        assertEquals(false, repository.autoSelect.first())
        repository.setSelectedNodeGroup(group, "manual")
        repository.setAutoSelect(true)
        val restored = NodeSelectionPreferences(RuntimeEnvironment.getApplication(), store)
        assertEquals(true, restored.autoSelect.first())
        assertEquals("manual", restored.selectedNodeId.first())
        restored.setSelectedNodeGroup(group, "other")
        assertEquals(false, repository.autoSelect.first())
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
        assertNull(reloaded.selectedCountryCode.first())
        assertEquals(NodeGroupingMode.WAREHOUSE, reloaded.nodeGroupingMode.first())
    }

    @Test
    fun countrySelectionSurvivesAStoredOfficialSource() = runBlocking {
        repository.setSelectedNodeGroup(NodeGroupKey.Subscription("official-first"))
        repository.setSelectedNodeGroup(NodeGroupKey.Country("JP"))
        ConnectionPreferences(RuntimeEnvironment.getApplication(), store).setProxyMode(ProxyMode.SMART)

        assertEquals("country:JP", repository.selectedNodeGroupId.first())
        assertEquals("JP", repository.selectedCountryCode.first())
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
    fun changingCountryClearsThePreviousGroupsNode() = runBlocking {
        repository.setSelectedNodeGroup(NodeGroupKey.Country("US"))
        repository.setSelectedNodeId("us-node")
        repository.setSelectedNodeGroup(NodeGroupKey.Country("JP"))

        assertEquals("country:JP", repository.selectedNodeGroupId.first())
        assertEquals("JP", repository.selectedCountryCode.first())
        assertNull(repository.selectedNodeId.first())
    }

    @Test
    fun explicitlySelectingAnOfficialGroupSynchronizesItsFilters() = runBlocking {
        repository.setSelectedNodeGroup(NodeGroupKey.Country("JP"))
        repository.setSelectedNodeId("jp-node")
        repository.setSelectedNodeGroup(NodeGroupKey.Subscription("official-second"))

        assertEquals("subscription:official-second", repository.selectedNodeGroupId.first())
        assertEquals("official-second", repository.selectedSubscriptionSourceId.first())
        assertEquals(NodeGroupingMode.WAREHOUSE, repository.nodeGroupingMode.first())
        assertNull(repository.selectedCountryCode.first())
        assertNull(repository.selectedNodeId.first())
    }
}
