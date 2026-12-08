package com.pulenge.plotcanvas.recovery

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.persistence.room.PlotCanvasDatabase
import com.pulenge.plotcanvas.persistence.room.RoomProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.room.RoomProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.room.RoomProjectRepository
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.toBoardSnapshot
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectRecoveryRoomIntegrationTest {
    @Test
    fun interruptedRoomTransactionKeepsLastCompleteBoardAndSchedulesNoRecovery() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        val scheduled = mutableListOf<com.pulenge.plotcanvas.project.ProjectBoardSnapshot>()
        val scheduler = ProjectRecoveryScheduler { scheduled += it }
        try {
            val catalog = RoomProjectCatalogRepository(database)
            val projectId = (catalog.createProject("事务中断", 1L) as ProjectCatalogResult.Success).value
            val repository = RoomProjectRepository(database, recoveryScheduler = scheduler)
            val initial = (repository.loadProject(projectId) as ProjectLoadResult.Loaded).value
            val attempted = initial.board.copy(
                nodes = listOf(
                    PlotNode(PlotNodeId(1L), CanvasPoint(10.0, 20.0), "第一节点", 180.0),
                    PlotNode(PlotNodeId(2L), CanvasPoint(240.0, 20.0), "触发中断", 180.0),
                ),
                nextNodeIdValue = 3L,
            )
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER m9_abort_second_node BEFORE INSERT ON plot_nodes " +
                    "WHEN NEW.nodeId = 2 BEGIN SELECT RAISE(ABORT, 'forced M9 interruption'); END",
            )

            assertTrue(repository.saveBoard(projectId, attempted, 2L) is ProjectSaveResult.Failure)
            val reopened = (repository.loadProject(projectId) as ProjectLoadResult.Loaded).value

            assertEquals(initial.board, reopened.board)
            assertTrue(scheduled.isEmpty())
        } finally {
            database.close()
        }
    }

    @Test
    fun roomSaveSchedulesRecoveryOnlyAfterSuccessfulFormalTransaction() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        val scheduled = mutableListOf<com.pulenge.plotcanvas.project.ProjectBoardSnapshot>()
        val scheduler = ProjectRecoveryScheduler { scheduled += it }
        try {
            val catalog = RoomProjectCatalogRepository(database)
            val projectId = (catalog.createProject("保存调度", 1L) as ProjectCatalogResult.Success).value
            val repository = RoomProjectRepository(database, recoveryScheduler = scheduler)
            val initial = (repository.loadProject(projectId) as ProjectLoadResult.Loaded).value
            val node = PlotNode(PlotNodeId(1L), CanvasPoint(12.0, 34.0), "正式保存后入队", 180.0)
            val edited = EditorState(
                nodes = listOf(node),
                canvasTransform = initial.board.canvasTransform,
                nextNodeIdValue = 2L,
                nextEdgeIdValue = 1L,
            ).toBoardSnapshot(initial.board.boardId)

            assertEquals(ProjectSaveResult.Saved, repository.saveBoard(projectId, edited, 2L))
            assertEquals(1, scheduled.size)
            assertEquals(projectId, scheduled.single().project.id)
            assertEquals(edited, scheduled.single().board)
            assertEquals(1L, scheduled.single().project.thumbnailRevision)

            assertEquals(
                ProjectSaveResult.NotFound,
                repository.saveBoard(ProjectId("missing"), edited, 3L),
            )
            assertEquals(1, scheduled.size)
        } finally {
            database.close()
        }
    }

    @Test
    fun restoreCreatesNewIdsAndLeavesOriginalProjectUntouched() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        val root = File(context.cacheDir, "recovery-integration-${UUID.randomUUID()}")
        val store = FileProjectRecoveryStore(root)
        try {
            val catalog = RoomProjectCatalogRepository(database, store)
            val sourceId = (catalog.createProject("原项目", 1L) as ProjectCatalogResult.Success).value
            val repository = RoomProjectRepository(database)
            val initial = (repository.loadProject(sourceId) as ProjectLoadResult.Loaded).value
            val edited = EditorState(
                nodes = listOf(PlotNode(PlotNodeId(1L), CanvasPoint(50.0, 80.0), "唯一正文", 200.0)),
                canvasTransform = initial.board.canvasTransform,
                nextNodeIdValue = 2L,
                nextEdgeIdValue = 1L,
            ).toBoardSnapshot(initial.board.boardId)
            assertEquals(ProjectSaveResult.Saved, repository.saveBoard(sourceId, edited, 2L))
            val savedSource = (repository.loadProject(sourceId) as ProjectLoadResult.Loaded).value
            assertTrue(store.write(savedSource) is RecoveryWriteResult.Written)
            val copy = store.list(sourceId).single()
            val service = ProjectRecoveryService(store, RoomProjectExchangeRepository(database))

            val restored = service.restore(sourceId, copy.id, 10L) as RecoveryRestoreResult.Restored
            val restoredProject = (repository.loadProject(restored.projectId) as ProjectLoadResult.Loaded).value
            val sourceAfterRestore = (repository.loadProject(sourceId) as ProjectLoadResult.Loaded).value

            assertNotEquals(sourceId, restored.projectId)
            assertNotEquals(savedSource.board.boardId, restoredProject.board.boardId)
            assertEquals(savedSource.board.nodes, restoredProject.board.nodes)
            assertEquals(savedSource.board.edges, restoredProject.board.edges)
            assertEquals(savedSource.board.canvasTransform, restoredProject.board.canvasTransform)
            assertEquals(savedSource.board.nodes, sourceAfterRestore.board.nodes)
            assertEquals(savedSource.board.boardId, sourceAfterRestore.board.boardId)
        } finally {
            database.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun softDeleteKeepsCopiesAndSuccessfulPermanentDeleteCleansThem() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        val root = File(context.cacheDir, "recovery-delete-${UUID.randomUUID()}")
        val store = FileProjectRecoveryStore(root)
        try {
            val catalog = RoomProjectCatalogRepository(database, store)
            val projectId = (catalog.createProject("删除语义", 1L) as ProjectCatalogResult.Success).value
            val repository = RoomProjectRepository(database)
            val project = (repository.loadProject(projectId) as ProjectLoadResult.Loaded).value
            assertTrue(store.write(project) is RecoveryWriteResult.Written)

            assertTrue(catalog.softDelete(setOf(projectId)) is ProjectCatalogResult.Success)
            assertEquals(1, store.list(projectId).size)
            assertTrue(catalog.permanentlyDelete(setOf(projectId)) is ProjectCatalogResult.Success)
            assertTrue(store.list(projectId).isEmpty())
        } finally {
            database.close()
            root.deleteRecursively()
        }
    }
}
