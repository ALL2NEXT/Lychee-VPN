package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.R
import io.github.all2next.vpn.modules.node.api.NetworkBrand
import io.github.all2next.vpn.modules.node.api.NetworkKind
import java.util.Locale

/** ASN 和完整组织别名依据见 docs/network-asn.md。网段服务与 AS 品牌分别判断。 */
internal object NetworkBrands {
    private val byNumber = mutableMapOf<Long, NetworkBrand>()
    private val byOrganization = mutableMapOf<String, NetworkBrand>()
    private val byCdn = mutableMapOf<String, NetworkBrand>()

    private fun register(
        id: String, name: String, short: String, kind: NetworkKind,
        numbers: List<Long> = emptyList(), aliases: List<String> = emptyList(),
        logo: Int? = null, cdn: String? = null
    ): NetworkBrand {
        val brand = NetworkBrand(id, name, short, kind, logo)
        numbers.forEach { check(byNumber.put(it, brand) == null) }
        aliases.forEach { check(byOrganization.put(it.lowercase(Locale.ROOT), brand) == null) }
        if (cdn != null) check(byCdn.put(cdn, brand) == null)
        return brand
    }

    private val googleCloud = register("gcp", "Google Cloud", "GCP", NetworkKind.CLOUD)
    private val azure = register("azure", "Microsoft Azure", "AZ", NetworkKind.CLOUD)

    init {
        register("chinatelecom", "中国电信", "电信", NetworkKind.CARRIER,
            listOf(4134, 4809, 4811, 4812, 4813, 4816, 4835, 23724, 23764, 58461),
            listOf("Chinanet", "China Telecom", "China Telecom (Group)", "China Telecom(Group)",
                "China Telecom Next Generation Carrier Network", "China Telecom Global Limited"))
        register("unicom", "中国联通", "联通", NetworkKind.CARRIER,
            listOf(4837, 9929, 4808, 10099, 17621, 17622, 17623, 17816),
            listOf("China Unicom", "CHINA UNICOM China169 Backbone", "CHINA UNICOM Industrial Internet Backbone"))
        register("cmcc", "中国移动", "移动", NetworkKind.CARRIER,
            listOf(9808, 58453, 24400, 24444, 24445, 24547, 56040, 56041, 56042, 56044, 56045, 56046, 56047, 56048),
            listOf("China Mobile Communications Group Co., Ltd", "China Mobile Communications Group Co., Ltd.",
                "China Mobile Communications Corporation", "China Mobile International Limited"))
        register("cbn", "中国广电", "广电", NetworkKind.CARRIER, listOf(146788, 146838, 7641),
            listOf("China Broadcasting Network Co., Ltd", "China Broadcasting TV Net"))
        register("ntt", "NTT", "NTT", NetworkKind.CARRIER, listOf(2914), listOf("NTT America, Inc."))
        register("att", "AT&T", "ATT", NetworkKind.CARRIER, listOf(7018), listOf("AT&T Enterprises, LLC"))
        register("aws", "AWS", "AWS", NetworkKind.CLOUD, listOf(16509, 14618),
            listOf("Amazon Web Services, Inc."), R.drawable.cdn_aws, "Amazon CloudFront")
        register("google", "Google", "G", NetworkKind.NETWORK, listOf(15169, 396982, 16550),
            listOf("Google LLC"), R.drawable.ic_auth_google_g)
        register("microsoft", "Microsoft", "MS", NetworkKind.NETWORK, listOf(8075, 12076),
            listOf("Microsoft Corporation"))
        register("aliyun", "阿里云", "阿里", NetworkKind.CLOUD, listOf(37963, 45102, 134963, 203513),
            listOf("Alibaba Cloud (Singapore) Private Limited", "Alibaba (US) Technology Co., Ltd."))
        register("tencent", "腾讯云", "腾讯", NetworkKind.CLOUD, listOf(45090, 132203, 133478),
            listOf("Tencent Cloud Computing (Beijing) Co., Ltd"), R.drawable.cdn_tencent, "腾讯云")
        register("huawei", "华为云", "华为", NetworkKind.CLOUD, listOf(55990),
            listOf("Huawei Cloud Service data center"), R.drawable.cdn_huawei, "华为云 CDN")
        register("cloudflare", "Cloudflare", "CF", NetworkKind.NETWORK, listOf(13335, 209242),
            listOf("Cloudflare, Inc.", "Cloudflare London, LLC"), R.drawable.cdn_cloudflare, "Cloudflare")
        register("akamai", "Akamai", "AK", NetworkKind.NETWORK, listOf(20940, 16625),
            listOf("Akamai International B.V.", "Akamai Technologies, Inc."))
        register("fastly", "Fastly", "F", NetworkKind.NETWORK, listOf(54113),
            listOf("Fastly, Inc."), R.drawable.cdn_fastly, "Fastly")
        register("hetzner", "Hetzner", "HZ", NetworkKind.HOSTING, listOf(24940), listOf("Hetzner Online GmbH"))
        register("ovh", "OVHcloud", "OVH", NetworkKind.HOSTING, listOf(16276), listOf("OVH SAS"))
        register("digitalocean", "DigitalOcean", "DO", NetworkKind.CLOUD, listOf(14061), listOf("DigitalOcean, LLC"))
        register("vultr", "Vultr", "VU", NetworkKind.HOSTING, listOf(20473))
        cdn("arvancloud", "ArvanCloud", R.drawable.cdn_arvancloud)
        cdn("cafe24", "cafe24", R.drawable.cdn_cafe24)
        cdn("cdnetworks", "CDNetworks", R.drawable.cdn_cdnetworks)
        cdn("gcore", "Gcore", R.drawable.cdn_gcore)
        cdn("gocache", "GoCache", R.drawable.cdn_gocache)
        cdn("kinx", "kinx", R.drawable.cdn_kinx)
        cdn("lgtelecom", "lgtelecom", R.drawable.cdn_lg)
        cdn("qrator", "Qrator", R.drawable.cdn_qrator)
        cdn("skbroadband", "skbroadband", R.drawable.cdn_sk)
        cdn("yundun", "云盾", R.drawable.cdn_yundun)
        cdn("jiasule", "加速乐", R.drawable.cdn_jiasule)
        cdn("baidu", "百度云加速", R.drawable.cdn_baidu)
        cdn("imperva", "Imperva", R.drawable.cdn_imperva)
    }

    private fun cdn(id: String, provider: String, logo: Int) =
        register(id, provider, provider.take(2), NetworkKind.NETWORK, logo = logo, cdn = provider)

    fun cdnBrand(provider: String?) = byCdn[provider]

    fun identify(number: Long?, organization: String?, cloud: CloudRange?, cdn: String?): Pair<NetworkBrand, String>? {
        val asBrand = byNumber[number]
        val owner = asBrand ?: byOrganization[organization?.trim()?.lowercase(Locale.ROOT)]
        // AS8075 和 AS15169 还承载非云业务，仅由发布的云网段细分品牌。
        if (cloud == CloudRange.GOOGLE && (owner?.id == "google" || (number == null && organization == null))) {
            return googleCloud to "Google Cloud 网段"
        }
        if (cloud == CloudRange.AZURE && (owner?.id == "microsoft" || (number == null && organization == null))) {
            return azure to "AzureCloud 网段"
        }
        if (owner != null) return owner to if (asBrand != null) "ASN 映射" else "组织全名"
        if (organization != null) return null
        return cdnBrand(cdn)?.let { it to "CDN 网段" }
    }
}
