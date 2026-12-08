package com.pulenge.plotcanvas.recovery

import android.app.Application
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.editor.ProjectEditorUiState
import com.pulenge.plotcanvas.editor.ProjectEditorViewModel
import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.persistence.ProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.ProjectImportResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectRepository
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectId
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProjectRecoveryDoubleSubmitTest {
    @Test
    fun repeatedRestoreTapWhileBusyStartsOnlyOneImport() = runBlocking {
        val projectId = ProjectId("double-restore-source")
        val copy = RecoveryCopySummary(
            id = RecoveryCopyId("10-1-double.juzhi"),
            sourceProjectId = projectId,
            projectName = "双击保护",
            savedAtEpochMillis = 10L,
            revision = 1L,
        )
        val readStarted = CompletableDeferred<Unit>()
        val releaseRead = CompletableDeferred<Unit>()
        val store = BlockingReadStore(copy, readStarted, releaseRead)
        val service = ProjectRecoveryService(store, UnusedExchangeRepository)
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val viewModel = ProjectEditorViewModel(application, projectId, InvalidProjectRepository, service)
        withTimeout(2_000L) { viewModel.state.filterIsInstance<ProjectEditorUiState.Invalid>().first() }

        viewModel.restoreRecovery(copy.id)
        viewModel.restoreRecovery(copy.id)
        withTimeout(2_000L) { readStarted.await() }

        assertEquals(1, store.readCount)
        releaseRead.complete(Unit)
        val finished = withTimeout(2_000L) {
            viewModel.state.filterIsInstance<ProjectEditorUiState.Invalid>().first { !it.recovery.busy }
        }
        assertFalse(finished.recovery.busy)
        assertEquals(1, store.readCount)
    }

    private class BlockingReadStore(
        private val copy: RecoveryCopySummary,
        private val readStarted: CompletableDeferred<Unit>,
        private val releaseRead: CompletableDeferred<Unit>,
    ) : ProjectRecoveryStore {
        var readCount: Int = 0
            private set

        override suspend fun list(projectId: ProjectId): List<RecoveryCopySummary> = listOf(copy)
        override suspend fun listAll(): List<RecoveryCopySummary> = listOf(copy)
        override suspend fun read(projectId: ProjectId, copyId: RecoveryCopyId): RecoveryReadResult {
            readCount++
            readStarted.complete(Unit)
            releaseRead.await()
            return RecoveryReadResult.NotFound
        }

        override suspend fun write(snapshot: com.pulenge.plotcanvas.project.ProjectBoardSnapshot): RecoveryWriteResult = error("unused")
        override suspend fun export(projectId: ProjectId, copyId: RecoveryCopyId, output: OutputStream): RecoveryExportResult = error("unused")
        override suspend fun deleteCopies(projectIds: Set<ProjectId>) = Unit
    }

    private object InvalidProjectRepository : ProjectRepository {
        override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult = ProjectLoadResult.InvalidData("invalid")
        override suspend fun saveBoard(projectId: ProjectId, snapshot: BoardSnapshot, savedAtEpochMillis: Long): ProjectSaveResult = ProjectSaveResult.NotFound
    }

    private object UnusedExchangeRepository : ProjectExchangeRepository {
        override suspend fun importProject(value: JuzhiImportProject, importedAtEpochMillis: Long): ProjectImportResult = error("unused")
    }
}
