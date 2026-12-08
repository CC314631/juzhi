package com.pulenge.plotcanvas.editor

import android.app.Application
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectRepository
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import com.pulenge.plotcanvas.project.toBoardSnapshot
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectEditorReopenPersistenceTest {
    @Test
    fun publishedGraphSurvivesReturnAndReopen() = runBlocking {
        val projectId = ProjectId("reopen-regression")
        val boardId = BoardId("reopen-board")
        val repository = InMemoryProjectRepository(projectId, boardId)
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val firstEditor = ProjectEditorViewModel(application, projectId, repository)
        val initiallyLoaded = firstEditor.awaitLoaded()

        val node = PlotNode(PlotNodeId(1L), CanvasPoint(24.0, 48.0), "returned node", 180.0)
        val edited = initiallyLoaded.editorState.copy(nodes = listOf(node), nextNodeIdValue = 2L)
        firstEditor.publish(CommandManager.start(initiallyLoaded.editorState).commit(edited))

        assertEquals(listOf(node), firstEditor.awaitLoaded().editorState.nodes)
        assertTrue(firstEditor.flushAndAwait())

        val reopenedEditor = ProjectEditorViewModel(application, projectId, repository)
        assertEquals(listOf(node), reopenedEditor.awaitLoaded().editorState.nodes)
    }

    @Test
    fun appearanceWaitsForActiveGraphTransactionThenPersistsCommittedSnapshotOnly() = runBlocking {
        val projectId = ProjectId("appearance-transaction")
        val boardId = BoardId("appearance-board")
        val repository = InMemoryProjectRepository(projectId, boardId)
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val editor = ProjectEditorViewModel(application, projectId, repository)
        val loaded = editor.awaitLoaded()
        val draftNode = PlotNode(PlotNodeId(1L), CanvasPoint(40.0, 60.0), "draft", 180.0)
        val activeTransaction = CommandManager.start(loaded.editorState)
            .beginPointerTransaction()
            .updatePointerTransaction(loaded.editorState.copy(nodes = listOf(draftNode), nextNodeIdValue = 2L))
        val appearance = CanvasAppearance(CanvasPaperPreset.PaleGreen, showGrid = true, showAxes = true)

        editor.updateCanvasAppearance(appearance, activeTransaction)
        assertEquals(0, repository.saveCount)

        editor.publish(activeTransaction.cancelPointerTransaction())
        assertTrue(editor.flushAndAwait())
        assertEquals(emptyList<PlotNode>(), repository.currentBoard().nodes)
        assertEquals(appearance, repository.currentBoard().canvasAppearance)
    }

    private suspend fun ProjectEditorViewModel.awaitLoaded(): ProjectEditorUiState.Loaded =
        withTimeout(2_000L) { state.filterIsInstance<ProjectEditorUiState.Loaded>().first() }

    private class InMemoryProjectRepository(
        private val projectId: ProjectId,
        boardId: BoardId,
    ) : ProjectRepository {
        private var board = EditorState().toBoardSnapshot(boardId)
        var saveCount: Int = 0
            private set

        fun currentBoard(): BoardSnapshot = board

        override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult {
            if (projectId != this.projectId) return ProjectLoadResult.NotFound
            return ProjectLoadResult.Loaded(
                ProjectBoardSnapshot(
                    project = ProjectMetadata(
                        id = projectId,
                        name = "Reopen regression",
                        createdAtEpochMillis = 0L,
                        updatedAtEpochMillis = 0L,
                        deletionState = ProjectDeletionState.Active,
                        manualSortPosition = 0L,
                        thumbnailRevision = 0L,
                    ),
                    board = board,
                ),
            )
        }

        override suspend fun saveBoard(
            projectId: ProjectId,
            snapshot: BoardSnapshot,
            savedAtEpochMillis: Long,
        ): ProjectSaveResult {
            if (projectId != this.projectId) return ProjectSaveResult.NotFound
            board = snapshot
            saveCount++
            return ProjectSaveResult.Saved
        }
    }
}
