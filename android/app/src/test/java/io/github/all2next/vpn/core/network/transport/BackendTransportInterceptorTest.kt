package io.github.all2next.vpn.core.network.transport

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.network.auth.BackendAuthInterceptor
import io.github.all2next.vpn.core.network.auth.BackendSessionAccess
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo
import io.github.all2next.vpn.modules.account.data.AccountApi
import io.github.all2next.vpn.modules.account.data.model.LoginDeviceSelectionRequest
import io.github.all2next.vpn.shared.model.BackendSessionRef
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException

class BackendTransportInterceptorTest {
    private class Crypto : TransportCrypto {
        val plaintexts = mutableListOf<JsonObject>()
        var created = 0
        var closed = 0
        var reject = false
        override fun create(publicKey: ByteArray): TransportSession {
            created++
            return object : TransportSession {
                override fun seal(plaintext: ByteArray): ByteArray {
                    plaintexts.add(JsonParser.parseString(plaintext.toString(Charsets.UTF_8)).asJsonObject)
                    return "opaque-request".toByteArray()
                }
                override fun open(packet: ByteArray): ByteArray {
                    if (reject) throw IOException("invalid authentication tag")
                    return packet // HTTP behavior is tested independently of native/WebCrypto interop.
                }
                override fun close() { closed++ }
            }
        }
    }

    private fun client(backend: () -> String, crypto: Crypto) = OkHttpClient.Builder()
        .addInterceptor(BackendTransportInterceptor(backend, crypto, { 123456789L }))
        .addNetworkInterceptor(TransportDestinationGuard(backend)).build()

    private fun key() = MockResponse().setHeader("Content-Type", "application/pkix-key").setBody("test-public-key")

    private fun encrypted(body: String, status: Int = 200) = MockResponse()
        .setHeader("Content-Type", "application/vnd.secure-transport.v1")
        .setBody(JsonObject().apply {
            addProperty("status", status)
            add("headers", JsonArray().apply {
                add(JsonArray().apply { add("content-type"); add("text/plain; charset=utf-8") })
                add(JsonArray().apply { add("subscription-userinfo"); add("upload=1; download=2") })
            })
            addProperty("body", body.toByteArray().toByteString().base64())
        }.toString())

    @Test fun loginDeviceChallengeCompletionIsUnauthenticatedButStillEncrypted() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(key())
            server.enqueue(encrypted("{\"ok\":false}"))
            val base = server.url("/")
            val backend = base.toString().trimEnd('/')
            val crypto = Crypto()
            val client = client({ backend }, crypto).newBuilder()
                .apply {
                    interceptors().add(0, BackendAuthInterceptor(base, { backend }) { null })
                }
                .build()
            val api = Retrofit.Builder().baseUrl(base).client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(AccountApi::class.java)
            val request = LoginDeviceSelectionRequest(
                challengeToken = "c".repeat(43),
                selectedDeviceRowIds = listOf(12L),
                appVersion = "4.1.0",
                brand = "Google",
                model = "Pixel",
                androidVersion = "16",
                androidSdk = 36
            )

            val response = api.completeLoginChallenge(backend + "/api/account/login/complete", request)

