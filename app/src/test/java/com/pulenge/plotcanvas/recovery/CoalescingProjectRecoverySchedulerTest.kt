package com.pulenge.plotcanvas.recovery

import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import com.pulenge.plotcanvas.project.toBoardSnapshot
import java.io.OutputStream
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class CoalescingProjectRecoverySchedulerTest {
    @Test
    fun oneWorkerPerProjectConflatesPendingWritesToLatestSnapshot() = runBlocking {
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondFinished = CompletableDeferred<Unit>()
        val writes = Collections.synchronizedList(mutableListOf<Long>())
        val store = object : EmptyRecoveryStore() {
            override suspend fun write(snapshot: ProjectBoardSnapshot): RecoveryWriteResult {
                writes += snapshot.project.thumbnailRevision
                if (writes.size == 1) {
                    firstStarted.complete(Unit)
                    releaseFirst.await()
                } else {
                    secondFinished.complete(Unit)
                }
                return RecoveryWriteResult.Failure(IllegalStateException("test store"))
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val scheduler = CoalescingProjectRecoveryScheduler(scope, store, Dispatchers.Default)
            scheduler.schedule(snapshot(1L))
            withTimeout(2_000L) { firstStarted.await() }
            scheduler.schedule(snapshot(2L))
            scheduler.schedule(snapshot(3L))
            releaseFirst.complete(Unit)
            withTimeout(2_000L) { secondFinished.await() }

            assertEquals(listOf(1L, 3L), writes.toList())
        } finally {
            scope.cancel()
        }
    }

    private fun snapshot(revision: Long) = ProjectBoardSnapshot(
        project = ProjectMetadata(
            id = ProjectId("coalesced-project"),
            name = "合流",
            createdAtEpochMillis = 0L,
            updatedAtEpochMillis = revision,
            deletionState = ProjectDeletionState.Active,
            manualSortPosition = 0L,
            thumbnailRevision = revision,
        ),
        board = EditorState().toBoardSnapshot(BoardId("coalesced-board")),
    )
}

private open class EmptyRecoveryStore : ProjectRecoveryStore {
    override suspend fun write(snapshot: ProjectBoardSnapshot): RecoveryWriteResult = error("unused")
    override suspend fun list(projectId: ProjectId): List<RecoveryCopySummary> = emptyList()
    override suspend fun listAll(): List<RecoveryCopySummary> = emptyList()
    override suspend fun read(projectId: ProjectId, copyId: RecoveryCopyId): RecoveryReadResult = RecoveryReadResult.NotFound
    override suspend fun export(projectId: ProjectId, copyId: RecoveryCopyId, output: OutputStream): RecoveryExportResult = RecoveryExportResult.NotFound
    override suspend fun deleteCopies(projectIds: Set<ProjectId>) = Unit
}
