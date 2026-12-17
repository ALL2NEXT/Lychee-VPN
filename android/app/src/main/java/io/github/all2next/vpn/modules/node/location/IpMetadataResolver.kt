package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.shared.model.AsnSource
import io.github.all2next.vpn.shared.model.RegionSource
import io.github.all2next.vpn.shared.model.IpLookupSettings
import io.github.all2next.vpn.modules.node.api.IpMetadata
import io.github.all2next.vpn.modules.node.api.NetworkService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.net.InetAddress

internal class IpMetadataResolver(
    private val geoIp: (InetAddress) -> String?,
    private val network: (InetAddress) -> LocalNetwork?,
    private val remote: IpWhoLookup
) {
    fun lookup(
        address: String,
        cdnProvider: String?,
        allowRemote: Boolean,
        fields: IpLookupSettings = IpLookupSettings(),
        nameCountry: () -> String? = { null }
    ): Flow<IpMetadata> = flow {
        val ip = parseNumericAddress(address) ?: return@flow
        val canonical = ip.hostAddress ?: return@flow
        var online: RemoteNetwork? = null
        var requested = false
        suspend fun onlineData(): RemoteNetwork? {
            if (allowRemote && !requested) {
                requested = true
                online = remote.get(ip)
            }
            return online
        }
        var country: String? = null
        var source: String? = null
        for (method in fields.regionOrder) {
            if (method !in fields.regionSources) continue
            country = when (method) {
                RegionSource.NAME -> nameCountry()
                RegionSource.LOCAL -> safeLookup { geoIp(ip) }
                RegionSource.REMOTE -> onlineData()?.country
            }
            if (!country.isNullOrBlank()) {
                source = when (method) {
                    RegionSource.NAME -> "节点字串"
                    RegionSource.LOCAL -> "GeoIP · geoip.dat"
                    RegionSource.REMOTE -> "ipwho.is"
                }
                break
            }
        }
        val initial = IpMetadata(
            address = canonical,
            countryCode = country,
            countrySource = source,
            cdnProvider = cdnProvider.takeIf { fields.cdn && fields.cdnBrand },
            services = if (cdnProvider != null) setOf(NetworkService.CDN) else emptySet()
        )
        emit(initial)
        if (!fields.asn) return@flow

        val local by lazy { safeLookup { network(ip) } }
        var result = initial
        var cloud: CloudRange? = null
        var cloudFirst = false
        for (method in fields.asnOrder) {
            if (!fields.enabled(method)) continue
            if (method == AsnSource.CLOUD) {
                cloud = local?.cloud ?: continue
                cloudFirst = result.asn == null && result.organization == null
                result = result.copy(
                    services = result.services + NetworkService.CLOUD_RANGE,
                    cloudSource = when (cloud) {
                        CloudRange.GOOGLE -> "Google Cloud cloud.json"
                        CloudRange.AZURE -> "Microsoft AzureCloud"
                    }
                )
                continue
            }
            if (result.asn != null && result.organization != null) continue
            val number: Long?
            val organization: String?
            val origin: String
            if (method == AsnSource.LOCAL) {
                val database = local ?: continue
                val record = database.record ?: continue
                number = record.number
                organization = record.organization
                origin = "DB-IP.com ASN Lite ${database.version}"
            } else {
                val extra = onlineData() ?: continue
                number = extra.number
                organization = extra.organization
                origin = "ipwho.is"
            }
            // 不把不同 AS 的编号和组织拼在一起。
            if (result.asn != null && result.asn != number) continue
            if (result.asn == null && result.organization != null && result.organization != organization) continue
            result = result.copy(
                asn = result.asn ?: number,
                organization = result.organization ?: organization,
                asnSource = result.asnSource ?: number?.let { origin },
                organizationSource = result.organizationSource ?: organization?.let { origin }
            )
        }
        val brandCloud = cloud.takeIf { cloudFirst || result.asn == null && result.organization == null }
        emit(result.withBrand(brandCloud))
    }.flowOn(Dispatchers.IO)

    private fun IpMetadata.withBrand(cloud: CloudRange?): IpMetadata {
        val match = NetworkBrands.identify(asn, organization, cloud, cdnProvider) ?: return this
        return copy(brand = match.first, brandSource = match.second)
    }

    private inline fun <T> safeLookup(block: () -> T?): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
