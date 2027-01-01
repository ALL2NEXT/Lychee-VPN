package io.github.all2next.vpn.modules.routing.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.R
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import io.github.all2next.vpn.shared.ui.AppScreenScaffold

@Composable
fun SplitRoutingSettingsScreen(
    onBack: () -> Unit,
    onOpenPerAppInbound: () -> Unit,
    onOpenRoutingRules: () -> Unit,
    onOpenDns: () -> Unit
) {
    var showPerAppInformation by remember { mutableStateOf(false) }
    var showRoutingInformation by remember { mutableStateOf(false) }

    AppScreenScaffold(
        title = stringResource(R.string.split_settings),
        onBack = onBack,
        contentPadding = PaddingValues(0.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            SplitRoutingEntry(
                stringResource(R.string.routing_rules), Icons.Outlined.Route,
                stringResource(R.string.routing_rules_information), onOpenRoutingRules
            ) { showRoutingInformation = true }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            SplitRoutingEntry(
                stringResource(R.string.per_app_inbound_settings), Icons.Outlined.Android,
                stringResource(R.string.per_app_inbound_information), onOpenPerAppInbound
            ) { showPerAppInformation = true }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            SplitRoutingEntry(stringResource(R.string.dns_settings), Icons.Outlined.Dns, null, onOpenDns)
        }
    }

    if (showPerAppInformation) {
        AppAlertDialog(
            onDismissRequest = { showPerAppInformation = false },
            title = { Text(stringResource(R.string.per_app_inbound_information)) },
            text = { Text(stringResource(R.string.per_app_inbound_summary)) },
            confirmButton = {
                DialogAction(onClick = { showPerAppInformation = false }) {
                    Text(stringResource(R.string.per_app_inbound_ok))
                }
            }
        )
    }

    if (showRoutingInformation) {
        AppAlertDialog(
            onDismissRequest = { showRoutingInformation = false },
            title = { Text(stringResource(R.string.routing_rules_information)) },
            text = { Text(stringResource(R.string.routing_rules_summary)) },
            confirmButton = {
                DialogAction(onClick = { showRoutingInformation = false }) {
                    Text(stringResource(R.string.routing_rules_ok))
                }
            }
        )
    }
}

@Composable
private fun SplitRoutingEntry(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    infoContentDescription: String?,
    onClick: () -> Unit,
    onInfoClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onClick)
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                "›",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (onInfoClick != null) IconButton(onClick = onInfoClick) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = infoContentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
