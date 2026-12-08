package com.pulenge.plotcanvas.persistence

import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.toBoardSnapshot
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoalescingProjectThumbnailWorkTest {
    @Test
    fun inFlightRevisionFinishesAndPendingRevisionsConflateToLatest() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val processed = Collections.synchronizedList(mutableListOf<Long>())
        val projectId = ProjectId("project")
        val snapshot = EditorState().toBoardSnapshot(BoardId("board"))
        val work = CoalescingProjectThumbnailWork(scope) { request ->
            if (request.revision == 1L) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
            processed += request.revision
        }

        try {
            work.schedule(ThumbnailWorkRequest(projectId, 1L, snapshot))
            withTimeout(2_000L) { firstStarted.await() }
            work.schedule(ThumbnailWorkRequest(projectId, 2L, snapshot))
            work.schedule(ThumbnailWorkRequest(projectId, 3L, snapshot))
            releaseFirst.complete(Unit)
            withTimeout(2_000L) {
                while (processed.size < 2) delay(10L)
            }

            assertEquals(listOf(1L, 3L), processed.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun oneDerivedThumbnailFailureDoesNotKillLaterWork() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val processed = Collections.synchronizedList(mutableListOf<Long>())
        val secondFinished = CompletableDeferred<Unit>()
        val projectId = ProjectId("project")
        val snapshot = EditorState().toBoardSnapshot(BoardId("board"))
        val work = CoalescingProjectThumbnailWork(scope) { request ->
            processed += request.revision
            if (request.revision == 1L) error("derived thumbnail failed")
            secondFinished.complete(Unit)
        }

        try {
            work.schedule(ThumbnailWorkRequest(projectId, 1L, snapshot))
            withTimeout(2_000L) {
                while (1L !in processed) delay(10L)
            }
            work.schedule(ThumbnailWorkRequest(projectId, 2L, snapshot))
            withTimeout(2_000L) { secondFinished.await() }

            assertTrue(processed.containsAll(listOf(1L, 2L)))
        } finally {
            scope.cancel()
        }
    }
}
