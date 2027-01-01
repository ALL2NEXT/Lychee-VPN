package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.network.socks.SocksCredentials

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ProxyMode
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class LocalSocksAuthenticationTest {
    private val endpoint = LocalSocksEndpoint(
        LocalSocksEndpoint.LOOPBACK,
        20_800,
        SocksCredentials("vpn", "secret")
    )

    @Test fun singBoxInboundUsesSessionCredentials() {
        val node = Node("test", "test", NodeType.SOCKS, "example.org", 1080, "socks://example.org:1080")
        val config = SingBoxConfigGenerator().generateConfig(
            ConnectionPool.single(node), ProxyMode.GLOBAL, internalSocksEndpoint = endpoint
        )
        val json = JsonParser.parseString(config).asJsonObject
        val inbound = json.getAsJsonArray("inbounds").single().asJsonObject
        val proxy = json.getAsJsonArray("outbounds").map { it.asJsonObject }
            .single { it["type"].asString == "socks" }
        assertTrue(proxy.get("tag").asString.startsWith("node-"))
        val user = inbound.getAsJsonArray("users")[0].asJsonObject
        assertEquals("vpn", user.get("username").asString)
        assertEquals("secret", user.get("password").asString)
    }
}
