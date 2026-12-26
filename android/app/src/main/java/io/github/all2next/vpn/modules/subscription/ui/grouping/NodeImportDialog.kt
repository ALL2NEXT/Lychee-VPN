package io.github.all2next.vpn.modules.subscription.ui.grouping

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.shared.model.NodeGroupSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import io.github.all2next.vpn.modules.subscription.api.SubscriptionGroupNodeImportResult
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionTextNormalizer

@Composable
internal fun NodeImportDialog(
    group: NodeGroupSummary,
    onImport: (String, String, (SubscriptionGroupNodeImportResult, Int) -> Unit) -> Unit,
    onScanQrCode: () -> Unit,
    scannedSubscriptionText: String?,
    onScannedSubscriptionTextConsumed: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val importScope = rememberCoroutineScope()
    var subscriptionInput by remember(group.id) { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    val subscriptionFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importScope.launch {
            val content = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.buffered()?.use { stream ->
                        stream.mark(2)
                        val gzip = stream.read() == 0x1f && stream.read() == 0x8b
                        stream.reset()
                        if (gzip) SubscriptionTextNormalizer.inflate(stream).toString(Charsets.UTF_8)
                        else stream.reader(Charsets.UTF_8).readText()
                    }
                }
            }.getOrNull()
            if (content.isNullOrBlank()) {
                Toast.makeText(context, "无法读取节点文件", Toast.LENGTH_SHORT).show()
            } else {
                subscriptionInput = content
            }
        }
    }

    LaunchedEffect(scannedSubscriptionText) {
        scannedSubscriptionText?.let { text ->
            subscriptionInput = text.trim()
            onScannedSubscriptionTextConsumed()
        }
    }

    fun importClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?.trim()
        if (text.isNullOrBlank()) {
            Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
        } else {
            subscriptionInput = text
        }
    }

    AppAlertDialog(
        onDismissRequest = { if (!isSubmitting) onClose() },
        title = { Text("导入到 ${group.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = subscriptionInput,
                    onValueChange = { subscriptionInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 6,
                    label = { Text("节点 URI 或配置文本") },
                    placeholder = { Text("可批量粘贴，忽略远程订阅链接") },
                    enabled = !isSubmitting
                )
                Text(
                    text = "填入方式",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SubscriptionImportOption(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.ContentPaste,
                        contentDescription = "从剪贴板导入",
                        enabled = !isSubmitting,
                        onClick = ::importClipboard
                    )
                    SubscriptionImportOption(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.QrCodeScanner,
                        contentDescription = "扫描二维码导入",
                        enabled = !isSubmitting,
                        onClick = {
                            onScanQrCode()
                        }
                    )
                    SubscriptionImportOption(
                        modifier = Modifier.weight(1f),
                        icon = Icons.AutoMirrored.Rounded.InsertDriveFile,
                        contentDescription = "从文件导入",
                        enabled = !isSubmitting,
                        onClick = {
                            subscriptionFilePicker.launch(arrayOf("*/*"))
                        }
                    )
                }
            }
        },
        dismissButton = {
            DialogAction(
                onClick = { onClose() },
                enabled = !isSubmitting
            ) {
                Text("取消")
            }
        },
        confirmButton = {
            DialogAction(
                onClick = {
                    isSubmitting = true
                    onImport(group.id.removePrefix("imported:"), subscriptionInput) { result, count ->
                        isSubmitting = false
                        val message = when (result) {
                            SubscriptionGroupNodeImportResult.IMPORTED -> "已导入 $count 个节点"
                            SubscriptionGroupNodeImportResult.ALREADY_EXISTS -> "节点已存在"
                            SubscriptionGroupNodeImportResult.INVALID -> "未找到可导入的节点"
                            SubscriptionGroupNodeImportResult.NOT_FOUND -> "目标普通分组不存在"
                        }
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        if (result != SubscriptionGroupNodeImportResult.INVALID) onClose()
                    }
                },
                enabled = !isSubmitting && subscriptionInput.isNotBlank()
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                } else {
                    Text("导入")
                }
            }
        }
    )
}
