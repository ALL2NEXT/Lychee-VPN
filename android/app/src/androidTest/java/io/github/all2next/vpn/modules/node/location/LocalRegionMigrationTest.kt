package io.github.all2next.vpn.modules.node.location

import androidx.room.Room
import io.github.all2next.vpn.core.database.NodeLatencyUpdate
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.all2next.vpn.core.database.AppDatabase
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.modules.node.data.RegionLookupPreferences
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalRegionMigrationTest {
    @Test fun upgradeReclassifiesExistingAndImportedNodes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "region-test-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_19_20, AppDatabase.MIGRATION_20_22).build()
        val original = Node("old", "🇯🇵 日本", NodeType.VLESS, "127.0.0.1", 443, "",
            country = "JP", countryName = "日本", latency = 123)
        try {
            val seed = open()
            try {
                seed.nodeDao().insertNode(original)
                // 19 和 20 的表结构相同，迁移只重置历史地区。
                seed.openHelper.writableDatabase.apply {
                    execSQL("ALTER TABLE home_node_test_results RENAME TO previous_results")
                    execSQL("""CREATE TABLE home_node_test_results (
                        nodeId TEXT NOT NULL PRIMARY KEY, tcpingLatency INTEGER NOT NULL,
                        urlTestLatency INTEGER NOT NULL, downloadMbps REAL NOT NULL,
                        linkTypeResultJson TEXT NOT NULL, unlockTestResultJson TEXT NOT NULL,
                        lastTestStage TEXT DEFAULT NULL, updatedAt INTEGER NOT NULL,
                        obsoleteMetric REAL DEFAULT NULL)""")
                    execSQL("DROP TABLE previous_results")
                    execSQL("INSERT INTO home_node_test_results VALUES ('old',10,42,1,'','','OBSOLETE',1,8)")
                    version = 19
                }
            } finally {
                seed.close()
            }
            val db = open()
            val job = Job()
            try {
                val repository = NodeRepository { db.nodeDao() }
                val migrated = repository.all.first().single()
                val history = requireNotNull(db.nodeDao().getHomeNodeTestResults("old"))
                assertEquals("TCPING", history.lastTestStage)
                assertFalse(history.bandwidthLowerBound)
                val dao = db.nodeDao()
                dao.updateUrlTestResults(listOf(NodeLatencyUpdate("old", 51, true)), 2)
                dao.updateTcpingResults(listOf(NodeLatencyUpdate("old", -2, false)), 3)
                val latest = requireNotNull(dao.getHomeNodeTestResults("old"))
                assertEquals(-2, latest.tcpingLatency)
                assertTrue(repository.all.first().single().isAvailable)
                assertEquals(51, repository.all.first().single().latency)
                assertNull(migrated.country)
                assertNull(migrated.countryName)
                assertEquals(123, migrated.latency)
                val lookupPreferences = RegionLookupPreferences(context)
                lookupPreferences.setMethod(RegionLookupMethod.ENTRY_GEOIP)
                NodeLocationSettings(context, CoroutineScope(job), repository, lookupPreferences).observeChanges()
                val batch = List(30) { original.copy(id = "new-$it", server = "8.8.8.8",
                    country = null, countryName = null) }
                db.nodeDao().insertNodes(batch)
                val rows = withTimeout(60000) {
                    repository.all.first { it.size == 31 && it.all { node -> node.country != null } }
                }
                assertEquals(Node.UNKNOWN_COUNTRY, rows.single { it.id == "old" }.country)
                val codes = rows.filter { it.id != "old" }.map { it.country }.distinct()
                assertEquals(1, codes.size)
                assertNotEquals(Node.UNKNOWN_COUNTRY, codes.single())
            } finally {
                job.cancelAndJoin()
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun upgradeFrom21KeepsBandwidthAndLatestStage() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "results-test-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_21_22).build()
        try {
            val seed = open()
            try {
                seed.openHelper.writableDatabase.apply {
                    execSQL("ALTER TABLE home_node_test_results ADD COLUMN obsoleteMetric REAL")
                    execSQL("""INSERT INTO home_node_test_results VALUES
                        ('old',10,42,12.5,'','','BANDWIDTH',123,1,7)""")
                    version = 21
                }
            } finally {
                seed.close()
            }
            val db = open()
            try {
                val result = requireNotNull(db.nodeDao().getHomeNodeTestResults("old"))
                assertEquals("BANDWIDTH", result.lastTestStage)
                assertEquals(12.5f, result.downloadMbps)
                assertTrue(result.bandwidthLowerBound)
                assertEquals(42, result.urlTestLatency)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun partialWritesDoNotRestartSlowHostOrOverwriteNewerResults() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val job = Job()
        try {
            val repo = NodeRepository { db.nodeDao() }
            val host = "${UUID.randomUUID()}.test"
            val slow = Node("slow", "slow", NodeType.VLESS, host, 443, "")
            val fast = slow.copy(id = "fast", server = "8.8.8.8")
            val calls = java.util.concurrent.atomic.AtomicInteger()
            val release = CompletableDeferred<Unit>()
            db.nodeDao().insertNodes(listOf(fast, slow, slow.copy(id = "alias", port = 80)))
            val lookupPreferences = RegionLookupPreferences(context)
            lookupPreferences.setMethod(RegionLookupMethod.ENTRY_GEOIP)
            NodeLocationSettings(context, CoroutineScope(job), repo, lookupPreferences) {
                if (it == host) {
                    calls.incrementAndGet()
                    release.await()
                }
                listOf(java.net.InetAddress.getByName("8.8.8.8"))
            }.observeChanges()
            withTimeout(60000) {
                val partial = repo.all.first { rows -> rows.any { it.id == "fast" && it.country != null } }
                assertNull(partial.single { it.id == "slow" }.country)
                repo.updateLocations(listOf(slow.copy(country = "JP")))
                db.nodeDao().insertNode(fast.copy(id = "added"))
                delay(350)
                release.complete(Unit)
                val done = repo.all.first { rows -> rows.size == 4 && rows.all { it.country != null } }
                assertEquals("JP", done.single { it.id == "slow" }.country)
                assertEquals(1, calls.get())
            }
        } finally {
            job.cancelAndJoin()
            db.close()
        }
    }

    @Test fun switchingLookupMethodReclassifiesExistingNodes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val job = Job()
        try {
            val preferences = RegionLookupPreferences(context)
            preferences.setMethod(RegionLookupMethod.ENTRY_GEOIP)
            val repository = NodeRepository { db.nodeDao() }
            db.nodeDao().insertNode(
                Node(
                    id = "switch",
                    name = "日本线路",
                    type = NodeType.VLESS,
                    server = "8.8.8.8",
                    port = 443,
                    rawLink = "",
                    country = "GB",
                    countryName = "英国",
                )
            )
            val settings = NodeLocationSettings(context, CoroutineScope(job), repository, preferences)
            settings.observeChanges()
            delay(300)

            settings.setMethod(RegionLookupMethod.NODE_NAME)
            withTimeout(60000) {
                repository.all.first { rows ->
                    rows.single().country == "JP" && rows.single().countryName == "日本"
                }
            }

            settings.setMethod(RegionLookupMethod.ENTRY_GEOIP)
            val geoIpCountry = withTimeout(60000) {
                repository.all.first { rows ->
                    val code = rows.single().country
                    code != null && code != "JP" && code != Node.UNKNOWN_COUNTRY
                }.single().country
            }
            assertNotEquals("JP", geoIpCountry)
        } finally {
            preferencesSetEntryGeoIp(context)
            job.cancelAndJoin()
            db.close()
        }
    }

    private suspend fun preferencesSetEntryGeoIp(context: android.content.Context) {
        RegionLookupPreferences(context).setMethod(RegionLookupMethod.ENTRY_GEOIP)
    }
}
