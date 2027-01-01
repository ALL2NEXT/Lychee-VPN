package io.github.all2next.vpn.modules.routing.assembly

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import io.github.all2next.vpn.modules.routing.data.RoutingPreferences
import io.github.all2next.vpn.modules.routing.data.RoutingProfilePreferences
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.PerAppInboundSettings
import io.github.all2next.vpn.shared.model.RoutingSettings

internal data class RoutingRuntimeSettings(
    val dns: DnsSettings,
    val routing: RoutingSettings,
    val perApp: PerAppInboundSettings
)

/** Only used when composing a service launch from an already captured Preferences snapshot. */
internal class RoutingSnapshotReader(context: Context) {
    private val rules = RoutingPreferences(context)
    private val profiles = RoutingProfilePreferences(context)

    fun read(snapshot: Preferences) = RoutingRuntimeSettings(
        dns = rules.decodeDnsSettings(snapshot),
        routing = rules.decodeRoutingSettings(snapshot),
        perApp = profiles.decodePerAppInboundSettings(snapshot)
    )
}
