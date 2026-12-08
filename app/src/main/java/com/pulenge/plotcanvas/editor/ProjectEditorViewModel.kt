package com.pulenge.plotcanvas.editor

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pulenge.plotcanvas.persistence.EditorPersistenceCoordinator
import com.pulenge.plotcanvas.persistence.PersistenceStatus
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectRepository
import com.pulenge.plotcanvas.persistence.room.PlotCanvasDatabase
import com.pulenge.plotcanvas.persistence.room.RoomProjectRepository
import com.pulenge.plotcanvas.exchange.AndroidJuzhiFileExchange
import com.pulenge.plotcanvas.exchange.JuzhiFileExchangeResult
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.toBoardSnapshot
import com.pulenge.plotcanvas.recovery.ProjectRecoveryService
import com.pulenge.plotcanvas.recovery.RecoveryCopyId
import com.pulenge.plotcanvas.recovery.RecoveryCopySummary
import com.pulenge.plotcanvas.recovery.RecoveryRestoreResult
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

data class SaveFailureActionState(
    val exporting: Boolean = false,
    val discarding: Boolean = false,
    val discardCompleted: Boolean = false,
    val message: String? = null,
) {
    val busy: Boolean get() = exporting || discarding
}

data class RecoveryUiState(
    val copies: List<RecoveryCopySummary> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
)

sealed interface ProjectEditorUiState {
    data object Loading : ProjectEditorUiState
    data class Loaded(
        val boardId: BoardId,
        val editorState: EditorState,
        val canvasAppearance: CanvasAppearance,
        val status: PersistenceStatus = PersistenceStatus.Saved,
    ) : ProjectEditorUiState
    data class NotFound(val recovery: RecoveryUiState = RecoveryUiState()) : ProjectEditorUiState
    data class Invalid(val message: String, val recovery: RecoveryUiState = RecoveryUiState()) : ProjectEditorUiState
    data class Failed(val message: String, val recovery: RecoveryUiState = RecoveryUiState()) : ProjectEditorUiState
}

