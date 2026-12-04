package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun HomeNetworkTestButton(viewModel: HomeViewModel, onOpen: () -> Unit) {
    val running by viewModel.isNetworkTesting.collectAsStateWithLifecycle()
    IconButton(onClick = onOpen, modifier = Modifier.size(48.dp)) {
        Icon(
            imageVector = Icons.Filled.Speed,
            contentDescription = if (running) "网络检测运行中" else "网络检测",
            modifier = Modifier.size(24.dp),
            tint = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeNetworkTestSheet(viewModel: HomeViewModel, onDismiss: () -> Unit) {
    val node by viewModel.homeTestNode.collectAsStateWithLifecycle()
    val settings by viewModel.skinSettings.collectAsStateWithLifecycle()
    val testing by viewModel.isTesting.collectAsStateWithLifecycle()
    val adapting by viewModel.isHysteriaBandwidthAdapting.collectAsStateWithLifecycle()
    val running by viewModel.isNetworkTesting.collectAsStateWithLifecycle()
    val unlock by viewModel.unlockTestState.collectAsStateWithLifecycle()
    val linkType by viewModel.linkTypeTestResult.collectAsStateWithLifecycle()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            HomeTestsCard(
                node = node,
                displayStages = settings.homeTestDisplayStages,
                isTesting = testing,
                isHysteriaBandwidthAdapting = adapting,
                hasActiveTest = running,
                progressFlow = viewModel.speedTestProgress,
                ipTestState = unlock,
                linkTypeResult = linkType,
                onStartTests = { viewModel.startCurrentNodeDataTest(settings.homeTestDisplayStages) },
                onInterruptTests = viewModel::forceCancelAllTests,
                modifier = Modifier
                    .heightIn(min = maxHeight * 0.38f, max = maxHeight * 0.85f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }
    }
}
