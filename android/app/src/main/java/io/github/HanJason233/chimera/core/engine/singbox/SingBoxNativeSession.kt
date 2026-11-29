package io.github.HanJason233.chimera.core.engine.singbox

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.HanJason233.chimera.core.platform.configuration.AppConfig
import io.github.HanJason233.chimera.core.engine.CoreSession
import io.github.HanJason233.chimera.core.network.socks.LocalSocksEndpoint
import io.github.HanJason233.chimera.core.engine.NativeCoreSession
import io.github.HanJason233.chimera.shared.model.ProxyCore
import io.github.HanJason233.chimera.core.platform.vpn.TunProvider
import io.github.HanJason233.chimera.core.platform.vpn.TunnelSpec
import java.net.HttpURLConnection
import java.net.URL
import java.net.Proxy

/** sing-box runtime hosted by the standalone Android PIE runner. */
internal class SingBoxNativeSession(
    context: Context,
    override val endpoint: LocalSocksEndpoint,
    onFailure: (String) -> Unit
) : CoreSession {
    private val delegate = NativeCoreSession(
        context = context,
        core = ProxyCore.SING_BOX,
        endpoint = endpoint,
        executableName = "libsingbox.so",
        processLabel = "sing-box",
        onFailure = onFailure,
        extraArguments = listOf("--directory", context.filesDir.absolutePath)
    )

    override val core = ProxyCore.SING_BOX

    override fun lanTraffic() = delegate.lanTraffic()
    override fun traffic() = delegate.traffic()

    override fun selectedOutboundTag(): String? = runCatching {
        val connection = URL("http://127.0.0.1:9090/proxies/proxy")
            .openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", AppConfig.HTTP_USER_AGENT)
            connection.connectTimeout = 750
            connection.readTimeout = 750
            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                JsonParser.parseReader(connection.inputStream.reader())
                    .asJsonObject.get("now")?.asString
            } else null
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    override fun selectOutboundTag(tag: String): Boolean = runCatching {
        val connection = URL("http://127.0.0.1:9090/proxies/proxy")
            .openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.requestMethod = "PUT"
            connection.setRequestProperty("User-Agent", AppConfig.HTTP_USER_AGENT)
            connection.doOutput = true
            connection.connectTimeout = 750
            connection.readTimeout = 750
            connection.setRequestProperty("Content-Type", "application/json")
            val payload = JsonObject().apply { addProperty("name", tag) }
                .toString().toByteArray(Charsets.UTF_8)
            connection.outputStream.use { it.write(payload) }
            connection.responseCode in 200..299
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(false)

    suspend fun start(
        config: String,
        tunProvider: TunProvider? = null,
        tunnel: TunnelSpec? = null
    ): SingBoxNativeSession {
        delegate.start(config, tunProvider, tunnel)
        return this
    }

    override fun close() = delegate.close()
}
