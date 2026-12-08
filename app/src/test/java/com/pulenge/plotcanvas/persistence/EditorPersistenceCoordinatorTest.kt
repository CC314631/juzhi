package com.pulenge.plotcanvas.persistence

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.toBoardSnapshot
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorPersistenceCoordinatorTest {
    @Test
    fun selectionAndEditingChangesNeverScanListsBuildSnapshotsOrSave() = runBlocking {
        val graph = twoNodeGraph()
        val nodeId = graph.nodes.first().id
        val edgeId = graph.edges.single().id
        val nodes = ReadCountingList(graph.nodes)
        val edges = ReadCountingList(graph.edges)
        val initial = graph.copy(nodes = nodes, edges = edges)
        CoordinatorFixture(initial).use { fixture ->
            nodes.reads = 0
            edges.reads = 0
            repeat(20) {
                fixture.coordinator.submit(
                    initial.copy(selectedNodeId = nodeId, selectedEdgeId = null),
                    CanvasAppearance(),
                )
                fixture.coordinator.submit(
                    initial.copy(
                        selectedNodeId = nodeId,
                        selectedEdgeId = null,
                        editingNodeId = nodeId,
                    ),
                    CanvasAppearance(),
                )
                fixture.coordinator.submit(
                    initial.copy(selectedNodeId = null, selectedEdgeId = edgeId),
                    CanvasAppearance(),
                )
                fixture.coordinator.submit(
                    initial.copy(selectedNodeId = null, selectedEdgeId = null),
                    CanvasAppearance(),
                )
            }

            fixture.coordinator.flush()
            assertTrue(fixture.coordinator.flushAndAwait())
            fixture.coordinator.retryNow()

            assertEquals(0, nodes.reads)
            assertEquals(0, edges.reads)
            assertEquals(0, fixture.snapshotConstructions.get())
            assertEquals(0, fixture.repository.attempts)
        }
    }

    @Test
    fun continuousUiChangesDoNotPostponePendingContentSave() = runBlocking {
        val initial = twoNodeGraph()
        val changed = initial.updateNodeText(initial.nodes.first().id, "已提交的剧情")
        val saved = CompletableDeferred<Unit>()
        CoordinatorFixture(
            initial = initial,
            debounceMillis = 80L,
            saveResult = {
                saved.complete(Unit)
                ProjectSaveResult.Saved
            },
        ).use { fixture ->
            fixture.coordinator.submit(changed, CanvasAppearance())
            val selectionChanges = launch {
                var index = 0
                while (isActive) {
                    delay(10L)
                    fixture.coordinator.submit(
                        changed.selectNode(changed.nodes[index++ % changed.nodes.size].id),
                        CanvasAppearance(),
                    )
                }
            }
            try {
                withTimeout(2_000L) { saved.await() }
                assertTrue(fixture.coordinator.flushAndAwait())
                assertEquals(1, fixture.snapshotConstructions.get())
                assertEquals(1, fixture.repository.saved.size)
            } finally {
                selectionChanges.cancelAndJoin()
            }
        }
    }

    @Test
    fun uiChangesWhileSnapshotIsBeingBuiltDoNotInvalidateIt() = runBlocking {
        val initial = twoNodeGraph()
        val changed = initial.updateNodeText(initial.nodes.first().id, "构建快照期间的正文")
        val snapshotStarted = CompletableDeferred<Unit>()
        val releaseSnapshot = CountDownLatch(1)
        CoordinatorFixture(
            initial = initial,
            snapshotDispatcher = Dispatchers.Default,
            beforeSnapshot = {
                snapshotStarted.complete(Unit)
                check(releaseSnapshot.await(5L, TimeUnit.SECONDS))
            },
        ).use { fixture ->
            val save = async {
                fixture.coordinator.submit(changed, CanvasAppearance())
                fixture.coordinator.flushAndAwait()
            }
            try {
                withTimeout(3_000L) { snapshotStarted.await() }
                fixture.coordinator.submit(changed.selectNode(changed.nodes.first().id), CanvasAppearance())
                fixture.coordinator.submit(changed.beginEditing(changed.nodes.last().id), CanvasAppearance())
                releaseSnapshot.countDown()

                assertTrue(withTimeout(5_000L) { save.await() })
                assertEquals(1, fixture.snapshotConstructions.get())
                assertEquals(listOf(changed.toBoardSnapshot(BoardId("board"))), fixture.repository.saved)
            } finally {
                releaseSnapshot.countDown()
                save.cancelAndJoin()
            }
        }
    }

    @Test
    fun everyPersistedFieldStillCausesSave() = runBlocking {
        val initial = twoNodeGraph()
        val changedNode = initial.updateNodeText(initial.nodes.first().id, "新的节点正文")
        val changedEdge = changedNode.updateEdgeRelationshipText(initial.edges.single().id, "新的关系")
        val changedNodeAllocator = changedEdge.copy(nextNodeIdValue = initial.nextNodeIdValue + 10L)
        val changedEdgeAllocator = changedNodeAllocator.copy(nextEdgeIdValue = initial.nextEdgeIdValue + 10L)
        val changedViewport = changedEdgeAllocator.applyCanvasGesture(
            screenFocus = CanvasPoint(120.0, 180.0),
            pan = CanvasPoint(30.0, -20.0),
            zoomFactor = 0.5,
        )
        val changedAppearance = CanvasAppearance(showGrid = true, showAxes = true)
        val updates = listOf(
            changedNode to CanvasAppearance(),
            changedEdge to CanvasAppearance(),
            changedNodeAllocator to CanvasAppearance(),
            changedEdgeAllocator to CanvasAppearance(),
            changedViewport to CanvasAppearance(),
            changedViewport to changedAppearance,
        )

        CoordinatorFixture(initial).use { fixture ->
            updates.forEachIndexed { index, (state, appearance) ->
                fixture.coordinator.submit(state, appearance)
                assertTrue(fixture.coordinator.flushAndAwait())
                assertEquals(index + 1, fixture.repository.saved.size)
                assertEquals(state.toBoardSnapshot(BoardId("board"), appearance), fixture.repository.saved.last())
            }
            assertEquals(updates.size, fixture.snapshotConstructions.get())
        }
    }

    @Test
    fun equalContentWithCopiedListsAndDifferentUiDoesNotSaveAgain() = runBlocking {
        val initial = twoNodeGraph()
        val changed = initial.updateNodeText(initial.nodes.first().id, "正式正文")
        CoordinatorFixture(initial).use { fixture ->
            fixture.coordinator.submit(changed, CanvasAppearance())
            assertTrue(fixture.coordinator.flushAndAwait())
            val equalContent = changed.copy(
                nodes = changed.nodes.map { it.copy() },
                edges = changed.edges.map { it.copy() },
                selectedNodeId = changed.nodes.first().id,
                selectedEdgeId = null,
                editingNodeId = changed.nodes.first().id,
            )
            fixture.coordinator.submit(equalContent, CanvasAppearance())
            assertTrue(fixture.coordinator.flushAndAwait())
            fixture.coordinator.flush()
            fixture.coordinator.retryNow()

            assertEquals(1, fixture.snapshotConstructions.get())
            assertEquals(1, fixture.repository.attempts)
        }
    }

    @Test
    fun selectionAfterFailedSaveKeepsPendingContentAvailableForRetry() = runBlocking {
        val initial = twoNodeGraph()
        val changed = initial.updateNodeText(initial.nodes.first().id, "失败后仍需保存的正文")
        var rejectSave = true
        CoordinatorFixture(
            initial = initial,
            saveResult = {
                if (rejectSave) ProjectSaveResult.Failure(IllegalStateException("storage unavailable"))
                else ProjectSaveResult.Saved
            },
        ).use { fixture ->
            fixture.coordinator.submit(changed, CanvasAppearance())
            assertFalse(fixture.coordinator.flushAndAwait())
            assertTrue(fixture.statuses.last() is PersistenceStatus.Failed)
            fixture.coordinator.submit(changed.beginEditing(changed.nodes.last().id), CanvasAppearance())
            assertEquals(1, fixture.repository.attempts)

            rejectSave = false
            fixture.coordinator.retryNow()
            assertTrue(fixture.coordinator.flushAndAwait())
            assertEquals(2, fixture.repository.attempts)
            assertEquals(listOf(changed.toBoardSnapshot(BoardId("board"))), fixture.repository.saved)
            assertEquals(PersistenceStatus.Saved, fixture.statuses.last())
        }
    }

    @Test
    fun rapidViewportSubmissionsBuildOnlyLatestSnapshotAfterCoalescing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val projectId = ProjectId("project")
        val boardId = BoardId("board")
        val initial = EditorState().createNodeAtScreen(CanvasPoint(20.0, 30.0), 900.0)
        val initialSnapshot = initial.toBoardSnapshot(boardId)
        val snapshotConstructions = AtomicInteger()
        val repository = RecordingProjectRepository()
        val coordinator = EditorPersistenceCoordinator(
            scope = scope,
            repository = repository,
            projectId = projectId,
            initialSnapshot = initialSnapshot,
            initialEditorState = initial,
            nowEpochMillis = { 42L },
            onStatus = {},
            debounceMillis = 60_000L,
            snapshotDispatcher = Dispatchers.Default,
            snapshotFactory = { state, id, appearance ->
                snapshotConstructions.incrementAndGet()
                state.toBoardSnapshot(id, appearance)
            },
        )

        try {
            var current = initial
            repeat(120) { sample ->
                current = current.applyCanvasGesture(
                    screenFocus = CanvasPoint(540.0, 960.0),
                    pan = CanvasPoint(sample / 10.0, -1.0),
                    zoomFactor = if (sample % 2 == 0) 1.001 else 0.999,
                )
                coordinator.submit(current, CanvasAppearance())
            }

            assertEquals(0, snapshotConstructions.get())
            assertTrue(coordinator.flushAndAwait())
            assertEquals(1, snapshotConstructions.get())
            assertEquals(1, repository.saved.size)
            assertEquals(current.canvasTransform, repository.saved.single().canvasTransform)
        } finally {
            coordinator.close()
            scope.cancel()
        }
    }
}

