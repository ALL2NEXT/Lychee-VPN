package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.shared.model.IpLookupSettings
import android.content.Context
import io.github.all2next.vpn.core.engine.assets.RoutingAssetsRepository
import io.github.all2next.vpn.modules.node.api.IpLocationLookup
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.modules.node.location.NodeLocationEnrichment
import io.github.all2next.vpn.shared.model.Node
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*

internal class NodeLocationSettings(
    private val context: Context,
    scope: CoroutineScope,
    private val repository: NodeRepository
) : IpLocationLookup {
    private val nodeLocationEnrichment = NodeLocationEnrichment(
        context = context,
        scope = scope,
        repository = repository,
    )

    fun observeChanges() {
        nodeLocationEnrichment.observe()
    }

    fun schedule(nodes: List<Node>) = nodeLocationEnrichment.schedule(nodes)

    suspend fun scheduleCachedNodes() = schedule(repository.all.first())

    private val asnDatabase by lazy {
        AsnDatabase.open(context.noBackupFilesDir) { context.assets.open("network-asn.gzip") }
    }
    private val metadataResolver = IpMetadataResolver(
        geoIp = { XrayGeoIpDatabase.lookup(File(RoutingAssetsRepository.assetDirectory(context), "geoip.dat"), it) },
        network = { asnDatabase?.lookup(it) },
        remote = NodeLocationResolver.remote
    )

    override fun metadata(
        address: String,
        cdnProvider: String?,
        allowRemote: Boolean,
        fields: IpLookupSettings,
        nameCountry: () -> String?
    ) = metadataResolver.lookup(address, cdnProvider, allowRemote, fields, nameCountry)
}
