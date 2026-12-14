package io.github.all2next.vpn.modules.home.ui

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
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.modules.node.api.IpMetadata
import io.github.all2next.vpn.modules.node.api.cdnNetworkBrand

internal fun IpAddressProbeResult.cdnLabel() =
    cdnProvider ?: if (cdnRangesAvailable) "未命中 CDN 网段" else "网段库不可用"

@Composable
internal fun NetworkProviderIcon(info: IpMetadata?, cdn: String?) {
    val brand = info?.brand ?: if (info?.organization == null) cdnNetworkBrand(cdn) else null
    val label = brand?.name ?: info?.organization ?: cdn ?: return
    val modifier = Modifier.size(if (cdn == null) 20.dp else 24.dp)
    val icon = brand?.logo
    if (icon != null) {
        Image(painterResource(icon), contentDescription = label, modifier = modifier)
    } else {
        val short = brand?.shortName ?: label.take(2).trimEnd { it.isHighSurrogate() }
        Text(
            text = short,
            modifier = modifier.semantics { contentDescription = label },
            textAlign = TextAlign.Center, maxLines = 1,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = if (short.length > 2) 8.sp else 10.sp,
            lineHeight = 20.sp
        )
    }
}