private fun twoNodeGraph(): EditorState {
    val initial = EditorState()
        .createNodeAtScreen(CanvasPoint(20.0, 30.0), 900.0)
        .createNodeAtScreen(CanvasPoint(600.0, 30.0), 900.0)
    return initial.connectNodes(initial.nodes.first().id, initial.nodes.last().id).state
}

private class CoordinatorFixture(
    initial: EditorState,
    debounceMillis: Long = 60_000L,
    snapshotDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    beforeSnapshot: () -> Unit = {},
    saveResult: () -> ProjectSaveResult = { ProjectSaveResult.Saved },
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val repository = RecordingProjectRepository(saveResult)
    val snapshotConstructions = AtomicInteger()
    val statuses = mutableListOf<PersistenceStatus>()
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

    override fun close() {
        coordinator.close()
        scope.cancel()
    }
}

private class ReadCountingList<T>(private val values: List<T>) : AbstractList<T>() {
    var reads = 0
    override val size: Int get() = values.size

    override fun get(index: Int): T {
        reads++
        return values[index]
    }
}

private class RecordingProjectRepository(
    private val saveResult: () -> ProjectSaveResult = { ProjectSaveResult.Saved },
) : ProjectRepository {
    val saved = mutableListOf<BoardSnapshot>()
    var attempts = 0

    override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult =
        ProjectLoadResult.NotFound

    override suspend fun saveBoard(
        projectId: ProjectId,
        snapshot: BoardSnapshot,
        savedAtEpochMillis: Long,
    ): ProjectSaveResult {
        attempts++
        return saveResult().also { result ->
            if (result == ProjectSaveResult.Saved) saved += snapshot
        }
    }
}

