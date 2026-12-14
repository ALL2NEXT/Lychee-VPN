package io.github.all2next.vpn.modules.home.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.R
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult

// 以网段库中的厂商名为键，使用各厂商网站图标，显示时无需联网。
@DrawableRes
internal fun cdnIconResource(provider: String?): Int? = when (provider) {
    "ArvanCloud" -> R.drawable.cdn_arvancloud // arvancloud.ir
    "cafe24" -> R.drawable.cdn_cafe24 // cafe24.com
    "CDNetworks" -> R.drawable.cdn_cdnetworks // cdnetworks.com
    "Amazon CloudFront" -> R.drawable.cdn_aws // aws.amazon.com
    "Fastly" -> R.drawable.cdn_fastly // fastly.com
    "Gcore" -> R.drawable.cdn_gcore // gcore.com
    "GoCache" -> R.drawable.cdn_gocache // gocache.com.br
    "华为云 CDN" -> R.drawable.cdn_huawei // huaweicloud.com
    "kinx" -> R.drawable.cdn_kinx // kinx.net
    "lgtelecom" -> R.drawable.cdn_lg // lguplus.com
    "Qrator" -> R.drawable.cdn_qrator // qrator.net
    "skbroadband" -> R.drawable.cdn_sk // skbroadband.com
    "云盾" -> R.drawable.cdn_yundun // yundun.com
    "加速乐" -> R.drawable.cdn_jiasule // jiasule.com
    "百度云加速" -> R.drawable.cdn_baidu // baidu.com
    "腾讯云" -> R.drawable.cdn_tencent // cloud.tencent.com
    "Imperva" -> R.drawable.cdn_imperva // imperva.com
    "Cloudflare" -> R.drawable.cdn_cloudflare // cloudflare.com
    else -> null
}

internal fun IpAddressProbeResult.cdnLabel() =
    cdnProvider ?: if (cdnRangesAvailable) "未命中 CDN 网段" else "网段库不可用"

@Composable
internal fun CdnProviderIcon(result: IpAddressProbeResult) {
    val icon = cdnIconResource(result.cdnProvider)
    if (icon != null) {
        Image(painterResource(icon), contentDescription = result.cdnProvider, modifier = Modifier.size(24.dp))
    } else {
        Text(
            text = result.cdnProvider?.take(2) ?: if (result.cdnRangesAvailable) "—" else "?",
            modifier = Modifier.size(24.dp).semantics { contentDescription = result.cdnLabel() },
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
