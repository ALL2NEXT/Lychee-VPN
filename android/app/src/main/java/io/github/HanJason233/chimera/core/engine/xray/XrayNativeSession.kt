package io.github.HanJason233.chimera.core.engine.xray

import android.content.Context
import io.github.HanJason233.chimera.core.engine.CoreSession
import io.github.HanJason233.chimera.core.network.socks.LocalSocksEndpoint
import io.github.HanJason233.chimera.core.engine.NativeCoreSession
import io.github.HanJason233.chimera.shared.model.ProxyCore
import io.github.HanJason233.chimera.core.platform.vpn.TunProvider
import io.github.HanJason233.chimera.core.platform.vpn.TunnelSpec

/** Xray runtime hosted by the standalone Android PIE runner. */
internal class XrayNativeSession(
    context: Context,
    override val endpoint: LocalSocksEndpoint,
    onFailure: (String) -> Unit
) : CoreSession {
    private val delegate = NativeCoreSession(
        context = context,
        core = ProxyCore.XRAY,
        endpoint = endpoint,
        executableName = "libxray.so",
        processLabel = "Xray",
        onFailure = onFailure
    )

    override val core = ProxyCore.XRAY

    override fun lanTraffic() = delegate.lanTraffic()
    override fun traffic() = delegate.traffic()

    override fun selectedOutboundTag() = delegate.selectedOutboundTag()

    override fun selectOutboundTag(tag: String): Boolean =
        delegate.sendControlCommand("SELECT $tag")

    suspend fun start(
        config: String,
        tunProvider: TunProvider? = null,
        tunnel: TunnelSpec? = null
    ): XrayNativeSession {
        delegate.start(config, tunProvider, tunnel)
        return this
    }

    override fun close() = delegate.close()
}
