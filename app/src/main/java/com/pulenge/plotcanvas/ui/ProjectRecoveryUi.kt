package com.pulenge.plotcanvas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.pulenge.plotcanvas.editor.RecoveryUiState
import com.pulenge.plotcanvas.recovery.RecoveryCopyId
import com.pulenge.plotcanvas.recovery.RecoveryCopySummary
import java.text.DateFormat
import java.util.Date

internal const val RecoveryCopyPanelTestTag = "recovery_copy_panel"
internal const val RecoveryRestoreTestTagPrefix = "recovery_restore_"
internal const val RecoveryExportTestTagPrefix = "recovery_export_"

@Composable
internal fun UnavailableProjectRecovery(
    title: String,
    detail: String,
    recovery: RecoveryUiState,
    onRestore: (RecoveryCopyId) -> Unit,
    onExport: (RecoveryCopySummary) -> Unit,
    onClearMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp).testTag(RecoveryCopyPanelTestTag),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(detail, style = MaterialTheme.typography.bodyMedium)
        if (recovery.copies.isEmpty()) {
            Text("没有可用的本机恢复副本。", style = MaterialTheme.typography.bodySmall)
        } else {
            Text("可将有效副本恢复为新项目；原项目不会被覆盖或删除。", style = MaterialTheme.typography.bodySmall)
            recovery.copies.forEach { copy ->
                RecoveryCopyRow(copy, recovery.busy, onRestore, onExport)
            }
        }
        if (recovery.busy) CircularProgressIndicator()
    }
    recovery.message?.let { message ->
        AlertDialog(
            onDismissRequest = onClearMessage,
            title = { Text("本机恢复") },
            text = { Text(message) },
            confirmButton = { TextButton(onClearMessage) { Text("知道了") } },
        )
    }
}

@Composable
internal fun RecoveryCenterDialog(
    copies: List<RecoveryCopySummary>,
    busy: Boolean,
    message: String?,
    onDismiss: () -> Unit,
    onRestore: (RecoveryCopySummary) -> Unit,
    onExport: (RecoveryCopySummary) -> Unit,
    onClearMessage: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("本机恢复副本") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("副本位于本机应用数据中，卸载、清除数据或设备损坏后可能丢失。重要项目仍应导出 .juzhi。")
                if (copies.isEmpty()) {
                    Text("当前没有可用的恢复副本。")
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(copies, key = { it.sourceProjectId.value + ":" + it.id.value }) { copy ->
                            RecoveryCopyRow(copy, busy, { onRestore(copy) }, onExport)
                        }
                    }
                }
                if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("关闭") } },
        dismissButton = {
            if (message != null) TextButton(onClearMessage, enabled = !busy) { Text("清除提示") }
        },
    )
}

@Composable
private fun RecoveryCopyRow(
    copy: RecoveryCopySummary,
    busy: Boolean,
    onRestore: (RecoveryCopyId) -> Unit,
    onExport: (RecoveryCopySummary) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(copy.projectName, maxLines = 1, style = MaterialTheme.typography.titleSmall)
        Text(
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(copy.savedAtEpochMillis)),
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onRestore(copy.id) },
                enabled = !busy,
                modifier = Modifier.testTag(RecoveryRestoreTestTagPrefix + copy.id.value),
            ) { Text("恢复为新项目") }
            TextButton(
                onClick = { onExport(copy) },
                enabled = !busy,
                modifier = Modifier.testTag(RecoveryExportTestTagPrefix + copy.id.value),
            ) { Text("导出副本") }
        }
    }
}
