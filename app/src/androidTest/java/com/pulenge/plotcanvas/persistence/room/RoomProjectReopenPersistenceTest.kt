package com.pulenge.plotcanvas.persistence.room

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.project.toBoardSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomProjectReopenPersistenceTest {
    @Test
    fun createdProjectKeepsEditedNodeWhenLoadedAgain() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java)
            .build()
        try {
            val catalog = RoomProjectCatalogRepository(database)
            val projectId = (catalog.createProject("Room reopen", 1L) as ProjectCatalogResult.Success).value
            val repository = RoomProjectRepository(database)
            val initial = (repository.loadProject(projectId) as ProjectLoadResult.Loaded).value
            val node = PlotNode(PlotNodeId(1L), CanvasPoint(12.0, 34.0), "stored node", 160.0)
            val edited = EditorState(
                nodes = listOf(node),
                canvasTransform = initial.board.canvasTransform,
                nextNodeIdValue = 2L,
                nextEdgeIdValue = 1L,
            ).toBoardSnapshot(initial.board.boardId)

            assertEquals(ProjectSaveResult.Saved, repository.saveBoard(projectId, edited, 2L))

            val reopened = (repository.loadProject(projectId) as ProjectLoadResult.Loaded).value
            assertEquals(listOf(node), reopened.board.nodes)
            assertTrue(reopened.board.nextNodeIdValue == 2L)
        } finally {
            database.close()
        }
    }
}
