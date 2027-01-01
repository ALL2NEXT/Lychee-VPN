package io.github.all2next.vpn.modules.node.location

import android.content.Context
import io.github.all2next.vpn.core.engine.assets.RoutingAssetsRepository
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import io.github.all2next.vpn.modules.node.api.RegionLookupSettings
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.modules.node.data.RegionLookupPreferences
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal class NodeLocationSettings(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repository: NodeRepository,
    private val preferences: RegionLookupPreferences = RegionLookupPreferences(context),
    private val resolve: suspend (String) -> List<InetAddress> = { resolveEntry(context, it) }
) : RegionLookupSettings {
    override val method = preferences.method.stateIn(
        scope,
        SharingStarted.Eagerly,
        RegionLookupMethod.DEFAULT,
    )

    override fun setMethod(method: RegionLookupMethod) {
        scope.launch {
            if (preferences.method.first() == method) return@launch
            // 先清空再保存方式，切换期间进程终止也能在下次启动时按新方式全量重算。
            repository.clearLocations()
            preferences.setMethod(method)
        }
    }

    fun observeChanges() {
        scope.launch(Dispatchers.IO) {
            var appliedMethod: RegionLookupMethod? = null
            combine(repository.all, preferences.method) { nodes, selected -> nodes to selected }
                .conflate()
                .collect { (nodes, observedMethod) ->
                    val methodChanged = appliedMethod != null && appliedMethod != observedMethod
                    val pending = if (methodChanged) nodes else nodes.filter { it.country == null }
                    if (pending.isEmpty()) {
                        appliedMethod = observedMethod
                        return@collect
                    }
                    delay(200)
                    val currentMethod = preferences.method.first()
                    val overwrite = appliedMethod != null && appliedMethod != currentMethod
                    val latest = repository.all.first()
                    val targets = if (overwrite) latest else latest.filter { it.country == null }
                    appliedMethod = currentMethod
                    if (targets.isEmpty()) return@collect
                    val lookup: (InetAddress) -> String? = if (currentMethod == RegionLookupMethod.ENTRY_GEOIP) {
                        val geo = File(RoutingAssetsRepository.assetDirectory(context), "geoip.dat")
                        if (!geo.isFile || geo.length() == 0L) {
                            RoutingAssetsRepository(context).initializeBundledAssets()
                        }
                        { address -> GeoIpDatabase.lookup(geo, address) }
                    } else {
                        { _ -> null }
                    }
                    NodeLocationResolver.classify(
                        targets,
                        currentMethod,
                        resolve = resolve,
                        lookup = lookup,
                        write = if (overwrite) repository::replaceLocations else repository::updateLocations,
                    )
                }
        }
    }
}
