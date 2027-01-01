package io.github.all2next.vpn.modules.node.data

import android.app.Application
import androidx.room.Room
import io.github.all2next.vpn.core.database.AppDatabase
import io.github.all2next.vpn.core.database.NodeGroupEntity
import io.github.all2next.vpn.core.database.NodeGroupMemberEntity
import io.github.all2next.vpn.core.database.toEntity
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.NodeType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class RoomConnectionNodeInventoryTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var database: AppDatabase
    private lateinit var inventory: RoomConnectionNodeInventory
    private lateinit var preferences: NodeSelectionPreferences

    private val officialJapan = node("official-a-jp", "JP", subscriptionSourceId = "official-a")
    private val officialUnitedStates = node(
        "official-a-us", "US", subscriptionSourceId = "official-a"
    )
    private val officialUnknown = node(
        "official-a-unknown", null, subscriptionSourceId = "official-a"
    )
    private val officialOffline = node(
        "official-a-offline", "JP", subscriptionSourceId = "official-a", available = false
    )
    private val officialUnsupported = node(
        "official-a-unsupported", "JP", subscriptionSourceId = "official-a",
        type = NodeType.UNKNOWN
    )
    private val excludedOfficial = node(
        "official-b-jp", "JP", subscriptionSourceId = "official-b"
    )
    private val excludedPersonal = node(
        "personal-a-jp", "JP", source = NodeSource.LOCAL_GROUP,
        subscriptionSourceId = "personal-a"
    )
    private val personalJapan = node(
        "personal-b-jp", "JP", source = NodeSource.LOCAL_GROUP,
        subscriptionSourceId = "personal-b"
    )
    private val personalGermany = node(
        "personal-b-de", "DE", source = NodeSource.LOCAL_GROUP,
        subscriptionSourceId = "personal-b"
    )
    private val personalUnknown = node(
        "personal-b-unknown", null, source = NodeSource.LOCAL_GROUP,
        subscriptionSourceId = "personal-b"
    )

    @Before
    fun setUp() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = database.nodeDao()
        dao.insertNodes(listOf(
            officialJapan,
            officialUnitedStates,
            officialUnknown,
            officialOffline,
            officialUnsupported,
            excludedOfficial
        ))
        insertPersonalGroup(
            "personal-a", "Personal A", listOf(excludedPersonal)
        )
        insertPersonalGroup(
            "personal-b", "Personal B",
            listOf(personalJapan, personalGermany, personalUnknown)
        )
        preferences = NodeSelectionPreferences(context, MemoryPreferences())
        preferences.setRegionGroupingSourceIds(setOf(
            NodeGroupKey.Subscription("official-a").value,
            NodeGroupKey.Imported("personal-b").value
        ))
        preferences.setSelectedNodeGroup(NodeGroupKey.Region("JP"))
        inventory = RoomConnectionNodeInventory(
            context = context,
            preferences = preferences,
            repository = NodeRepository { database.nodeDao() }
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun loadAndObserveUseTheSameSourceFilteredRegionResolution() = runBlocking {
        val settings = preferences.connection.first()
        val japan = NodeGroupKey.Region("JP")
        val global = NodeGroupKey.Region(GLOBAL_REGION_CODE)
        val unknown = NodeGroupKey.Region(Node.UNKNOWN_COUNTRY)

        assertPool(
            group = japan,
            expectedIds = setOf("official-a-jp", "personal-b-jp"),
            loaded = inventory.load(settings, null),
            observed = inventory.observe(japan).first().first
        )
        assertPool(
            group = global,
            expectedIds = setOf(
                "official-a-jp",
                "official-a-us",
                "official-a-unknown",
                "personal-b-jp",
                "personal-b-de",
                "personal-b-unknown"
            ),
            loaded = inventory.load(settings.copy(selectedGroup = global), null),
            observed = inventory.observe(global).first().first
        )
        assertPool(
            group = NodeGroupKey.Region("US"),
            expectedIds = setOf("official-a-us"),
            loaded = inventory.load(
                settings.copy(selectedGroup = NodeGroupKey.Region("US")), null
            ),
            observed = inventory.observe(NodeGroupKey.Region("US")).first().first
        )
        assertPool(
            group = unknown,
            expectedIds = setOf("official-a-unknown", "personal-b-unknown"),
            loaded = inventory.load(settings.copy(selectedGroup = unknown), null),
            observed = inventory.observe(unknown).first().first
        )
    }

    @Test
    fun nonCurrentRegionUpdateKeepsCurrentRegionConfigurationEquivalent() = runBlocking {
        val japan = NodeGroupKey.Region("JP")
        val emissions = Channel<ConnectionPool>(Channel.UNLIMITED)
        val collector = launch(Dispatchers.Default) {
            inventory.observe(japan).collect { (pool, _) -> emissions.send(pool) }
        }
        try {
            val initial = withTimeout(5_000) { emissions.receive() }
            assertEquals(setOf("official-a-jp", "personal-b-jp"), initial.nodeIds())

            database.nodeDao().updateGroupNode(
                officialUnitedStates.copy(server = "updated-us.example").toEntity()
            )
            val afterOtherRegionUpdate = mutableListOf(
                withTimeout(5_000) { emissions.receive() }
            )
            kotlinx.coroutines.withTimeoutOrNull(200) {
                while (true) afterOtherRegionUpdate += emissions.receive()
            }
            assertTrue(afterOtherRegionUpdate.all(initial::sameConfiguration))
            assertTrue(afterOtherRegionUpdate.all { it.nodeIds() == initial.nodeIds() })

            database.nodeDao().updateGroupNode(
                officialJapan.copy(server = "updated-jp.example").toEntity()
            )
            val afterCurrentRegionUpdate = withTimeout(5_000) {
                var next = emissions.receive()
                while (initial.sameConfiguration(next)) next = emissions.receive()
                next
            }
            assertFalse(initial.sameConfiguration(afterCurrentRegionUpdate))
            assertEquals(initial.nodeIds(), afterCurrentRegionUpdate.nodeIds())
        } finally {
            collector.cancel()
        }
    }

    private suspend fun insertPersonalGroup(
        id: String,
        name: String,
        nodes: List<Node>
    ) {
        database.nodeDao().insertNodeGroupWithNodes(
            group = NodeGroupEntity(
                id = id,
                name = name,
                createdAt = nodes.first().port.toLong()
            ),
            nodes = nodes,
            members = nodes.mapIndexed { index, node ->
                NodeGroupMemberEntity(id, node.id, index)
            }
        )
    }

    private fun assertPool(
        group: NodeGroupKey,
        expectedIds: Set<String>,
        loaded: ConnectionPool,
        observed: ConnectionPool
    ) {
        assertEquals(group, loaded.group)
        assertEquals(group, observed.group)
        assertEquals(expectedIds, loaded.nodeIds())
        assertEquals(expectedIds, observed.nodeIds())
        assertEquals(loaded, observed)
    }

    private fun ConnectionPool.nodeIds(): Set<String> =
        nodes.values.mapTo(linkedSetOf(), Node::id)

    private fun node(
        id: String,
        country: String?,
        source: NodeSource = NodeSource.SUBSCRIPTION,
        subscriptionSourceId: String,
        available: Boolean = true,
        type: NodeType = NodeType.SOCKS
    ): Node {
        val port = 30_000 + id.hashCode().and(0x0FFF)
        return Node(
            id = id,
            name = id,
            type = type,
            server = "node.example",
            port = port,
            rawLink = "socks5://node.example:$port#$id",
            country = country,
            subscriptionSourceId = subscriptionSourceId,
            subscriptionSourceName = subscriptionSourceId,
            isAvailable = available,
            source = source
        )
    }
}
