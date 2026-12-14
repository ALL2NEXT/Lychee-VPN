package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.modules.node.api.IpMetadata
import io.github.all2next.vpn.modules.node.api.NetworkService
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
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
        methods: List<RegionLookupMethod>,
        allowRemote: Boolean
    ): Flow<IpMetadata> = flow {
        val ip = parseNumericAddress(address) ?: return@flow
        val canonical = ip.hostAddress ?: return@flow
        val localIndex = methods.indexOf(RegionLookupMethod.LOCAL_GEOIP)
        val remoteIndex = methods.indexOf(RegionLookupMethod.REMOTE_API)
        val country = if (localIndex >= 0) safeLookup { geoIp(ip) } else null
        val initial = IpMetadata(
            address = canonical,
            countryCode = country,
            countrySource = country?.let { "GeoIP · geoip.dat" },
            cdnProvider = cdnProvider,
            services = if (cdnProvider != null) setOf(NetworkService.CDN) else emptySet()
        )
        // Present geography and existing CDN evidence even on a cold ASN installation.
        emit(initial.withBrand(null))
        val local = safeLookup { network(ip) }
        val record = local?.record
        val localSource = local?.let { "DB-IP.com ASN Lite ${it.version}" }
        val cloud = local?.cloud
        val base = initial.copy(
            asn = record?.number,
            organization = record?.organization,
            asnSource = record?.let { localSource },
            organizationSource = record?.organization?.let { localSource },
            services = if (cloud == null) initial.services else initial.services + NetworkService.CLOUD_RANGE,
            cloudSource = when (cloud) {
                CloudRange.GOOGLE -> "Google Cloud cloud.json"
                CloudRange.AZURE -> "Microsoft AzureCloud"
                null -> null
            }
        )
        if (record != null || cloud != null) emit(base.withBrand(cloud))

        if (!allowRemote || remoteIndex < 0) return@flow
        val queryRegion = country == null || remoteIndex < localIndex
        if (!queryRegion && record?.organization != null) return@flow
        val extra = remote.get(ip) ?: return@flow
        val useCountry = queryRegion && extra.country != null
        val useNumber = record == null && extra.number != null
        // Never combine one AS number with the organization of a different AS.
        val useOrg = base.organization == null && extra.organization != null &&
            (record == null || extra.number == record.number)
        if (useCountry || useNumber || useOrg) {
            emit(base.copy(
                countryCode = if (useCountry) extra.country else country,
                countrySource = if (useCountry) "ipwho.is" else base.countrySource,
                asn = if (useNumber) extra.number else base.asn,
                asnSource = if (useNumber) "ipwho.is" else base.asnSource,
                organization = if (useOrg) extra.organization else base.organization,
                organizationSource = if (useOrg) "ipwho.is" else base.organizationSource
            ).withBrand(cloud))
        }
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
