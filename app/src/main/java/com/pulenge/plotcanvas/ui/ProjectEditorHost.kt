package com.pulenge.plotcanvas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.pulenge.plotcanvas.editor.CommandManager
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.ProjectEditorUiState
import com.pulenge.plotcanvas.editor.SaveFailureActionState
import com.pulenge.plotcanvas.persistence.PersistenceStatus
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.recovery.RecoveryCopyId
import com.pulenge.plotcanvas.recovery.RecoveryCopySummary
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
fun ProjectEditorHost(
    state: ProjectEditorUiState,
    onPublished: (CommandManager) -> Unit,
    onCanvasAppearanceChanged: (CanvasAppearance, CommandManager) -> Unit,
    onExitRequested: ((CommandManager) -> Unit)? = null,
    onRetry: () -> Unit,
    onFlushRequested: () -> Unit = {},
    isExiting: Boolean = false,
    onRestoreRecovery: (RecoveryCopyId) -> Unit = {},
    onExportRecovery: (RecoveryCopySummary) -> Unit = {},
    onClearRecoveryMessage: () -> Unit = {},
    failureActions: SaveFailureActionState = SaveFailureActionState(),
    onExportCurrent: ((CommandManager) -> Unit)? = null,
    onDiscardUnsaved: (() -> Unit)? = null,
    onClearFailureMessage: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    when (state) {
        ProjectEditorUiState.Loading -> Message("正在加载项目…", modifier)
        is ProjectEditorUiState.NotFound -> RecoveryMessage(
            title = "项目不可用",
            detail = "项目不存在或已被删除。",
            recovery = state.recovery,
            onRestore = onRestoreRecovery,
            onExport = onExportRecovery,
            onClearMessage = onClearRecoveryMessage,
            modifier = modifier,
        )
        is ProjectEditorUiState.Invalid -> RecoveryMessage(
            title = "项目数据无效",
            detail = state.message,
            recovery = state.recovery,
            onRestore = onRestoreRecovery,
            onExport = onExportRecovery,
            onClearMessage = onClearRecoveryMessage,
            modifier = modifier,
        )
        is ProjectEditorUiState.Failed -> RecoveryMessage(
            title = "无法打开项目",
            detail = state.message,
            recovery = state.recovery,
            onRestore = onRestoreRecovery,
            onExport = onExportRecovery,
            onClearMessage = onClearRecoveryMessage,
            modifier = modifier,
        )
        is ProjectEditorUiState.Loaded -> PersistentCanvas(
            state.editorState,
            state.canvasAppearance,
            state.status,
            onPublished,
            onCanvasAppearanceChanged,
            onExitRequested,
            onRetry,
            onFlushRequested,
            isExiting,
            failureActions,
            onExportCurrent,
            onDiscardUnsaved,
            onClearFailureMessage,
            modifier,
        )
    }
}

@Composable
private fun RecoveryMessage(
    title: String,
    detail: String,
    recovery: com.pulenge.plotcanvas.editor.RecoveryUiState,
    onRestore: (RecoveryCopyId) -> Unit,
    onExport: (RecoveryCopySummary) -> Unit,
    onClearMessage: () -> Unit,
    modifier: Modifier,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        UnavailableProjectRecovery(
            title = title,
            detail = detail,
            recovery = recovery,
            onRestore = onRestore,
            onExport = onExport,
            onClearMessage = onClearMessage,
        )
    }
}
@Composable
fun MissingProjectIdScreen(modifier: Modifier = Modifier) = Message("未指定可打开的项目。", modifier)

@Composable
private fun PersistentCanvas(
    initial: EditorState,
    canvasAppearance: com.pulenge.plotcanvas.project.CanvasAppearance,
    status: PersistenceStatus,
    onPublished: (CommandManager) -> Unit,
    onCanvasAppearanceChanged: (CanvasAppearance, CommandManager) -> Unit,
    onExitRequested: ((CommandManager) -> Unit)?,
    onRetry: () -> Unit,
    onFlushRequested: () -> Unit,
    isExiting: Boolean,
    failureActions: SaveFailureActionState,
    onExportCurrent: ((CommandManager) -> Unit)?,
    onDiscardUnsaved: (() -> Unit)?,
    onClearFailureMessage: () -> Unit,
    modifier: Modifier,
) {
    // The session owns transient M5 history while this editor destination is composed.
    // A new destination composition starts from the ViewModel's latest committed graph.
    val session = remember { EditorSessionState(initial) }
    val manager = session.commandManager.value
    var confirmDiscard by remember { mutableStateOf(false) }
    val busy = isExiting || failureActions.busy || failureActions.discardCompleted
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(manager) { onPublished(manager) }
    LaunchedEffect(busy) {
        if (busy) {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
    }
    DisposableEffect(lifecycleOwner, session, onPublished, onFlushRequested) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                onPublished(session.finishNodeTextTransaction())
                onFlushRequested()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler(enabled = onExitRequested != null) {
        if (!busy) {
            val committed = session.finishNodeTextTransaction()
            onPublished(committed)
            onExitRequested?.invoke(committed)
        }
    }
    Box(modifier.fillMaxSize()) {
        InfiniteCanvasContent(
            editorSession = session,
            canvasAppearance = canvasAppearance,
            onCanvasAppearanceChanged = { appearance ->
                onCanvasAppearanceChanged(appearance, session.commandManager.value)
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (status is PersistenceStatus.Failed || failureActions.message != null) {
            fun commitCurrentText(): CommandManager {
                val committed = session.finishNodeTextTransaction()
                onPublished(committed)
                focusManager.clearFocus(force = true)
                keyboard?.hide()
                return committed
            }
            SaveFailurePanel(
                saveFailed = status is PersistenceStatus.Failed,
                message = failureActions.message,
                enabled = !busy && !manager.hasPointerTransaction,
                onRetry = {
                    commitCurrentText()
                    onRetry()
                },
                onExport = onExportCurrent?.let { export -> { export(commitCurrentText()) } },
                onDiscard = onDiscardUnsaved?.let { { confirmDiscard = true } },
                onClearMessage = onClearFailureMessage,
                modifier = Modifier.align(Alignment.BottomStart)
                    .safeDrawingPadding().imePadding().padding(16.dp).widthIn(max = 480.dp),
            )
        }
        if (busy) {
            Box(
                modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        }
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (isExiting) "正在保存…" else failureActions.message ?: "正在结束编辑…")
            }
        }
    }
    if (confirmDiscard && !busy) {
        DiscardUnsavedDialog(
            onConfirm = {
                confirmDiscard = false
                onDiscardUnsaved?.invoke()
            },
            onDismiss = { confirmDiscard = false },
        )
    }
}

@Composable
private fun Message(text: String, modifier: Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text) }
}
