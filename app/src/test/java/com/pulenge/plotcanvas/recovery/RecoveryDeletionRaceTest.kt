package com.pulenge.plotcanvas.recovery

import com.pulenge.plotcanvas.editor.EditorState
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryDeletionRaceTest {
    @Test
    fun permanentDeleteWaitsForInFlightPublishThenCleansAndRejectsLateSchedules() = runBlocking {
        val writeStarted = CompletableDeferred<Unit>()
        val releaseWrite = CompletableDeferred<Unit>()
        val deleted = CompletableDeferred<Unit>()
        val store = BlockingRecoveryStore(writeStarted, releaseWrite)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val scheduler = CoalescingProjectRecoveryScheduler(scope, store, Dispatchers.Default)
            scheduler.schedule(snapshot(1L))
            withTimeout(2_000L) { writeStarted.await() }

            val deleteJob = launch {
                scheduler.deleteCopies(setOf(ProjectIdValue))
                deleted.complete(Unit)
            }
            delay(50L)
            assertFalse("cleanup must wait for the in-flight writer", deleted.isCompleted)

            releaseWrite.complete(Unit)
            withTimeout(2_000L) { deleteJob.join() }
            assertTrue(store.publishedRevisions.isEmpty())
            assertEquals(1, store.deleteCount)

            scheduler.schedule(snapshot(2L))
            delay(100L)
            assertEquals(listOf(1L), store.attemptedRevisions.toList())
            assertTrue(store.publishedRevisions.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    private fun snapshot(revision: Long) = ProjectBoardSnapshot(
        project = ProjectMetadata(
            id = ProjectIdValue,
            name = "删除竞态",
            createdAtEpochMillis = 0L,
            updatedAtEpochMillis = revision,
            deletionState = ProjectDeletionState.Active,
            manualSortPosition = 0L,
            thumbnailRevision = revision,
        ),
        board = EditorState().toBoardSnapshot(BoardId("delete-race-board")),
    )

    private class BlockingRecoveryStore(
        private val writeStarted: CompletableDeferred<Unit>,
        private val releaseWrite: CompletableDeferred<Unit>,
    ) : ProjectRecoveryStore {
        val attemptedRevisions = Collections.synchronizedList(mutableListOf<Long>())
        val publishedRevisions = Collections.synchronizedList(mutableListOf<Long>())
        var deleteCount: Int = 0
            private set

        override suspend fun write(snapshot: ProjectBoardSnapshot): RecoveryWriteResult {
            val revision = snapshot.project.thumbnailRevision
            attemptedRevisions += revision
            writeStarted.complete(Unit)
            withContext(NonCancellable) { releaseWrite.await() }
            publishedRevisions += revision
            return RecoveryWriteResult.Failure(IllegalStateException("test store"))
        }

        override suspend fun deleteCopies(projectIds: Set<ProjectId>) {
            deleteCount++
            publishedRevisions.clear()
        }

        override suspend fun list(projectId: ProjectId): List<RecoveryCopySummary> = emptyList()
        override suspend fun listAll(): List<RecoveryCopySummary> = emptyList()
        override suspend fun read(projectId: ProjectId, copyId: RecoveryCopyId): RecoveryReadResult = RecoveryReadResult.NotFound
        override suspend fun export(projectId: ProjectId, copyId: RecoveryCopyId, output: OutputStream): RecoveryExportResult = RecoveryExportResult.NotFound
    }

    private companion object {
        val ProjectIdValue = ProjectId("delete-race-project")
    }
}
