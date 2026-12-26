package io.github.all2next.vpn.core.engine.singbox

import android.content.Context
import io.github.all2next.vpn.core.engine.CoreSession
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.engine.NativeCoreSession
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.core.platform.vpn.TunProvider
import io.github.all2next.vpn.core.platform.vpn.TunnelSpec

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
    override fun officialTraffic() = delegate.officialTraffic()
    override fun traffic() = delegate.traffic()
    override fun runtimeTraffic() = delegate.runtimeTraffic()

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
