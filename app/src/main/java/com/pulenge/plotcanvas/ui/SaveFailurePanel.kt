package com.pulenge.plotcanvas.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun SaveFailurePanel(
    saveFailed: Boolean,
    message: String?,
    enabled: Boolean,
    onRetry: () -> Unit,
    onExport: (() -> Unit)?,
    onDiscard: (() -> Unit)?,
    onClearMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier.testTag(EditorTestTags.SaveFailurePanel)) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = if (saveFailed) "本地保存失败" else "另存结果",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = message ?: "当前修改尚未确认写入本地。请重试，或先另存当前画布。",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (saveFailed) {
                TextButton(
                    onClick = onRetry,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag(EditorTestTags.SaveFailureRetry),
                ) { Text("保存失败，重试") }
            }
            if (onExport != null) {
                TextButton(
                    onClick = onExport,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag(EditorTestTags.SaveFailureExport),
                ) { Text("另存当前画布") }
            }
            if (saveFailed && onDiscard != null) {
                TextButton(
                    onClick = onDiscard,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag(EditorTestTags.SaveFailureDiscard),
                ) { Text("放弃未保存修改并返回") }
            }
            if (!saveFailed && message != null) {
                TextButton(onClick = onClearMessage, enabled = enabled) { Text("关闭提示") }
            }
        }
    }
}

@Composable
internal fun DiscardUnsavedDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        modifier = Modifier.testTag(EditorTestTags.DiscardUnsavedDialog),
        onDismissRequest = onDismiss,
        title = { Text("放弃未保存的修改？") },
        text = {
            Text("返回后只保留最近一次成功保存的内容。尚未保存的修改会丢失，但不会删除项目，也不会撤销已经保存成功的内容。可以先继续编辑并另存当前画布。")
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag(EditorTestTags.ConfirmDiscardUnsaved),
            ) { Text("放弃并返回") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag(EditorTestTags.CancelDiscardUnsaved),
            ) { Text("继续编辑") }
        },
    )
}
