package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint

import android.content.Context
import io.github.all2next.vpn.shared.model.IpFamilyRoutingSettings
import io.github.all2next.vpn.core.platform.vpn.TunProvider

/**
 * The data plane for HEV mode. HEV reads Android TUN packets and sends
 * SOCKS5 requests to the selected core.
 */
internal interface TunAdapter {
    suspend fun start(
        context: Context,
        tunProvider: TunProvider,
        endpoint: LocalSocksEndpoint,
        ipFamilySettings: IpFamilyRoutingSettings,
        onFailure: (String) -> Unit
    ): TunAdapterSession
}

internal interface TunAdapterSession : AutoCloseable {
    fun traffic(): CoreTraffic?
    fun trafficSample(): CoreTrafficSample? = null
    override fun close()
}

/**
 * Owns the core and the packet adapter as one session. The adapter is closed
 * first so no new SOCKS requests arrive while the core is being torn down.
 */
internal fun combineCoreSession(core: CoreSession, adapter: TunAdapterSession): CoreSession =
    VpnSession(core, adapter)

private class VpnSession(
    private val delegate: CoreSession,
    private val adapter: TunAdapterSession
) : CoreSession {
    override val core = delegate.core
    override val endpoint = delegate.endpoint

    override fun selectedOutboundTag(): String? = delegate.selectedOutboundTag()

    override fun selectOutboundTag(tag: String): Boolean = delegate.selectOutboundTag(tag)

    // These inputs are disjoint: HEV counts phone traffic, and the core counts
    // only LAN ingress. Whole-core counters would count the phone twice.
    override fun traffic(): CoreTraffic? = sumTraffic(adapter.traffic(), delegate.lanTraffic())
    override fun runtimeTraffic() = CoreTrafficSamples(adapter.trafficSample(), delegate.runtimeTraffic()?.lan)

    override fun close() {
        var failure: Throwable? = null
        try {
            adapter.close()
        } catch (error: Throwable) {
            failure = error
        }
        try {
            delegate.close()
        } catch (error: Throwable) {
            if (failure == null) failure = error
        }
        failure?.let { throw it }
    }
}
