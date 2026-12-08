package com.pulenge.plotcanvas.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelStoreOwner
import androidx.navigation.NavType
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pulenge.plotcanvas.editor.ProjectEditorViewModel
import com.pulenge.plotcanvas.exchange.AndroidJuzhiFileExchange
import com.pulenge.plotcanvas.exchange.JUZHI_MIME_TYPE
import com.pulenge.plotcanvas.exchange.JuzhiFileExchangeResult
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.recovery.ProjectRecoveryService
import com.pulenge.plotcanvas.recovery.RecoveryCopySummary
import com.pulenge.plotcanvas.recovery.RecoveryExportResult
import com.pulenge.plotcanvas.recovery.RecoveryRestoreResult
import com.pulenge.plotcanvas.ui.ProjectEditorHost
import com.pulenge.plotcanvas.ui.RecoveryCenterDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HomeRoute = "home"
private const val TrashRoute = "trash"
private const val EditorRoute = "editor"

private data class PendingRecoveryExport(
    val copy: RecoveryCopySummary,
    val editor: ProjectEditorViewModel?,
)

@Composable
fun ProjectApp(
    homeViewModel: ProjectHomeViewModel,
    initialProjectId: ProjectId?,
    editorFor: (ProjectId, ViewModelStoreOwner) -> ProjectEditorViewModel,
    fileExchange: AndroidJuzhiFileExchange,
    recoveryService: ProjectRecoveryService,
    onShareUri: (Uri) -> Unit,
    modifier: Modifier = Modifier,
    initialProjectRequestKey: String? = null,
) {
    val navController = rememberNavController()
    ObserveProjectListDestination(navController, homeViewModel)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val navigationRequestKey = initialProjectRequestKey ?: initialProjectId?.value
    var handledInitialProjectRequestKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingExportProjectId by remember { mutableStateOf<ProjectId?>(null) }
    var pendingRecoveryExport by remember { mutableStateOf<PendingRecoveryExport?>(null) }
    var recoveryCenterOpen by remember { mutableStateOf(false) }
    var recoveryCenterBusy by remember { mutableStateOf(false) }
    var recoveryCenterCopies by remember { mutableStateOf<List<RecoveryCopySummary>>(emptyList()) }
    var recoveryCenterMessage by remember { mutableStateOf<String?>(null) }
    val recoveryExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JUZHI_MIME_TYPE)) { uri ->
        val pending = pendingRecoveryExport
        pendingRecoveryExport = null
        if (uri == null || pending == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri, "wt")
                        ?: return@withContext RecoveryExportResult.Failure(IllegalStateException("无法写入所选位置。"))
                    output.use { recoveryService.export(pending.copy.sourceProjectId, pending.copy.id, it) }
                }
            } catch (error: Throwable) {
                RecoveryExportResult.Failure(error)
            }
            val message = when (result) {
                RecoveryExportResult.Exported -> "已导出本机恢复副本。"
                RecoveryExportResult.NotFound -> "恢复副本已不存在。"
                is RecoveryExportResult.Failure -> "导出恢复副本失败。"
            }
            pending.editor?.reportRecoveryMessage(message) ?: run { recoveryCenterMessage = message }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            when (val result = fileExchange.importFrom(uri)) {
                is JuzhiFileExchangeResult.Success -> {
                    homeViewModel.reportMessage("已导入项目。")
                    navController.navigate(EditorRoute + "/" + result.value.value)
                }
                is JuzhiFileExchangeResult.InvalidFile -> homeViewModel.reportMessage(result.message)
                is JuzhiFileExchangeResult.NotFound -> homeViewModel.reportMessage(result.message)
                is JuzhiFileExchangeResult.Failure -> homeViewModel.reportMessage(
                    "导入失败：" + (result.cause.message ?: "无法读取所选文件。"),
                )
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JUZHI_MIME_TYPE)) { uri ->
        val projectId = pendingExportProjectId
        pendingExportProjectId = null
        if (uri == null || projectId == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (val result = fileExchange.exportTo(projectId, uri)) {
                is JuzhiFileExchangeResult.Success -> {
                    homeViewModel.clearManagement()
                    homeViewModel.reportMessage("已导出 .juzhi 项目文件。")
                }
                is JuzhiFileExchangeResult.InvalidFile -> homeViewModel.reportMessage(result.message)
                is JuzhiFileExchangeResult.NotFound -> homeViewModel.reportMessage(result.message)
                is JuzhiFileExchangeResult.Failure -> homeViewModel.reportMessage("导出失败，请重试。")
            }
        }
    }
    LaunchedEffect(initialProjectId, navigationRequestKey) {
        if (initialProjectId != null && handledInitialProjectRequestKey != navigationRequestKey) {
            navController.navigate(EditorRoute + "/" + initialProjectId.value)
            handledInitialProjectRequestKey = navigationRequestKey
        }
    }
    NavHost(navController, startDestination = HomeRoute, modifier = modifier) {
        composable(HomeRoute) {
            ProjectHomeScreen(
                viewModel = homeViewModel,
                inTrash = false,
                onOpen = { navController.navigate(EditorRoute + "/" + it.value) },
                onOpenTrash = { navController.navigate(TrashRoute) },
                onLeaveTrash = {},
                onImport = { importLauncher.launch(arrayOf(JUZHI_MIME_TYPE, "application/json", "application/octet-stream")) },
                onOpenRecovery = {
                    recoveryCenterOpen = true
                    recoveryCenterBusy = true
                    recoveryCenterMessage = null
                    scope.launch {
                        try {
                            recoveryCenterCopies = recoveryService.listAll()
                        } catch (error: Throwable) {
                            recoveryCenterMessage = "无法读取本机恢复副本。"
                        } finally {
                            recoveryCenterBusy = false
                        }
                    }
                },
                onExport = { projectId ->
                    pendingExportProjectId = projectId
                    exportLauncher.launch("juzhi-project.juzhi")
                },
                onShare = { projectId ->
                    scope.launch {
                        when (val result = fileExchange.createShareUri(projectId)) {
                            is JuzhiFileExchangeResult.Success -> {
                                homeViewModel.clearManagement()
                                onShareUri(result.value)
                            }
                            is JuzhiFileExchangeResult.InvalidFile -> homeViewModel.reportMessage(result.message)
                            is JuzhiFileExchangeResult.NotFound -> homeViewModel.reportMessage(result.message)
                            is JuzhiFileExchangeResult.Failure -> homeViewModel.reportMessage("准备分享文件失败，请重试。")
                        }
                    }
                },
            )
        }
        composable(TrashRoute) {
            ProjectHomeScreen(
                viewModel = homeViewModel,
                inTrash = true,
                onOpen = {},
                onOpenTrash = {},
                onLeaveTrash = { navController.popBackStack() },
                onImport = {},
                onOpenRecovery = {},
                onExport = {},
                onShare = {},
            )
        }
        composable(
            route = EditorRoute + "/{projectId}",
            arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
        ) { entry ->
            val projectId = ProjectId(requireNotNull(entry.arguments?.getString("projectId")))
            val editor = editorFor(projectId, entry)
            val failureActions by editor.failureActions.collectAsState()
            var exitInProgress by remember(entry) { mutableStateOf(false) }
            val emergencyExportLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument(JUZHI_MIME_TYPE),
            ) { uri -> editor.exportEmergencyTo(uri, fileExchange) }
            LaunchedEffect(editor, failureActions.discardCompleted) {
                if (failureActions.discardCompleted && navController.currentBackStackEntry === entry) {
                    navController.popBackStack(HomeRoute, inclusive = false)
                }
            }
            LaunchedEffect(editor) {
                editor.recoveredProjects.collect { recoveredProjectId ->
                    navController.navigate(EditorRoute + "/" + recoveredProjectId.value)
                }
            }
            ProjectEditorHost(
                state = editor.state.collectAsState().value,
                onPublished = editor::publish,
                onCanvasAppearanceChanged = editor::updateCanvasAppearance,
                isExiting = exitInProgress,
                failureActions = failureActions,
                onExportCurrent = { manager ->
                    if (!exitInProgress && !failureActions.busy) {
                        editor.publish(manager)
                        scope.launch {
                            if (editor.prepareEmergencyExport(manager)) {
                                try {
                                    emergencyExportLauncher.launch("juzhi-unsaved.juzhi")
                                } catch (error: Exception) {
                                    editor.finishEmergencyExport("无法打开另存位置选择器，当前内容仍保留，请重试。")
                                }
                            }
                        }
                    }
                },
                onDiscardUnsaved = editor::discardUnsavedAndExit,
                onClearFailureMessage = editor::clearFailureActionMessage,
                onExitRequested = { manager ->
                    if (!exitInProgress && !failureActions.busy) {
                        exitInProgress = true
                        editor.publish(manager)
                        scope.launch {
                            var exited = false
                            try {
                                if (editor.flushAndAwait() && navController.currentBackStackEntry === entry) {
                                    exited = navController.popBackStack()
                                }
                            } finally {
                                if (!exited) exitInProgress = false
                            }
                        }
                    }
                },
                onRetry = editor::retry,
                onFlushRequested = editor::flush,
                onRestoreRecovery = editor::restoreRecovery,
                onExportRecovery = { copy ->
                    pendingRecoveryExport = PendingRecoveryExport(copy, editor)
                    recoveryExportLauncher.launch("juzhi-recovery-${copy.savedAtEpochMillis}.juzhi")
                },
                onClearRecoveryMessage = editor::clearRecoveryMessage,
                modifier = Modifier,
            )
        }
    }
    if (recoveryCenterOpen) {
        RecoveryCenterDialog(
            copies = recoveryCenterCopies,
            busy = recoveryCenterBusy,
            message = recoveryCenterMessage,
            onDismiss = {
                recoveryCenterOpen = false
                recoveryCenterMessage = null
            },
            onRestore = { copy ->
                if (!recoveryCenterBusy) {
                    recoveryCenterBusy = true
                    recoveryCenterMessage = null
                    scope.launch {
                        when (val result = recoveryService.restore(copy.sourceProjectId, copy.id, System.currentTimeMillis())) {
                            is RecoveryRestoreResult.Restored -> {
                                recoveryCenterOpen = false
                                navController.navigate(EditorRoute + "/" + result.projectId.value)
                            }
                            RecoveryRestoreResult.NotFound -> recoveryCenterMessage = "恢复副本已不存在。"
                            is RecoveryRestoreResult.Invalid -> recoveryCenterMessage = result.message
                            is RecoveryRestoreResult.Failure -> recoveryCenterMessage =
                                "恢复失败：" + (result.cause.message ?: "无法创建恢复项目。")
                        }
                        recoveryCenterBusy = false
                    }
                }
            },
            onExport = { copy ->
                pendingRecoveryExport = PendingRecoveryExport(copy, null)
                recoveryExportLauncher.launch("juzhi-recovery-${copy.savedAtEpochMillis}.juzhi")
            },
            onClearMessage = { recoveryCenterMessage = null },
        )
    }
}

/** Only the current navigation entry owns the shared list, not every composed destination. */
@Composable
internal fun ObserveProjectListDestination(
    navController: NavHostController,
    homeViewModel: ProjectHomeViewModel,
) {
    val entry by navController.currentBackStackEntryAsState()
    LaunchedEffect(entry, homeViewModel) {
        when (entry?.destination?.route) {
            HomeRoute -> homeViewModel.observeHome()
            TrashRoute -> homeViewModel.observeTrash()
        }
    }
}
