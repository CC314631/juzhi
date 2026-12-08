package com.pulenge.plotcanvas.persistence.room

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.persistence.ProjectImportResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RoomProjectImportTest {
    @Test
    fun importCreatesNewProjectAndPreservesBoardAppearanceAndContent() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        try {
            val sourceBoard = BoardSnapshot(
                boardId = BoardId("file-board"),
                nodes = listOf(PlotNode(PlotNodeId(7), CanvasPoint(42.0, -8.0), "导入节点", 180.0)),
                edges = emptyList(),
                canvasTransform = CanvasTransform(CanvasPoint(31.0, 18.0), 1.25),
                nextNodeIdValue = 8,
                nextEdgeIdValue = 1,
                canvasAppearance = CanvasAppearance(CanvasPaperPreset.WarmWhite, showGrid = true, showAxes = true),
            )
            val result = RoomProjectExchangeRepository(database).importProject(
                JuzhiImportProject("file-project", "file-board", "导入项目", sourceBoard),
                10L,
            ) as ProjectImportResult.Imported
            val restored = (RoomProjectRepository(database).loadProject(result.projectId) as ProjectLoadResult.Loaded).value

            assertNotEquals("file-project", result.projectId.value)
            assertNotEquals("file-board", restored.board.boardId.value)
            assertEquals(sourceBoard.nodes, restored.board.nodes)
            assertEquals(sourceBoard.canvasTransform, restored.board.canvasTransform)
            assertEquals(sourceBoard.canvasAppearance, restored.board.canvasAppearance)
            assertEquals(8L, restored.board.nextNodeIdValue)
        } finally {
            database.close()
        }
    }
}