            assertEquals(200, response.code())
            assertFalse(response.body()!!.ok)
            assertEquals("/api/account/login/complete", crypto.plaintexts.single()["path"].asString)
            val wrappedBody = crypto.plaintexts.single()["body"].asString.decodeBase64()!!.utf8()
            assertEquals("c".repeat(43), JsonParser.parseString(wrappedBody)
                .asJsonObject["challengeToken"].asString)
            assertFalse(crypto.plaintexts.single().has("authorization"))
            assertNull(server.takeRequest().getHeader("Authorization"))
            assertNull(server.takeRequest().getHeader("Authorization"))
        }
    }

    @Test fun queryAndBodyAreWrappedAndAuthenticatedBusinessErrorsAreRestored() {
        MockWebServer().use { server ->
            server.enqueue(key())
            server.enqueue(encrypted("invalid_device_id", 400))
            val crypto = Crypto()
            val client = client({ server.url("/").toString() }, crypto)
            val request = Request.Builder().url(server.url("/api/account/register?deviceId=private-device"))
                .post("password=private-password".toRequestBody()).build()
            client.newCall(request).execute().use { response ->
                assertEquals(400, response.code)
                assertEquals(request.url, response.request.url)
                assertEquals("invalid_device_id", response.body!!.string())
                assertEquals("upload=1; download=2", response.header("subscription-userinfo"))
            }
            val keyRequest = server.takeRequest()
            assertEquals("/api/transport/key", keyRequest.path)
            assertEquals("Lychee", keyRequest.getHeader("User-Agent"))
            val transmitted = server.takeRequest()
            assertEquals("/api/transport", transmitted.path)
            assertEquals("POST", transmitted.method)
            assertEquals("Lychee", transmitted.getHeader("User-Agent"))
            assertEquals("application/vnd.secure-transport.v1", transmitted.getHeader("Content-Type"))
            assertEquals("application/vnd.secure-transport.v1", transmitted.getHeader("Accept"))
            assertEquals("opaque-request", transmitted.body.readUtf8())
            val plain = crypto.plaintexts.single()
            assertEquals("/api/account/register?deviceId=private-device", plain.get("path").asString)
            assertEquals("POST", plain.get("method").asString)
            assertEquals(1, crypto.closed)
        }
    }

    @Test fun retrofitDeviceListUsesSessionTagAndDecodesEncryptedTypedRows() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(key())
            server.enqueue(encrypted("""
                {"ok":true,"devices":[
                    {"id":17,"brand":"Google","model":"Pixel","androidVersion":"16","androidSdk":36,
                     "appVersion":"4.0.1","lastSeenAt":"2026-12-06T20:10:00+08:00","isCurrentDevice":true},
                    {"id":18,"isCurrentDevice":false}
                ]}
            """.trimIndent()))
            val base = server.url("/")
            val backend = base.toString().trimEnd('/')
            val expectedSession = BackendSessionRef(backend, "fixture-account")
            val token = "a".repeat(43)
            val sessions = object : BackendSessionAccess {
                override fun accessToken(session: BackendSessionRef, rejectedToken: String?): String {
                    assertSame(expectedSession, session)
                    assertNull(rejectedToken)
                    return token
                }
                override fun checkCurrent(session: BackendSessionRef) = assertSame(expectedSession, session)
                override fun invalidate(session: BackendSessionRef, reason: String) = fail("unexpected invalidation")
                override fun backendChanged() = Unit
            }
            val crypto = Crypto()
            val client = client({ backend }, crypto).newBuilder()
                .apply { interceptors().add(0, BackendAuthInterceptor(base, { backend }) { sessions }) }
                .build()
            val api = Retrofit.Builder().baseUrl(base).client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(AccountApi::class.java)

            val response = api.getAccountDevices(expectedSession)

            assertEquals(200, response.code())
            assertTrue(response.body()!!.ok)
            assertEquals(listOf(
                AccountDeviceInfo(17, "Google", "Pixel", "16", 36, "4.0.1", "2026-12-06T20:10:00+08:00", true),
                AccountDeviceInfo(id = 18)
            ), response.body()?.devices)
            val businessRequest = crypto.plaintexts.single()
            assertEquals("POST", businessRequest["method"].asString)
            assertEquals("/api/account/devices", businessRequest["path"].asString)
            assertEquals("", businessRequest["body"].asString)
            assertTrue(businessRequest["authorization"].asString == "Bearer $token")
            val keyRequest = server.takeRequest()
            val outerRequest = server.takeRequest()
            assertEquals("/api/transport/key", keyRequest.path)
            assertEquals("/api/transport", outerRequest.path)
            assertEquals("application/vnd.secure-transport.v1", outerRequest.getHeader("Content-Type"))
            assertNull(keyRequest.getHeader("Authorization"))
            assertNull(outerRequest.getHeader("Authorization"))
            assertEquals("opaque-request", outerRequest.body.readUtf8())
        }
    }

    @Test fun publicKeyIsCachedAndGetRequestsAlsoCarryAnEncryptedPayload() {
        MockWebServer().use { server ->
            server.enqueue(key())
            repeat(2) { server.enqueue(encrypted("subscription")) }
            val crypto = Crypto()
            val client = client({ server.url("/").toString() }, crypto)
            repeat(2) {
                client.newCall(Request.Builder().url(server.url("/api/subscription/1?deviceId=secret")).build())
                    .execute().close()
            }
            assertEquals(3, server.requestCount)
            assertTrue(crypto.plaintexts.all { it.get("method").asString == "GET" && it.get("body").asString == "" })
            assertEquals(2, crypto.closed)
        }
    }

    @Test fun plaintextResponseAndInvalidTagFailWithoutSendingTheBusinessRequestAgain() {
        for (badTag in listOf(false, true)) MockWebServer().use { server ->
            server.enqueue(key())
            server.enqueue(if (badTag) encrypted("bad") else MockResponse().setBody("plaintext"))
            val crypto = Crypto().apply { reject = badTag }
            val client = client({ server.url("/").toString() }, crypto)
            expectFailure { client.newCall(Request.Builder().url(server.url("/api/client")).build()).execute().close() }
            assertEquals(2, server.requestCount)
            assertEquals(1, crypto.closed)
        }
    }

    @Test fun keyFailureNeverSendsCredentials() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))
            val crypto = Crypto()
            val client = client({ server.url("/").toString() }, crypto)
            expectFailure {
                client.newCall(Request.Builder().url(server.url("/api/account/login"))
                    .post("password=secret".toRequestBody()).build()).execute().close()
            }
            assertEquals(1, server.requestCount)
            assertEquals(0, crypto.created)
            assertEquals("/api/transport/key", server.takeRequest().path)
        }
    }

    @Test fun redirectsCannotForwardKeyOrEncryptedRequestToAnotherPath() {
        for (keyRedirect in listOf(true, false)) MockWebServer().use { server ->
            if (!keyRedirect) server.enqueue(key())
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/stolen")))
            val crypto = Crypto()
            val client = client({ server.url("/").toString() }, crypto)
            expectFailure { client.newCall(Request.Builder().url(server.url("/api/client")).build()).execute().close() }
            assertEquals(if (keyRedirect) 1 else 2, server.requestCount)
        }
    }

    @Test fun externalSubscriptionsAndOtherPortsKeepTheirExistingProtocol() {
        MockWebServer().use { backend -> MockWebServer().use { thirdParty ->
            backend.enqueue(MockResponse().setBody("same-origin-external-subscription"))
            thirdParty.enqueue(MockResponse().setBody("other-port-subscription"))
            val crypto = Crypto()
            val client = client({ backend.url("/").toString() }, crypto)
            for (url in listOf(backend.url("/external/sub"), thirdParty.url("/api/subscription/1"))) {
                client.newCall(Request.Builder().url(url).build()).execute().close()
            }
            assertEquals("/external/sub", backend.takeRequest().path)
            assertEquals("/api/subscription/1", thirdParty.takeRequest().path)
            assertEquals(0, crypto.created)
        } }
    }

    @Test fun thirdPartyRedirectCannotEnterBackendWithAnUnencryptedRequest() {
        MockWebServer().use { backend -> MockWebServer().use { thirdParty ->
            thirdParty.enqueue(MockResponse().setResponseCode(302)
                .setHeader("Location", backend.url("/api/client?deviceId=private")))
            val crypto = Crypto()
            val client = client({ backend.url("/").toString() }, crypto)
            expectFailure {
                client.newCall(Request.Builder().url(thirdParty.url("/subscription")).build()).execute().close()
            }
            assertEquals(0, backend.requestCount)
            assertEquals(0, crypto.created)
        } }
    }

    @Test fun switchingBackendDoesNotReuseThePreviousServersKey() {
        MockWebServer().use { first -> MockWebServer().use { second ->
            for (server in listOf(first, second)) { server.enqueue(key()); server.enqueue(encrypted("ok")) }
            var backend = first.url("/").toString()
            val client = client({ backend }, Crypto())
            client.newCall(Request.Builder().url(first.url("/api/client")).build()).execute().close()
            backend = second.url("/").toString()
            client.newCall(Request.Builder().url(second.url("/api/client")).build()).execute().close()
            assertEquals(2, first.requestCount)
            assertEquals(2, second.requestCount)
        } }
    }

    @Test fun decrypted401TriggersOneRefreshAndOneFreshEncryptedRetry() {
        MockWebServer().use { server ->
            server.enqueue(key())
            server.enqueue(encrypted("""{"error":"access_token_expired"}""", 401))
            server.enqueue(encrypted("""{"ok":true}""")) // Refresh call
            server.enqueue(encrypted("""{"error":"invalid_access_token"}""", 401))
            val crypto = Crypto()
            val backendUrl = server.url("/").toString().trimEnd('/')
            val session = BackendSessionRef(backendUrl, "owner")
            val old = "a".repeat(43)
            val rotated = "b".repeat(43)
            var refreshCount = 0
            lateinit var client: OkHttpClient
            val tokens = object : BackendSessionAccess {
                override fun accessToken(session: BackendSessionRef, rejectedToken: String?): String {
                    if (rejectedToken == null) return old
                    assertEquals(old, rejectedToken)
                    refreshCount++
                    val refresh = Request.Builder().url(server.url("/api/account/refresh"))
                        .post("""{"refreshToken":"fixture"}""".toRequestBody()).build()
                    client.newCall(refresh).execute().use { assertTrue(it.isSuccessful) }
                    return rotated
                }
                override fun checkCurrent(session: BackendSessionRef) = Unit
                override fun invalidate(session: BackendSessionRef, reason: String) = fail("unexpected invalidation")
                override fun backendChanged() = Unit
            }
            client = client({ backendUrl }, crypto).newBuilder()
                .apply { interceptors().add(0, BackendAuthInterceptor(server.url("/"), { backendUrl }) { tokens }) }
                .build()
            val request = Request.Builder().url(server.url("/api/client"))
                .tag(BackendSessionRef::class.java, session).build()
            client.newCall(request).execute().use { response ->
                assertEquals(401, response.code)
                assertNull(response.request.header("Authorization"))
            }
            assertEquals(1, refreshCount)
            assertEquals(3, crypto.created)
            assertEquals(3, crypto.closed)
            assertEquals(listOf("/api/client", "/api/account/refresh", "/api/client"),
                crypto.plaintexts.map { it["path"].asString })
            assertEquals("Bearer $old", crypto.plaintexts[0]["authorization"].asString)
            assertFalse(crypto.plaintexts[1].has("authorization"))
            assertEquals("Bearer $rotated", crypto.plaintexts[2]["authorization"].asString)
            repeat(4) { assertNull(server.takeRequest().getHeader("Authorization")) }
        }
    }

    @Test fun ordinary401DoesNotRefreshAndTaggedCallsAreBlockedOnOtherOrigins() {
        MockWebServer().use { server -> MockWebServer().use { external ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = if (request.path == "/api/transport/key") {
                    key()
                } else {
                    encrypted("""{"error":"invalid_account_password"}""", 401)
                }
            }
            val backendUrl = server.url("/").toString().trimEnd('/')
            val session = BackendSessionRef(backendUrl, "owner")
            val tokens = object : BackendSessionAccess {
                override fun accessToken(session: BackendSessionRef, rejectedToken: String?): String {
                    assertNull(rejectedToken)
                    return "a".repeat(43)
                }
                override fun checkCurrent(session: BackendSessionRef) = Unit
                override fun invalidate(session: BackendSessionRef, reason: String) = fail("unexpected invalidation")
                override fun backendChanged() = Unit
            }
            val client = client({ backendUrl }, Crypto()).newBuilder()
                .apply { interceptors().add(0, BackendAuthInterceptor(server.url("/"), { backendUrl }) { tokens }) }
                .build()
            val request = Request.Builder().url(server.url("/api/account/delete"))
                .tag(BackendSessionRef::class.java, session).post("{}".toRequestBody()).build()
            client.newCall(request).execute().use { assertEquals(401, it.code) }
            assertEquals(2, server.requestCount)
            expectFailure {
                client.newCall(request.newBuilder().url(external.url("/api/account/delete")).build()).execute().close()
            }
            assertEquals(0, external.requestCount)
        } }
    }

    private fun expectFailure(block: () -> Unit) {
        try { block(); fail("Expected encrypted transport failure") } catch (_: IOException) { }
    }
}
