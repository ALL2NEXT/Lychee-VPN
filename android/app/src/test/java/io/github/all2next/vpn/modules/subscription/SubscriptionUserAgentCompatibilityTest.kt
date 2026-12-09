package io.github.all2next.vpn.modules.subscription

import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.security.api.OfficialSecurityAssessment
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import retrofit2.Retrofit

@RunWith(RobolectricTestRunner::class)
class SubscriptionUserAgentCompatibilityTest {
    private val validSubscription =
        "vless://11111111-1111-1111-1111-111111111111@node.example:443#test-node"

    @Test
    fun automaticModeSendsAllSevenAgentsInOrderThroughTheGlobalInterceptor() = runBlocking {
        val expectedAutomatic = listOf(
            "NekoBox/Android/1.4.2 (Prefer ClashMeta Format)",
            "sing-box/1.15.0",
            "Singbox/1.14",
            "clash-meta",
            "v2rayN/7.8.2",
            "Throne/1.0.0",
            "sing-box/1.14.0"
        )
        assertEquals(expectedAutomatic, ThirdPartySubscriptionUserAgents.automatic)

        MockWebServer().use { server ->
            expectedAutomatic.dropLast(1).forEach {
                server.enqueue(MockResponse().setResponseCode(503))
            }
            server.enqueue(MockResponse().setBody(validSubscription))

            val backendUrl = "https://official.example/"
            val requestUrl = server.url("/feed").toString()
            val destination = subscriptionRequestDestination(requestUrl, backendUrl)
            assertEquals(SubscriptionRequestDestination.THIRD_PARTY, destination)
            val client = NetworkClient.withUserAgent(
                OkHttpClient.Builder(),
                backendUrl = { backendUrl }
            ).build()
            val api = Retrofit.Builder()
                .baseUrl(server.url("/"))
                .client(client)
                .build()
                .create(SubscriptionApi::class.java)
            val parser = SubscriptionParser { api }

            val result = parser.fetchAndParseForDestination(requestUrl, destination)

            assertTrue(result.exceptionOrNull()?.stackTraceToString(), result.isSuccess)
            assertEquals(1, result.getOrThrow().size)
            assertEquals(
                expectedAutomatic,
                expectedAutomatic.indices.map { server.takeRequest().getHeader("User-Agent") }
            )
        }
    }

    @Test
    fun customModeSendsTheUserValueOnceWithoutGlobalReplacement() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(validSubscription))
            val client = NetworkClient.withUserAgent(
                OkHttpClient.Builder(),
                backendUrl = { "https://official.example/" }
            ).build()
            val api = Retrofit.Builder()
                .baseUrl(server.url("/"))
                .client(client)
                .build()
                .create(SubscriptionApi::class.java)
            val parser = SubscriptionParser { api }

            val result = parser.fetchAndParseWithMetadata(
                url = server.url("/feed").toString(),
                userAgentMode = PersonalSourceUserAgentMode.CUSTOM,
                customUserAgent = " custom-proxy/2.0 "
            )

            assertTrue(result.exceptionOrNull()?.stackTraceToString(), result.isSuccess)
            assertEquals("custom-proxy/2.0", server.takeRequest().getHeader("User-Agent"))
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun officialHostedSubscriptionUsesBrandUaOnAnActualRequest() = runBlocking {
        assertEquals("Lychee", AppConfig.HTTP_USER_AGENT)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(validSubscription))
            val backendUrl = server.url("/").toString()
            val requestUrl = server.url("/api/subscription/43").toString()
            val destination = subscriptionRequestDestination(requestUrl, backendUrl)
            val api = Retrofit.Builder()
                .baseUrl(server.url("/"))
                .client(OkHttpClient())
                .build()
                .create(SubscriptionApi::class.java)
            val parser = SubscriptionParser { api }

            val result = parser.fetchAndParseForDestination(
                requestUrl,
                destination,
                officialSecurityAssessment = OfficialSecurityAssessment("clean", emptyList())
            )

            assertTrue(result.exceptionOrNull()?.stackTraceToString(), result.isSuccess)
            val recordedRequest = server.takeRequest()
            assertEquals("Lychee", recordedRequest.getHeader("User-Agent"))
            assertEquals("clean", recordedRequest.requestUrl?.queryParameter("securityStatus"))
            assertEquals("[]", recordedRequest.requestUrl?.queryParameter("securityCodes"))
            assertEquals(SubscriptionRequestDestination.OFFICIAL_BACKEND, destination)
        }
    }
}