class ProjectEditorViewModel(
    application: Application,
    private val projectId: ProjectId,
    private val repository: ProjectRepository = RoomProjectRepository(PlotCanvasDatabase.create(application)),
    private val recoveryService: ProjectRecoveryService? = null,
) : AndroidViewModel(application) {
    private val mutableState = MutableStateFlow<ProjectEditorUiState>(ProjectEditorUiState.Loading)
    val state: StateFlow<ProjectEditorUiState> = mutableState.asStateFlow()
    private val mutableRecoveredProjects = MutableSharedFlow<ProjectId>()
    val recoveredProjects = mutableRecoveredProjects.asSharedFlow()
    private var coordinator: EditorPersistenceCoordinator? = null
    private var loadedProjectMetadata: ProjectMetadata? = null
    private var pendingEmergencyExport: ProjectBoardSnapshot? = null
    private var emergencyExportJob: Job? = null
    private var abandoning = false
    private val mutableFailureActions = MutableStateFlow(SaveFailureActionState())
    val failureActions: StateFlow<SaveFailureActionState> = mutableFailureActions.asStateFlow()

    init {
        viewModelScope.launch {
            when (val result = repository.loadProject(projectId)) {
                is ProjectLoadResult.Loaded -> {
                    loadedProjectMetadata = result.value.project
                    val board = result.value.board
                    val editorState = board.validatedEditorState()
                    coordinator = EditorPersistenceCoordinator(
                        scope = viewModelScope,
                        repository = repository,
                        projectId = projectId,
                        initialSnapshot = board,
                        initialEditorState = editorState,
                        nowEpochMillis = System::currentTimeMillis,
                        onStatus = ::setStatus,
                    )
                    mutableState.value = ProjectEditorUiState.Loaded(
                        boardId = board.boardId,
                        editorState = editorState,
                        canvasAppearance = board.canvasAppearance,
                    )
                }
                ProjectLoadResult.NotFound -> mutableState.value = ProjectEditorUiState.NotFound(loadRecoveryState())
                is ProjectLoadResult.InvalidData -> mutableState.value = ProjectEditorUiState.Invalid(result.message, loadRecoveryState())
                is ProjectLoadResult.Failure -> mutableState.value = ProjectEditorUiState.Failed(
                    result.cause.message ?: "无法读取项目。",
                    loadRecoveryState(),
                )
            }
        }
    }

    fun restoreRecovery(copyId: RecoveryCopyId) {
        val service = recoveryService ?: return
        if (currentRecoveryState()?.busy != false) return
        updateRecovery { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            when (val result = service.restore(projectId, copyId, System.currentTimeMillis())) {
                is RecoveryRestoreResult.Restored -> {
                    updateRecovery { it.copy(busy = false) }
                    mutableRecoveredProjects.emit(result.projectId)
                }
                RecoveryRestoreResult.NotFound -> updateRecovery {
                    it.copy(busy = false, message = "恢复副本已不存在。")
                }
                is RecoveryRestoreResult.Invalid -> updateRecovery {
                    it.copy(busy = false, message = result.message)
                }
                is RecoveryRestoreResult.Failure -> updateRecovery {
                    it.copy(busy = false, message = "恢复失败：" + (result.cause.message ?: "无法创建恢复项目。"))
                }
            }
        }
    }

    fun reportRecoveryMessage(message: String) {
        updateRecovery { it.copy(message = message) }
    }

    fun clearRecoveryMessage() {
        updateRecovery { it.copy(message = null) }
    }

    private suspend fun loadRecoveryState(): RecoveryUiState = try {
        RecoveryUiState(copies = recoveryService?.list(projectId).orEmpty())
    } catch (error: Throwable) {
        RecoveryUiState(message = "无法读取本机恢复副本。")
    }

    private fun updateRecovery(transform: (RecoveryUiState) -> RecoveryUiState) {
        mutableState.value = when (val current = mutableState.value) {
            is ProjectEditorUiState.NotFound -> current.copy(recovery = transform(current.recovery))
            is ProjectEditorUiState.Invalid -> current.copy(recovery = transform(current.recovery))
            is ProjectEditorUiState.Failed -> current.copy(recovery = transform(current.recovery))
            else -> current
        }
    }
    private fun currentRecoveryState(): RecoveryUiState? = when (val current = mutableState.value) {
        is ProjectEditorUiState.NotFound -> current.recovery
        is ProjectEditorUiState.Invalid -> current.recovery
        is ProjectEditorUiState.Failed -> current.recovery
        else -> null
    }

    fun publish(manager: CommandManager) {
        if (abandoning) return
        val loaded = mutableState.value as? ProjectEditorUiState.Loaded ?: return
        if (loaded.editorState != manager.editorState) {
            mutableState.value = loaded.copy(editorState = manager.editorState)
        }
        if (!manager.hasPointerTransaction && !manager.hasTextTransaction) {
            coordinator?.submit(manager.editorState, loaded.canvasAppearance)
        }
    }

    fun updateCanvasAppearance(appearance: CanvasAppearance, manager: CommandManager) {
        if (abandoning) return
        val loaded = mutableState.value as? ProjectEditorUiState.Loaded ?: return
        if (loaded.canvasAppearance == appearance) return
        mutableState.value = loaded.copy(editorState = manager.editorState, canvasAppearance = appearance)
        if (!manager.hasPointerTransaction && !manager.hasTextTransaction) {
            coordinator?.submit(manager.editorState, appearance)
        }
    }

    fun flush() { if (!abandoning) coordinator?.flush() }

    suspend fun flushAndAwait(): Boolean = !abandoning && (coordinator?.flushAndAwait() ?: false)

    fun retry() { if (!abandoning) coordinator?.retryNow() }

    /** Freeze the committed session, not the older Room board. Never put this large graph in a Bundle. */
    suspend fun prepareEmergencyExport(manager: CommandManager): Boolean {
        if (abandoning || mutableFailureActions.value.busy) return false
        val loaded = mutableState.value as? ProjectEditorUiState.Loaded ?: return false
        val metadata = loadedProjectMetadata ?: return false
        if (manager.hasPointerTransaction || manager.hasTextTransaction) {
            mutableFailureActions.value = SaveFailureActionState(message = "请先结束当前手势或文字编辑，再另存。")
            return false
        }
        mutableFailureActions.value = SaveFailureActionState(exporting = true, message = "正在准备另存…")
        return try {
            val snapshot = withContext(Dispatchers.Default) {
                ProjectBoardSnapshot(
                    project = metadata.copy(updatedAtEpochMillis = maxOf(metadata.createdAtEpochMillis, System.currentTimeMillis())),
                    board = manager.editorState.toBoardSnapshot(loaded.boardId, loaded.canvasAppearance),
                )
            }
            pendingEmergencyExport = snapshot
            mutableFailureActions.value = SaveFailureActionState(exporting = true, message = "请选择另存位置。")
            true
        } catch (error: CancellationException) {
            finishEmergencyExport("另存准备已中断，当前内容仍保留。")
            throw error
        } catch (error: Exception) {
            finishEmergencyExport("无法准备另存文件，当前内容仍保留，请重试。")
            false
        }
    }

    /** The ViewModel owns the write, so a configuration change does not cancel a started export. */
    fun exportEmergencyTo(uri: Uri?, fileExchange: AndroidJuzhiFileExchange) {
        if (abandoning || emergencyExportJob?.isActive == true) return
        if (uri == null) {
            finishEmergencyExport("已取消另存，当前内容仍保留。")
            return
        }
        val snapshot = pendingEmergencyExport
        pendingEmergencyExport = null
        if (snapshot == null) {
            finishEmergencyExport("编辑会话已重建或没有待另存内容，请重新另存当前画布。")
            return
        }
        mutableFailureActions.value = SaveFailureActionState(exporting = true, message = "正在另存当前画布…")
        emergencyExportJob = viewModelScope.launch {
            try {
                val message = when (val result = fileExchange.exportSnapshotTo(snapshot, uri)) {
                    is JuzhiFileExchangeResult.Success -> "已另存当前画布；这不代表本地数据库保存已恢复。"
                    is JuzhiFileExchangeResult.InvalidFile -> result.message + " 当前内容仍保留。"
                    is JuzhiFileExchangeResult.NotFound -> result.message + " 当前内容仍保留。"
                    is JuzhiFileExchangeResult.Failure -> "另存失败，目标文件可能不完整；当前内容仍保留，请重新选择位置。"
                }
                finishEmergencyExport(message)
            } catch (error: CancellationException) {
                finishEmergencyExport("另存已中断，目标文件可能不完整；当前内容仍保留。")
                throw error
            } catch (error: Exception) {
                finishEmergencyExport("另存失败，当前内容仍保留，请重试。")
            }
        }
    }

    fun finishEmergencyExport(message: String) {
        pendingEmergencyExport = null
        mutableFailureActions.value = mutableFailureActions.value.copy(exporting = false, message = message)
    }

    fun clearFailureActionMessage() {
        if (!mutableFailureActions.value.busy) {
            mutableFailureActions.value = mutableFailureActions.value.copy(message = null)
        }
    }

    /** Call only after explicit confirmation. Already successful Room transactions are not undone. */
    fun discardUnsavedAndExit() {
        if (abandoning || mutableFailureActions.value.busy) return
        abandoning = true
        pendingEmergencyExport = null
        mutableFailureActions.value = SaveFailureActionState(discarding = true, message = "正在结束保存并返回…")
        viewModelScope.launch {
            coordinator?.abandonAndAwaitIdle()
            mutableFailureActions.value = SaveFailureActionState(discardCompleted = true)
        }
    }

    override fun onCleared() {
        pendingEmergencyExport = null
        coordinator?.close()
        super.onCleared()
    }

    private fun setStatus(status: PersistenceStatus) {
        val loaded = mutableState.value as? ProjectEditorUiState.Loaded ?: return
        mutableState.value = loaded.copy(status = status)
    }

    class Factory(
        private val application: Application,
        private val projectId: ProjectId,
        private val repository: ProjectRepository,
        private val recoveryService: ProjectRecoveryService? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(ProjectEditorViewModel::class.java))
            return ProjectEditorViewModel(application, projectId, repository, recoveryService) as T
        }
    }
}
