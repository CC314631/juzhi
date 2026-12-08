package com.pulenge.plotcanvas.persistence

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.toBoardSnapshot
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorPersistenceAbandonTest {
    @Test
    fun abandoningDebouncedWorkBlocksEveryLaterSubmissionWithoutCancellingScope() = runBlocking {
        Fixture(debounceMillis = 40L).use { fixture ->
            fixture.submit("not yet saved")
            fixture.coordinator.abandonAndAwaitIdle()
            fixture.submit("late publish from lifecycle")
            fixture.coordinator.flush()
            fixture.coordinator.retryNow()

            assertFalse(fixture.coordinator.flushAndAwait())
            delay(100L)
            assertEquals(0, fixture.repository.attempts.get())
            assertEquals(0, fixture.snapshotConstructions.get())
            assertTrue(fixture.scope.isActive)
            assertTrue(fixture.statuses.isEmpty())
        }
    }

    @Test
    fun queuedSaveIsDiscardedButStartedSuccessfulSaveFinishesBeforeAbandonReturns() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        Fixture(saveResult = {
            started.complete(Unit)
            release.await()
            ProjectSaveResult.Saved
        }).use { fixture ->
            fixture.submit("already started")
            fixture.coordinator.flush()
            withTimeout(2_000L) { started.await() }
            fixture.submit("queued and then abandoned")
            fixture.coordinator.flush()
            val abandon = async(start = CoroutineStart.UNDISPATCHED) {
                fixture.coordinator.abandonAndAwaitIdle()
            }
            try {
                assertFalse(abandon.isCompleted)
                val statusCount = fixture.statuses.size
                release.complete(Unit)
                withTimeout(2_000L) { abandon.await() }

                assertEquals(1, fixture.repository.attempts.get())
                assertEquals("already started", fixture.repository.saved.single().nodes.single().text)
                assertEquals(statusCount, fixture.statuses.size)
                assertTrue(fixture.scope.isActive)
            } finally {
                release.complete(Unit)
                abandon.cancel()
            }
        }
    }

    @Test
    fun failedStartedSaveDoesNotPublishFailureOrScheduleRetryAfterAbandonment() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        Fixture(saveResult = {
            started.complete(Unit)
            release.await()
            ProjectSaveResult.Failure(IllegalStateException("storage unavailable"))
        }).use { fixture ->
            fixture.submit("failed in-flight save")
            fixture.coordinator.flush()
            withTimeout(2_000L) { started.await() }
            val abandon = async(start = CoroutineStart.UNDISPATCHED) {
                fixture.coordinator.abandonAndAwaitIdle()
            }
            try {
                val statusCount = fixture.statuses.size
                assertFalse(abandon.isCompleted)
                release.complete(Unit)
                withTimeout(2_000L) { abandon.await() }
                fixture.coordinator.retryNow()
                assertEquals(1, fixture.repository.attempts.get())
                assertEquals(statusCount, fixture.statuses.size)
                assertTrue(fixture.repository.saved.isEmpty())
            } finally {
                release.complete(Unit)
                abandon.cancel()
            }
        }
    }

    @Test
    fun alreadyScheduledTwoSecondRetryIsCancelled() = runBlocking {
        Fixture(saveResult = { ProjectSaveResult.Failure(IllegalStateException("storage unavailable")) }).use { fixture ->
            fixture.submit("retain until explicit abandonment")
            assertFalse(fixture.coordinator.flushAndAwait())
            assertTrue(fixture.statuses.last() is PersistenceStatus.Failed)
            fixture.coordinator.abandonAndAwaitIdle()
            val statusCount = fixture.statuses.size

            delay(2_150L)

            assertEquals(1, fixture.repository.attempts.get())
            assertEquals(statusCount, fixture.statuses.size)
            assertTrue(fixture.scope.isActive)
        }
    }

    @Test
    fun snapshotBuildingCannotStartRepositoryWriteAfterAbandonment() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        Fixture(
            snapshotDispatcher = Dispatchers.Default,
            beforeSnapshot = {
                started.complete(Unit)
                check(release.await(5L, TimeUnit.SECONDS))
            },
        ).use { fixture ->
            fixture.submit("snapshot under construction")
            val save = async { fixture.coordinator.flushAndAwait() }
            val abandon = try {
                withTimeout(2_000L) { started.await() }
                async(start = CoroutineStart.UNDISPATCHED) { fixture.coordinator.abandonAndAwaitIdle() }
            } catch (error: Throwable) {
                release.countDown()
                save.cancel()
                throw error
            }
            try {
                assertFalse(abandon.isCompleted)
                release.countDown()
                withTimeout(2_000L) { abandon.await() }
                assertFalse(withTimeout(2_000L) { save.await() })
                assertEquals(0, fixture.repository.attempts.get())
                assertTrue(fixture.statuses.isEmpty())
            } finally {
                release.countDown()
                save.cancel()
                abandon.cancel()
            }
        }
    }

    @Test
    fun snapshotFailureIsObservableAndCanBeAbandonedWithoutCrashingWorker() = runBlocking {
        Fixture(beforeSnapshot = { throw IllegalArgumentException("invalid snapshot") }).use { fixture ->
            fixture.submit("cannot build snapshot")

            assertFalse(fixture.coordinator.flushAndAwait())
            val failure = fixture.statuses.single() as PersistenceStatus.Failed
            assertTrue(failure.cause is IllegalArgumentException)
            fixture.coordinator.abandonAndAwaitIdle()

            assertEquals(0, fixture.repository.attempts.get())
            assertTrue(fixture.scope.isActive)
        }
    }

    @Test
    fun abandonmentIsIdempotentAndDoesNotUndoPreviouslySuccessfulSave() = runBlocking {
        Fixture().use { fixture ->
            fixture.submit("durably saved")
            assertTrue(fixture.coordinator.flushAndAwait())
            fixture.submit("only pending")

            repeat(3) { fixture.coordinator.abandonAndAwaitIdle() }
            fixture.coordinator.close()

            assertEquals(1, fixture.repository.attempts.get())
            assertEquals("durably saved", fixture.repository.saved.single().nodes.single().text)
            assertFalse(fixture.coordinator.flushAndAwait())
        }
    }

    @Test
    fun otherCoordinatorInSameScopeCanStillSaveAfterFirstIsAbandoned() = runBlocking {
        Fixture().use { fixture ->
            val otherRepository = RecordingRepository { ProjectSaveResult.Saved }
            val other = EditorPersistenceCoordinator(
                scope = fixture.scope,
                repository = otherRepository,
                projectId = ProjectId("other-project"),
                initialSnapshot = initial.toBoardSnapshot(BoardId("other-board")),
                initialEditorState = initial,
                nowEpochMillis = { 42L },
                onStatus = {},
                debounceMillis = 60_000L,
                snapshotDispatcher = Dispatchers.Unconfined,
            )
            try {
                fixture.coordinator.abandonAndAwaitIdle()
                other.submit(initial.updateNodeText(PlotNodeId(1L), "other project"), CanvasAppearance())

                assertTrue(other.flushAndAwait())
                assertEquals(0, fixture.repository.attempts.get())
                assertEquals(1, otherRepository.attempts.get())
                assertTrue(fixture.scope.isActive)
            } finally {
                other.close()
            }
        }
    }

    private class Fixture(
        debounceMillis: Long = 60_000L,
        snapshotDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        beforeSnapshot: () -> Unit = {},
        saveResult: suspend (BoardSnapshot) -> ProjectSaveResult = { ProjectSaveResult.Saved },
    ) : Closeable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repository = RecordingRepository(saveResult)
        val snapshotConstructions = AtomicInteger()
        val statuses = CopyOnWriteArrayList<PersistenceStatus>()
        val coordinator = EditorPersistenceCoordinator(
            scope = scope,
            repository = repository,
            projectId = ProjectId("project"),
            initialSnapshot = initial.toBoardSnapshot(BoardId("board")),
            initialEditorState = initial,
            nowEpochMillis = { 42L },
            onStatus = { statuses += it },
            debounceMillis = debounceMillis,
            snapshotDispatcher = snapshotDispatcher,
            snapshotFactory = { state, id, appearance ->
                snapshotConstructions.incrementAndGet()
                beforeSnapshot()
                state.toBoardSnapshot(id, appearance)
            },
        )

        fun submit(text: String) {
            coordinator.submit(initial.updateNodeText(PlotNodeId(1L), text), CanvasAppearance())
        }

        override fun close() {
            coordinator.close()
            scope.cancel()
        }
    }

    private class RecordingRepository(
        private val result: suspend (BoardSnapshot) -> ProjectSaveResult,
    ) : ProjectRepository {
        val attempts = AtomicInteger()
        val saved = CopyOnWriteArrayList<BoardSnapshot>()

        override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult = ProjectLoadResult.NotFound

        override suspend fun saveBoard(
            projectId: ProjectId,
            snapshot: BoardSnapshot,
            savedAtEpochMillis: Long,
        ): ProjectSaveResult {
            attempts.incrementAndGet()
            return result(snapshot).also { if (it == ProjectSaveResult.Saved) saved += snapshot }
        }
    }

    companion object {
        private val initial = EditorState(
            nodes = listOf(PlotNode(PlotNodeId(1L), CanvasPoint(0.0, 0.0), "saved original", 180.0)),
            nextNodeIdValue = 2L,
        )
    }
}
