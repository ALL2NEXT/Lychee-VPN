package io.github.all2next.vpn.modules.subscription

import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Retrofit

class SubscriptionUserAgentCompatibilityTest {
    @Test
    fun officialBackendUsesBrandUaAndThirdPartyRequestsUseProxyClientUa() = runBlocking {
        assertEquals("Lychee", AppConfig.BRAND_NAME)
        assertEquals(AppConfig.BRAND_NAME, AppConfig.HTTP_USER_AGENT)

        val expectedAutomatic = listOf(
            "NekoBox/Android/1.4.2 (Prefer ClashMeta Format)",
            "sing-box/1.15.0",
            "Singbox/1.14",
            "clash-meta",
            "v2rayN/7.8.2",
            "Throne/1.0.0",
            "sing-box/1.14.0"
        )
        assertEquals(
            expectedAutomatic,
            ThirdPartySubscriptionUserAgents.forMode(PersonalSourceUserAgentMode.AUTO, null)
        )
        assertEquals(listOf("v2rayN/7.8.2"), ThirdPartySubscriptionUserAgents.forMode(null, null))
        assertEquals(
            listOf("custom-proxy/2.0"),
            ThirdPartySubscriptionUserAgents.forMode(PersonalSourceUserAgentMode.CUSTOM, " custom-proxy/2.0 ")
        )

        MockWebServer().use { server ->
            val api = Retrofit.Builder()
                .baseUrl(server.url("/"))
                .client(OkHttpClient())
                .build()
                .create(SubscriptionApi::class.java)

            val actualAgents = listOf("v2rayN/7.8.2") + expectedAutomatic + "custom-proxy/2.0"
            actualAgents.forEach { userAgent ->
                server.enqueue(MockResponse().setBody("subscription"))
                api.getSubscription(server.url("/feed").toString(), userAgent).body()?.close()
                assertEquals(userAgent, server.takeRequest().getHeader("User-Agent"))
            }
        }
    }
}
