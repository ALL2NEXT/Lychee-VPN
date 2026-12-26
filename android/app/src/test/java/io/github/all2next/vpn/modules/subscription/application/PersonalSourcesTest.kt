package io.github.all2next.vpn.modules.subscription.application

import android.app.Application
import androidx.room.Room
import io.github.all2next.vpn.core.database.AppDatabase
import io.github.all2next.vpn.modules.node.api.NodeSourceSelection
import io.github.all2next.vpn.modules.subscription.SubscriptionApi
import io.github.all2next.vpn.modules.subscription.SubscriptionParser
import io.github.all2next.vpn.modules.subscription.api.*
import io.github.all2next.vpn.modules.subscription.data.PersonalSource
import io.github.all2next.vpn.modules.subscription.data.PersonalSourceStore
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionImportService
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class PersonalSourcesTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val store = PersonalSourceStore { db.nodeDao() }
    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val server = MockWebServer()
    private val api = Retrofit.Builder().baseUrl(server.url("/")).build().create(SubscriptionApi::class.java)
    private val parser = SubscriptionParser { api }
    private val uri = "vless://11111111-1111-1111-1111-111111111111@node.example:443#one"
    private val second = uri.replace("node.example", "two.example")
    private var selected = ""
    private val selection = object : NodeSourceSelection {
        override suspend fun chooseImportedSource(groupId: String) { selected = groupId }
        override suspend fun readStoredGroupId() = selected
        override suspend fun clearRemovedNode(nodeId: String) = Unit
        override suspend fun clearRemovedOfficialSource(sourceId: String, removedNodeIds: Set<String>) = Unit
        override suspend fun clearRemovedPersonalSource(groupId: String, previouslySelectedGroupId: String?) = Unit
    }
    private val sources = PersonalSources(
        scope, selection, store, SubscriptionImportService(parser),
        { true }, MutableStateFlow(false), MutableStateFlow(null)
    )

    @After fun close() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        db.close()
        server.shutdown()
    }

    private suspend fun <T> result(start: ((T) -> Unit) -> Unit): T {
        val done = CompletableDeferred<T>()
        start { done.complete(it) }
        return withTimeout(15000) { done.await() }
    }

    private suspend fun append(id: String, text: String) = result<Pair<SubscriptionGroupNodeImportResult, Int>> { done ->
        sources.importNodes(id, text) { status, count -> done(status to count) }
    }

    private suspend fun refresh(id: String) = result<SubscriptionGroupRefreshResult> {
        sources.refreshUserSubscriptionGroup(id, it)
    }

    @Test fun blankNamesUseFreshStoredNamesAndManualDuplicatesStayUnchanged() = runBlocking {
        for (expected in listOf("普通分组", "普通分组 2", "普通分组 3")) {
            assertEquals(GroupSaveResult.SAVED, result<GroupSaveResult> { sources.createGroup(GroupSettings(" "), it) })
            assertEquals(expected, store.read(selected)?.name)
        }
        assertEquals(GroupSaveResult.SAVED, result<GroupSaveResult> { sources.createGroup(GroupSettings("普通分组"), it) })
        assertEquals("普通分组", store.read(selected)?.name)
        assertEquals(0, server.requestCount)
    }

    @Test fun sameResponseNamesAndRefresh() = runBlocking {
        val url = server.url("/random-secret-path?token=private").toString()
        val body = Base64.getEncoder().encodeToString("# profile-title: 正文\n$uri".toByteArray())
        suspend fun create(
            expected: String, fragment: String = "", header: String = "", file: String = "",
            name: String = "", content: String = body
        ) {
            server.enqueue(MockResponse().addHeader("PrOfILe-TiTle", header)
                .addHeader("content-disposition", file).setBody(content))
            val settings = GroupSettings(name, SubscriptionSettings(url + fragment))
            val before = server.requestCount
            assertEquals(GroupSaveResult.SAVED, result<GroupSaveResult> { sources.createGroup(settings, it) })
            assertEquals(before + 1, server.requestCount)
            assertEquals(expected, store.read(selected)?.name)
            assertEquals(expected, store.nodes(selected).single().subscriptionSourceName)
        }
        val file = "attachment; filename=Other.yaml; filename*=UTF-8''%E4%B8%AD%E6%96%87.yaml"
        val title = "base64:" + Base64.getEncoder().encodeToString("标题".toByteArray())
        create("手动", "#Fragment", title, file, " 手动 ")
        create("中文+VIP", "#%E4%B8%AD%E6%96%87+VIP", title, file)
        create("标题", header = title, file = file)
        create("中文", file = file)
        create("Other", file = file.replace("%E4", "%ZZ"))
        create("正文", "#token=private", "base64:!!!", "attachment; filename=config.yaml")
        create("标题 2", content = "# profile-title: $title\n$uri")
        create("正文 2")
        server.enqueue(MockResponse().addHeader("profile-title", "Changed").setBody(uri))
        assertEquals(SubscriptionGroupRefreshResult.REFRESHED, refresh(selected))
        assertEquals("正文 2", store.read(selected)?.name)
        create(server.hostName, "#0123456789abcdef0123456789abcdef", "%FF", "filename=download.txt", content = uri)
    }

    @Test fun emptyGroupMixedImportAndDuplicates() = runBlocking {
        assertEquals(GroupSaveResult.SAVED, result<GroupSaveResult> { sources.createGroup(GroupSettings(" Local "), it) })
        val id = selected
        assertEquals("Local", store.read(id)?.name)
        assertEquals(0, store.summaries.first().single().nodeCount)
        assertEquals(SubscriptionGroupRefreshResult.INVALID, refresh(id))
        val encoded = Base64.getEncoder().encodeToString(second.toByteArray())
        val mixed = "description\n$uri\n$encoded\n$uri\nhttps://example.org/sub"
        assertEquals(SubscriptionGroupNodeImportResult.IMPORTED to 2, append(id, mixed))
        assertEquals(SubscriptionGroupNodeImportResult.ALREADY_EXISTS to 0, append(id, mixed))
        assertEquals(SubscriptionGroupNodeImportResult.INVALID to 0, append(id, "bad\nhttps://example.org/sub"))
        assertEquals(SubscriptionGroupNodeImportResult.NOT_FOUND to 0, append("missing", uri))
        assertEquals(2, store.nodes(id).size)
        assertEquals(1, store.summaries.first().size)
        assertEquals(0, server.requestCount)
    }

    @Test fun legacyLocalGroupKeepsIdentityAndOrder() = runBlocking {
        store.create(PersonalSource("a", "old", "SUBSCRIPTION", createdAt = 1), emptyList())
        store.create(PersonalSource("b", "other", createdAt = 2), emptyList())
        withContext(Dispatchers.IO) {
            db.openHelper.writableDatabase.execSQL("UPDATE node_groups SET sortOrder = -1 WHERE id = 'b'")
        }
        append("a", uri)
        val node = store.nodes("a").single()
        assertEquals(GroupSaveResult.SAVED, result<GroupSaveResult> { sources.updateGroup("a", GroupSettings("new"), it) })
        assertEquals(LocalGroupNodeEditResult.UPDATED, result<LocalGroupNodeEditResult> {
            sources.updateLocalGroupNode("a", node.id, "edited", "", it)
        })
        assertEquals("edited", store.nodes("a").single().name)
        assertEquals(listOf("imported:b", "imported:a"), store.summaries.first().map { it.id })
        assertEquals("new", store.read("a")?.name)
        assertEquals(node.id, store.nodes("a").single().id)
        assertEquals(SubscriptionGroupRefreshResult.INVALID, refresh("a"))
    }

    @Test fun createSubscriptionUsesExplicitNameAndKeepsDuplicates() = runBlocking {
        val options = SubscriptionSettings(server.url("/feed").toString(), PersonalSourceUserAgentMode.CUSTOM, "agent")
        val settings = GroupSettings("My group", options)
        server.enqueue(MockResponse().setResponseCode(503))
        assertEquals(GroupSaveResult.FETCH_FAILED, result<GroupSaveResult> { sources.createGroup(settings, it) })
        assertTrue(store.summaries.first().isEmpty())
        server.enqueue(MockResponse().setBody("$uri\n$uri\n$second"))
        assertEquals(GroupSaveResult.SAVED, result<GroupSaveResult> { sources.createGroup(settings, it) })
        assertEquals("My group", store.summaries.first().single().name)
        val downloaded = store.nodes(selected)
        assertEquals(listOf(uri, uri, second), downloaded.map { it.getRawLinkPlain() })
        assertEquals(3, downloaded.map { it.id }.distinct().size)
    }

    @Test fun subscriptionSettingsAndFailureAreIsolated() = runBlocking {
        val options = SubscriptionSettings(server.url("/feed").toString(), PersonalSourceUserAgentMode.CUSTOM,
            "custom-agent")
        val settings = GroupSettings("chosen", options)
        assertNull(settings.copy(subscription = options.copy(url = "$uri\nhttps://other.example")).prepare("x", null))
        assertNull(settings.copy(subscription = options.copy(customUserAgent = " ")).prepare("x", null))
        val group = settings.prepare("x", null)!!
        assertEquals("SUBSCRIPTION", group.type)
        store.create(group, emptyList())
        store.create(PersonalSource("y", "untouched"), emptyList())
        append("y", uri)
        val untouched = store.nodes("y")
        assertEquals(GroupSaveResult.SAVED, result<GroupSaveResult> { sources.updateGroup("x", settings, it) })
        assertEquals(SubscriptionGroupNodeImportResult.NOT_FOUND to 0, append("x", uri))
        server.enqueue(MockResponse().setBody("$uri\n$uri").addHeader("Subscription-Userinfo", "total=456"))
        assertEquals(SubscriptionGroupRefreshResult.REFRESHED, refresh("x"))
        assertEquals("custom-agent", server.takeRequest().getHeader("User-Agent"))
        val before = store.nodes("x")
        assertEquals(2, before.map { it.id }.distinct().size)
        server.enqueue(MockResponse().setBody("$uri\n$uri").addHeader("Subscription-Userinfo", "total=456"))
        assertEquals(SubscriptionGroupRefreshResult.REFRESHED, refresh("x"))
        assertEquals(before.map { it.id }, store.nodes("x").map { it.id })
        assertEquals(456L, store.read("x")?.subscriptionTotalBytes)
        server.enqueue(MockResponse().setResponseCode(503))
        assertEquals(SubscriptionGroupRefreshResult.FETCH_FAILED, refresh("x"))
        assertEquals(before, store.nodes("x"))
        assertEquals(untouched, store.nodes("y"))
        assertEquals(2, store.summaries.first().size)
    }

    @Test fun remoteReorderRetainsLegacyIdsAndManualNodes() {
        val group = PersonalSource("a", "feed", "SUBSCRIPTION", "https://feed.example")
        val nodes = parser.parseSubscription("$uri\n$second")
        val manual = nodes.first().copy(id = "a_00000000-1111-2222-3333-444444444444", rawLink = "manual")
        val old = listOf(nodes[0].copy(id = "a_0"), nodes[1].copy(id = "a_1"), manual)
        val refreshed = group.refreshNodes(old, nodes.reversed())
        assertEquals(listOf("a_1", "a_0", manual.id), refreshed.map { it.id })
        assertEquals(manual.id, group.refreshNodes(refreshed, nodes.take(1)).last().id)
    }
}
