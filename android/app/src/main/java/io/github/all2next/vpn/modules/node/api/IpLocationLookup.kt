package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.IpLookupSettings
import kotlinx.coroutines.flow.Flow

internal enum class NetworkKind(val label: String) {
    CARRIER("运营商"), CLOUD("云服务商"), HOSTING("数据中心"), NETWORK("网络组织")
}

internal enum class NetworkService(val label: String) {
    CLOUD_RANGE("云服务网段"), CDN("CDN")
}

internal data class NetworkBrand(
    val id: String,
    val name: String,
    val shortName: String,
    val kind: NetworkKind,
    val logo: Int? = null
)

internal data class IpMetadata(
    val address: String,
    val countryCode: String? = null,
    val asn: Long? = null,
    val organization: String? = null,
    val brand: NetworkBrand? = null,
    val services: Set<NetworkService> = emptySet(),
    val cdnProvider: String? = null,
    val countrySource: String? = null,
    val asnSource: String? = null,
    val organizationSource: String? = null,
    val brandSource: String? = null,
    val cloudSource: String? = null
)

internal interface IpLocationLookup {
    fun metadata(
        address: String,
        cdnProvider: String?,
        allowRemote: Boolean,
        fields: IpLookupSettings,
        nameCountry: () -> String?
    ): Flow<IpMetadata>
}
