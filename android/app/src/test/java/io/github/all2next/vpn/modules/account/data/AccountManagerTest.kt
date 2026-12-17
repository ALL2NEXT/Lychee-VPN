package io.github.all2next.vpn.modules.account.data

import android.content.Context
import io.github.all2next.vpn.core.network.auth.BackendAuthInterceptor
import io.github.all2next.vpn.modules.account.data.model.SessionTokens
import io.github.all2next.vpn.modules.connection.session.monitorVpnSession
import java.time.Instant
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import io.github.all2next.vpn.core.network.auth.BackendAuthException
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo
import io.github.all2next.vpn.modules.account.api.AccountDevicesError
import io.github.all2next.vpn.modules.account.api.AccountDevicesState
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.modules.account.data.model.AccountDevicesResponse
import io.github.all2next.vpn.shared.model.BackendSessionRef
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import java.lang.reflect.InvocationTargetException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AccountManagerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences("account_identity", Context.MODE_PRIVATE)

    @Before
    @After
    fun clearPreferences() {
        preferences.edit().clear().commit()
    }

    @Test
    fun legacyGuestSessionIsClearedWithoutChangingDeviceOrOfflineSettings() {
        preferences.edit()
            .putString("account_id", "legacy-uid")
            .putString("account_type", "guest")
            .putString("account_email", "")
            .putLong("traffic_total_total_bytes", 123L)
            .putString("install_id", "existing-install")
            .putBoolean("offline_mode_enabled", true)
            .commit()

        assertNull(AccountManager(context, MemorySessionStorage()).currentAccount())
        assertFalse(preferences.contains("account_id"))
        assertFalse(preferences.contains("traffic_total_total_bytes"))
        assertEquals("existing-install", preferences.getString("install_id", null))
        assertEquals(true, preferences.getBoolean("offline_mode_enabled", false))
    }

    @Test
    fun legacyGuestResponseCannotCreateAnAuthenticatedSession() {
        val manager = AccountManager(context, MemorySessionStorage())
        val persist = AccountManager::class.java.getDeclaredMethod("persistAccount", AccountInfo::class.java)
        persist.isAccessible = true

        for (email in listOf("", "user@example.com")) {
            val error = assertThrows(InvocationTargetException::class.java) {
                persist.invoke(manager, AccountInfo(uid = "legacy-uid", accountType = "guest", email = email))
            }
            assertEquals("account_not_registered", error.cause?.message)
        }
        assertNull(manager.currentAccount())
        assertFalse(preferences.contains("account_id"))
    }

    @Test
    fun savedProfileRequiresMatchingCredentialsAfterRestart() {
        preferences.edit()
            .putString("account_id", "registered-uid")
            .putString("account_type", "formal")
            .putString("account_email", "user@example.com")
            .commit()

        assertNull(AccountManager(context, MemorySessionStorage()).currentAccount())
        assertEquals("registered-uid", preferences.getString("account_id", null))
        val expiry = System.currentTimeMillis() + 60_000L
        val stored = StoredSession(AppConfig.BACKEND_URL, "registered-uid", "r".repeat(43), expiry, expiry)
        val restored = AccountManager(context, MemorySessionStorage(stored))
        assertEquals("registered-uid", restored.currentAccount()?.uid)
        assertEquals("registered-uid", restored.requestSession()?.uid)
    }

    @Test
    fun deviceListCacheIsClearedForOfflineModeAndAccountChanges() {
        preferences.edit()
            .putString("account_id", "first-uid")
            .putString("account_type", "formal")
            .putString("account_email", "first@example.com")
            .commit()
        val manager = AccountManager(context, MemorySessionStorage())
        val cached = AccountDevicesState(
            accountUid = "first-uid",
            devices = listOf(AccountDeviceInfo(id = 7L, brand = "Test", model = "Phone")),
            isLoaded = true
        )
        setCachedDevices(manager, cached)

        manager.setOfflineMode(true)
        assertEquals(AccountDevicesState(), manager.accountDevices.value)

        manager.setOfflineMode(false)
        setCachedDevices(manager, cached)
        val persist = AccountManager::class.java.getDeclaredMethod("persistAccount", AccountInfo::class.java)
        persist.isAccessible = true
        persist.invoke(manager, AccountInfo(uid = "second-uid", email = "second@example.com"))

        assertEquals(AccountDevicesState(), manager.accountDevices.value)
    }

    @Test
    fun deviceListKeepsOnlyTheCurrentSession() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(deviceResponse("""
                {"ok":true,"devices":[
                    {"id":10,"lastSeenAt":"2026-12-05T00:00:00Z"},
                    {"id":0},
                    {"id":12,"lastSeenAt":"2026-12-06T00:00:00Z"},
                    null,
                    {"id":11,"isCurrentDevice":true,"lastSeenAt":"2026-12-01T00:00:00Z"},
                    {"id":12,"lastSeenAt":"2026-12-01T00:00:00Z"}
                ]}
            """.trimIndent()))
            val manager = managerForDevices(server)

            val devices = manager.refreshAccountDevices().getOrThrow()

            assertEquals(listOf(11L), devices.map { it.id })
            assertEquals(listOf(11L), devices.filter { it.isCurrentDevice }.map { it.id })
            assertEquals(AccountDevicesState(
                accountUid = "devices-uid", devices = devices,
                isLoaded = true
            ),
                manager.accountDevices.value)
            assertEquals(devices, manager.refreshAccountDevices().getOrThrow())
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun deviceListRejectsMissingCurrentDeviceAndKeepsSpecificFailure() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(deviceResponse("""{"ok":true,"devices":[{"id":0,"isCurrentDevice":true},{"id":17}]}"""))
            val manager = managerForDevices(server)

            val error = manager.refreshAccountDevices().exceptionOrNull() as BackendAuthException

            assertEquals("current_device_missing", error.code)
            assertEquals(AccountDevicesState(accountUid = "devices-uid", error = AccountDevicesError.CURRENT_DEVICE_MISSING),
                manager.accountDevices.value)
        }
    }

    @Test
    fun malformedResponsesAndHttpErrorsHaveDistinctDeviceListCategories() = runBlocking {
        MockWebServer().use { server ->
            val manager = managerForDevices(server)
            val failures = listOf(
                deviceResponse("""{"ok":true,"devices":{}}""") to AccountDevicesError.INVALID_RESPONSE,
                deviceResponse("""{"ok":true}""") to AccountDevicesError.INVALID_RESPONSE,
                deviceResponse("""{"error":"access_token_required"}""", 401) to AccountDevicesError.SESSION_REQUIRED,
                deviceResponse("""{"error":"device_banned"}""", 403) to AccountDevicesError.ACCESS_DENIED,
                deviceResponse("{}", 503) to AccountDevicesError.REQUEST_FAILED
            )
            for ((response, category) in failures) {
                server.enqueue(response)
                assertTrue(manager.refreshAccountDevices().isFailure)
                assertEquals(category, manager.accountDevices.value.error)
                assertFalse(manager.accountDevices.value.isLoading)
            }
        }
    }

    @Test
    fun deviceListTypeErrorWithoutAnExceptionMessageStillEndsLoading() = runBlocking {
        MockWebServer().use { server ->
            val manager = managerForDevices(server) { api ->
                object : AccountApi by api {
                    override suspend fun getAccountDevices(session: BackendSessionRef): Response<AccountDevicesResponse> =
                        throw ClassCastException()
                }
            }

            val error = manager.refreshAccountDevices().exceptionOrNull()

            assertTrue(error is ClassCastException)
            assertNull(error?.message)
            assertEquals(AccountDevicesError.INVALID_RESPONSE, manager.accountDevices.value.error)
            assertFalse(manager.accountDevices.value.isLoading)
        }
    }

    @Test
    fun deviceListTimeoutPublishesErrorAndAllowsRetry() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val manager = managerForDevices(server)

            val error = manager.refreshAccountDevices(timeoutMs = 5_000L).exceptionOrNull()

            assertTrue(error is SocketTimeoutException)
            assertEquals(AccountDevicesError.TIMEOUT, manager.accountDevices.value.error)
            assertFalse(manager.accountDevices.value.isLoading)

            server.enqueue(deviceResponse(oneCurrentDevice))
            assertEquals(listOf(17L), manager.refreshAccountDevices(force = true).getOrThrow().map { it.id })
            assertNull(manager.accountDevices.value.error)
        }
    }

    @Test
    fun cancelledDeviceListReleasesLoadingWithoutReportingAnError() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val manager = managerForDevices(server)

            val request = async(start = CoroutineStart.UNDISPATCHED) { manager.refreshAccountDevices() }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertTrue(manager.accountDevices.value.isLoading)
            request.cancelAndJoin()

            assertTrue(request.isCancelled)
            assertEquals(AccountDevicesState(accountUid = "devices-uid"), manager.accountDevices.value)
        }
    }

    @Test
    fun lateDeviceListDoesNotRepopulateStateAfterClearing() = runBlocking {
        MockWebServer().use { server ->
            val releaseResponse = CountDownLatch(1)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (releaseResponse.await(5, TimeUnit.SECONDS)) deviceResponse(oneCurrentDevice)
                    else MockResponse().setResponseCode(504)
            }
            val manager = managerForDevices(server)

            val request = async(start = CoroutineStart.UNDISPATCHED) { manager.refreshAccountDevices() }
            try {
                assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                manager.clearAccountDevices()
            } finally {
                releaseResponse.countDown()
            }

            val error = request.await().exceptionOrNull() as BackendAuthException
            assertEquals("account_changed", error.code)
            assertEquals(AccountDevicesState(), manager.accountDevices.value)
        }
    }

    @Test
    fun revokedSessionStopsVpnAndClearsCredentialsWhileOutageKeepsLogin() = runBlocking {
        MockWebServer().use { server ->
            val backend = AppConfig.BACKEND_URL.trimEnd('/')
            val base = (backend + "/").toHttpUrl()
            val storage = MemorySessionStorage()
            lateinit var api: AccountApi
            val manager = AccountManager(context, storage) { api }
            val sessions = AccountManager::class.java.getDeclaredField("sessions").apply {
                isAccessible = true
            }.get(manager) as SessionRepository
            val expiry = Instant.now().plusSeconds(3600).toString()
            sessions.install(backend, "vpn-owner", SessionTokens(
                "a".repeat(43), "r".repeat(43), "Bearer", 900, expiry, expiry
            )) { preferences.edit().putString("account_id", "vpn-owner").commit() }
            val owner = manager.requestSession()!!
            val client = OkHttpClient.Builder()
                .addInterceptor(BackendAuthInterceptor(base, { backend }) { sessions })
                .addInterceptor { chain ->
                    chain.proceed(chain.request().newBuilder().url(server.url("/api/account/sync")).build())
                }.build()
            api = Retrofit.Builder().baseUrl(base).client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(AccountApi::class.java)
            server.enqueue(deviceResponse("""{"error":"unavailable"}""", 503))
            assertTrue(manager.syncCurrentAccount().isFailure)
            assertTrue(manager.requestSession() === owner)
            assertNotNull(storage.saved)
            server.enqueue(deviceResponse("""{"error":"session_revoked"}""", 401))
            var disconnects = 0
            withTimeout(5000) { monitorVpnSession(manager, owner) { disconnects++ } }
            assertEquals(1, disconnects)
            assertEquals(2, server.requestCount)
            assertEquals("session_revoked", manager.sessionStatus.value.loginReason)
            assertNull(manager.requestSession())
            assertNull(manager.accountInfo.value)
            assertNull(storage.saved)
            assertFalse(preferences.contains("account_id"))
            assertThrows(BackendAuthException::class.java) { sessions.accessToken(owner) }
            Unit
        }
    }

    private fun managerForDevices(server: MockWebServer, wrapApi: (AccountApi) -> AccountApi = { it }): AccountManager {
        preferences.edit().putString("account_id", "devices-uid").putString("account_type", "formal")
            .putString("account_email", "devices@example.com").commit()
        val expiry = System.currentTimeMillis() + 60_000L
        val stored = StoredSession(AppConfig.BACKEND_URL, "devices-uid", "r".repeat(43), expiry, expiry)
        val api = wrapApi(Retrofit.Builder().baseUrl(server.url("/")).addConverterFactory(GsonConverterFactory.create())
            .build().create(AccountApi::class.java))
        return AccountManager(context, MemorySessionStorage(stored)) { api }
    }

    private fun deviceResponse(body: String, status: Int = 200) = MockResponse().setResponseCode(status)
        .setHeader("Content-Type", "application/json").setBody(body)

    private val oneCurrentDevice = """{"ok":true,"devices":[{"id":17,"isCurrentDevice":true}]}"""

    private fun setCachedDevices(manager: AccountManager, state: AccountDevicesState) {
        val field = AccountManager::class.java.getDeclaredField("_accountDevices")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(manager) as MutableStateFlow<AccountDevicesState>).value = state
    }
}
