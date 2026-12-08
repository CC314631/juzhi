package com.pulenge.plotcanvas.recovery

import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.persistence.ProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.ProjectImportResult
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectId
import java.io.OutputStream

@JvmInline
value class RecoveryCopyId(val value: String) {
    init {
        require(value.isNotBlank()) { "Recovery copy ID must not be blank." }
    }
}

data class RecoveryCopySummary(
    val id: RecoveryCopyId,
    val sourceProjectId: ProjectId,
    val projectName: String,
    val savedAtEpochMillis: Long,
    val revision: Long,
)

sealed interface RecoveryWriteResult {
    data class Written(val copy: RecoveryCopySummary) : RecoveryWriteResult
    data class Failure(val cause: Throwable) : RecoveryWriteResult
}

sealed interface RecoveryReadResult {
    data class Loaded(val project: JuzhiImportProject) : RecoveryReadResult
    data object NotFound : RecoveryReadResult
    data class Invalid(val message: String) : RecoveryReadResult
    data class Failure(val cause: Throwable) : RecoveryReadResult
}

sealed interface RecoveryExportResult {
    data object Exported : RecoveryExportResult
    data object NotFound : RecoveryExportResult
    data class Failure(val cause: Throwable) : RecoveryExportResult
}

sealed interface RecoveryRestoreResult {
    data class Restored(val projectId: ProjectId) : RecoveryRestoreResult
    data object NotFound : RecoveryRestoreResult
    data class Invalid(val message: String) : RecoveryRestoreResult
    data class Failure(val cause: Throwable) : RecoveryRestoreResult
}

interface ProjectRecoveryCleaner {
    suspend fun deleteCopies(projectIds: Set<ProjectId>)
}

interface ProjectRecoveryStore : ProjectRecoveryCleaner {
    suspend fun write(snapshot: ProjectBoardSnapshot): RecoveryWriteResult
    suspend fun list(projectId: ProjectId): List<RecoveryCopySummary>
    suspend fun listAll(): List<RecoveryCopySummary>
    suspend fun read(projectId: ProjectId, copyId: RecoveryCopyId): RecoveryReadResult
    suspend fun export(projectId: ProjectId, copyId: RecoveryCopyId, output: OutputStream): RecoveryExportResult
    override suspend fun deleteCopies(projectIds: Set<ProjectId>)
}

fun interface ProjectRecoveryScheduler {
    fun schedule(snapshot: ProjectBoardSnapshot)
}

class ProjectRecoveryService(
    private val store: ProjectRecoveryStore,
    private val exchangeRepository: ProjectExchangeRepository,
) {
    suspend fun list(projectId: ProjectId): List<RecoveryCopySummary> = store.list(projectId)

    suspend fun listAll(): List<RecoveryCopySummary> = store.listAll()

    suspend fun restore(
        sourceProjectId: ProjectId,
        copyId: RecoveryCopyId,
        restoredAtEpochMillis: Long,
    ): RecoveryRestoreResult = when (val read = store.read(sourceProjectId, copyId)) {
        is RecoveryReadResult.Loaded -> when (val imported = exchangeRepository.importProject(read.project, restoredAtEpochMillis)) {
            is ProjectImportResult.Imported -> RecoveryRestoreResult.Restored(imported.projectId)
            is ProjectImportResult.InvalidData -> RecoveryRestoreResult.Invalid(imported.message)
            is ProjectImportResult.Failure -> RecoveryRestoreResult.Failure(imported.cause)
        }
        RecoveryReadResult.NotFound -> RecoveryRestoreResult.NotFound
        is RecoveryReadResult.Invalid -> RecoveryRestoreResult.Invalid(read.message)
        is RecoveryReadResult.Failure -> RecoveryRestoreResult.Failure(read.cause)
    }

    suspend fun export(
        sourceProjectId: ProjectId,
        copyId: RecoveryCopyId,
        output: OutputStream,
    ): RecoveryExportResult = store.export(sourceProjectId, copyId, output)
}
