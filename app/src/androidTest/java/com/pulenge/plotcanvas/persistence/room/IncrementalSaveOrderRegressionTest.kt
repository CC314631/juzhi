package com.pulenge.plotcanvas.persistence.room

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.CommandManager
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgeNoteAnchor
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.GraphEditResult
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.persistence.ProjectThumbnailScheduler
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.toBoardSnapshot
import com.pulenge.plotcanvas.recovery.ProjectRecoveryScheduler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uses only an isolated Room database, never the application's persisted projects. */
class IncrementalSaveOrderRegressionTest {
    @Test
    fun insertingIntoNonLastEdgeAndRepeatedUndoRedoSaveCompleteOrderedGraphs() = runBlocking {
        withFixture {
            val original = initialState.edges.first()
            val selected = initialState.selectEdge(original.id)
            val bounds = initialState.nodes.associate { node ->
                node.id to WorldRect(
                    left = node.topLeftWorld.x,
                    top = node.topLeftWorld.y,
                    right = node.topLeftWorld.x + node.widthWorld,
                    bottom = node.topLeftWorld.y + 120.0,
                )
            }
            val inserted = selected.insertNodeIntoEdge(original.id, bounds, 180.0, 80.0, 24.0)
                as GraphEditResult.Applied
            var manager = CommandManager.start(selected).commit(inserted.state)
            val insertedState = manager.editorState

            assertEquals(initialState.edges.size + 1, insertedState.edges.size)
            assertEquals(original.relationshipText, insertedState.edges.first().relationshipText)
            assertEquals(original.detailNote, insertedState.edges.first().detailNote)
            assertEquals(original.color, insertedState.edges[0].color)
            assertEquals(original.color, insertedState.edges[1].color)
            assertEquals(initialState.edges.drop(1), insertedState.edges.drop(2))
            saveAndReload(insertedState)

            repeat(3) {
                manager = manager.undo()
                assertEquals(initialState.nodes, manager.editorState.nodes)
                assertEquals(initialState.edges, manager.editorState.edges)
                saveAndReload(manager.editorState)

                manager = manager.redo()
                assertEquals(insertedState.nodes, manager.editorState.nodes)
                assertEquals(insertedState.edges, manager.editorState.edges)
                saveAndReload(manager.editorState)
            }
        }
    }

    @Test
    fun deletingMiddleNodeAndUndoRestoreItsOriginalSlotAndAllIncidentEdges() = runBlocking {
        withFixture {
            val selected = initialState.selectNode(PlotNodeId(3L))
            val deletion = selected.confirmDeleteNode(PlotNodeId(3L)) as GraphEditResult.Applied
            var manager = CommandManager.start(selected).commit(deletion.state)

            assertEquals(listOf(1L, 2L, 4L, 5L), manager.editorState.nodes.map { it.id.sessionValue })
            assertEquals(listOf(1L, 4L), manager.editorState.edges.map { it.id.sessionValue })
            saveAndReload(manager.editorState)

            repeat(3) {
                manager = manager.undo()
                assertEquals(initialState.nodes, manager.editorState.nodes)
                assertEquals(initialState.edges, manager.editorState.edges)
                saveAndReload(manager.editorState)

                manager = manager.redo()
                assertEquals(deletion.state.nodes, manager.editorState.nodes)
                assertEquals(deletion.state.edges, manager.editorState.edges)
                saveAndReload(manager.editorState)
            }
        }
    }

    @Test
    fun deletingMiddleEdgeAndUndoRestoreContentAndStableListOrder() = runBlocking {
        withFixture {
            val selected = initialState.selectEdge(PlotEdgeId(2L))
            val deletion = selected.confirmDeleteEdge(PlotEdgeId(2L)) as GraphEditResult.Applied
            var manager = CommandManager.start(selected).commit(deletion.state)
            saveAndReload(manager.editorState)

            repeat(3) {
                manager = manager.undo()
                assertEquals(initialState.edges, manager.editorState.edges)
                saveAndReload(manager.editorState)

                manager = manager.redo()
                assertEquals(listOf(1L, 3L, 4L), manager.editorState.edges.map { it.id.sessionValue })
                saveAndReload(manager.editorState)
            }
        }
    }

    @Test
    fun swapsReversalsAndRotationsDoNotConflictWithUniqueDisplayOrderIndexes() = runBlocking {
        withFixture {
            val nodeOrders = listOf(
                listOf(4, 0, 3, 1, 2),
                listOf(2, 1, 0, 4, 3),
                listOf(4, 3, 2, 1, 0),
                listOf(1, 2, 3, 4, 0),
                listOf(4, 0, 1, 2, 3),
                listOf(0, 1, 2, 3, 4),
            )
            val edgeOrders = listOf(
                listOf(2, 0, 3, 1),
                listOf(3, 2, 1, 0),
                listOf(1, 0, 3, 2),
                listOf(1, 2, 3, 0),
                listOf(3, 0, 1, 2),
                listOf(0, 1, 2, 3),
            )

            nodeOrders.zip(edgeOrders).forEach { (nodeOrder, edgeOrder) ->
                saveAndReload(
                    initialState.copy(
                        nodes = nodeOrder.map(initialState.nodes::get),
                        edges = edgeOrder.map(initialState.edges::get),
                    ),
                )
            }
        }
    }

    @Test
    fun lateFailureRollsBackTemporaryOrdersGraphBoardMetadataAndBackgroundScheduling() = runBlocking {
        withFixture {
            val before = load()
            val thumbnailsBefore = scheduledThumbnails.size
            val recoveriesBefore = scheduledRecovery.size
            val addedNode = PlotNode(PlotNodeId(6L), CanvasPoint(5200.0, 180.0), "不能留下半图", 210.0)
            val addedEdge = PlotEdge(PlotEdgeId(5L), PlotNodeId(1L), addedNode.id)
            val attempted = before.board.copy(
                nodes = initialState.nodes.take(1) + addedNode + initialState.nodes.drop(1),
                edges = initialState.edges.take(1) + addedEdge + initialState.edges.drop(1),
                nextNodeIdValue = 7L,
                nextEdgeIdValue = 6L,
                canvasTransform = CanvasTransform(CanvasPoint(800.0, -900.0), 1.5),
                canvasAppearance = CanvasAppearance(CanvasPaperPreset.LightGray, showAxes = true),
            )
            val marker = "forced save order regression interruption"
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_after_order_parking BEFORE INSERT ON plot_edges " +
                    "WHEN NEW.edgeId = 5 AND EXISTS " +
                    "(SELECT 1 FROM plot_edges WHERE boardId = NEW.boardId AND displayOrder < 0) " +
                    "BEGIN SELECT RAISE(ABORT, '$marker'); END",
            )

            val result = repository.saveBoard(projectId, attempted, 900L)

            assertTrue(result is ProjectSaveResult.Failure)
            val failure = result as ProjectSaveResult.Failure
            assertTrue(
                "The forced failure must occur after order parking, not an earlier unique-index error.",
                generateSequence(failure.cause) { it.cause }.any { marker in it.message.orEmpty() },
            )
            assertEquals(before, load())
            assertEquals(thumbnailsBefore, scheduledThumbnails.size)
            assertEquals(recoveriesBefore, scheduledRecovery.size)
            assertPersistedOrdersAndForeignKeys(before.board)

            database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_after_order_parking")
            saveAndReload(attempted)
        }
    }

    @Test
    fun ordinaryFieldEditsDoNotParkOrdersOrRewriteUnchangedEntities() = runBlocking {
        withFixture {
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_unnecessary_node_order_work BEFORE UPDATE ON plot_nodes " +
                    "WHEN NEW.nodeId != 1 OR NEW.displayOrder != OLD.displayOrder " +
                    "BEGIN SELECT RAISE(ABORT, 'unchanged node or order rewritten'); END",
            )
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_unnecessary_edge_order_work BEFORE UPDATE ON plot_edges " +
                    "WHEN NEW.edgeId != 1 OR NEW.displayOrder != OLD.displayOrder " +
                    "BEGIN SELECT RAISE(ABORT, 'unchanged edge or order rewritten'); END",
            )
            val changed = initialState.copy(
                nodes = initialState.nodes.map { node ->
                    if (node.id == PlotNodeId(1L)) node.copy(
                        topLeftWorld = CanvasPoint(-30.0, 70.0),
                        widthWorld = 260.0,
                        text = "修改后的中文\n保留换行",
                    ) else node
                },
                edges = initialState.edges.map { edge ->
                    if (edge.id == PlotEdgeId(1L)) edge.copy(
                        controlPoint = EdgeControlPoint(CanvasPoint(620.0, -340.0)),
                        color = PlotEdgeColor.Green,
                        relationshipText = "修改关系",
                        detailNote = "新的多行备注\n第二行",
                        noteAnchor = EdgeNoteAnchor(0.84),
                    ) else edge
                },
            )

            saveAndReload(changed)
            saveAndReload(changed)
        }
    }

    @Test
    fun appendingNodeAndEdgeDoesNotRewriteExistingRows() = runBlocking {
        withFixture {
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_existing_node_update BEFORE UPDATE ON plot_nodes " +
                    "BEGIN SELECT RAISE(ABORT, 'append rewrote existing node'); END",
            )
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_existing_edge_update BEFORE UPDATE ON plot_edges " +
                    "BEGIN SELECT RAISE(ABORT, 'append rewrote existing edge'); END",
            )
            val newNode = PlotNode(PlotNodeId(6L), CanvasPoint(5300.0, 0.0), "末尾新节点", 180.0)
            val appended = initialState.copy(
                nodes = initialState.nodes + newNode,
                edges = initialState.edges + PlotEdge(PlotEdgeId(5L), PlotNodeId(5L), newNode.id),
                nextNodeIdValue = 7L,
                nextEdgeIdValue = 6L,
            )

            saveAndReload(appended)
        }
    }

    @Test
    fun removingMoreThanSqliteLegacyBindLimitAndUndoKeepCompleteGraph() = runBlocking {
        withFixture {
            val nodeCount = 1206
            val large = initialState.copy(
                nodes = (1..nodeCount).map { id ->
                    PlotNode(PlotNodeId(id.toLong()), CanvasPoint(id * 300.0, 0.0), "剧情$id", 180.0)
                },
                edges = (1 until nodeCount).map { id ->
                    PlotEdge(PlotEdgeId(id.toLong()), PlotNodeId(id.toLong()), PlotNodeId(id + 1L))
                },
                nextNodeIdValue = nodeCount + 1L,
                nextEdgeIdValue = nodeCount.toLong(),
            )
            saveAndReload(large)
            val deleted = large.copy(
                nodes = listOf(large.nodes.first(), large.nodes.last()),
                edges = emptyList(),
            )
            val manager = CommandManager.start(large).commit(deleted)
            assertTrue(large.nodes.size - deleted.nodes.size > 999)
            assertTrue(large.edges.size > 999)

            saveAndReload(manager.editorState)
            val undone = manager.undo()
            assertEquals(large.nodes, undone.editorState.nodes)
            assertEquals(large.edges, undone.editorState.edges)
            saveAndReload(undone.editorState)
            saveAndReload(undone.redo().editorState)
        }
    }

    private suspend fun withFixture(block: suspend Fixture.() -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        try {
            val scheduledThumbnails = mutableListOf<BoardSnapshot>()
            val scheduledRecovery = mutableListOf<ProjectBoardSnapshot>()
            val repository = RoomProjectRepository(
                database,
                thumbnailScheduler = object : ProjectThumbnailScheduler {
                    override fun schedule(projectId: ProjectId, revision: Long, snapshot: BoardSnapshot) {
                        scheduledThumbnails += snapshot
                    }
                },
                recoveryScheduler = ProjectRecoveryScheduler { scheduledRecovery += it },
            )
            val catalog = RoomProjectCatalogRepository(database)
            val projectId = (catalog.createProject("排序保存回归", 1L) as ProjectCatalogResult.Success).value
            val initial = (repository.loadProject(projectId) as ProjectLoadResult.Loaded).value
            val initialState = fixtureState()
            val appearance = CanvasAppearance(CanvasPaperPreset.PaleGreen, showGrid = true)
            val fixture = Fixture(
                database,
                repository,
                projectId,
                initial.board.boardId,
                appearance,
                initialState,
                scheduledThumbnails,
                scheduledRecovery,
            )
            fixture.saveAndReload(initialState)
            fixture.block()
        } finally {
            database.close()
        }
    }

    private fun fixtureState(): EditorState = EditorState(
        nodes = (1..5).map { value ->
            PlotNode(
                id = PlotNodeId(value.toLong()),
                topLeftWorld = CanvasPoint((value - 1) * 1000.0, 0.0),
                text = "节点$value 的中文正文\n第二行",
                widthWorld = 180.0,
            )
        },
        edges = (1..4).map { value ->
            PlotEdge(
                id = PlotEdgeId(value.toLong()),
                sourceNodeId = PlotNodeId(value.toLong()),
                targetNodeId = PlotNodeId(value + 1L),
                controlPoint = EdgeControlPoint(CanvasPoint((value - 1) * 1000.0 + 590.0, -200.0)),
                color = PlotEdgeColor.entries[value],
                relationshipText = "关系$value",
                detailNote = "第$value 条关系的详细备注\n第二行",
                noteAnchor = EdgeNoteAnchor(0.68),
            )
        },
        canvasTransform = CanvasTransform(CanvasPoint(24.0, -40.0), 0.75),
        nextNodeIdValue = 6L,
        nextEdgeIdValue = 5L,
    )

    private class Fixture(
        val database: PlotCanvasDatabase,
        val repository: RoomProjectRepository,
        val projectId: ProjectId,
        val boardId: BoardId,
        val appearance: CanvasAppearance,
        val initialState: EditorState,
        val scheduledThumbnails: MutableList<BoardSnapshot>,
        val scheduledRecovery: MutableList<ProjectBoardSnapshot>,
    ) {
        private var nextSavedAt = 2L

        suspend fun load(): ProjectBoardSnapshot =
            (RoomProjectRepository(database).loadProject(projectId) as ProjectLoadResult.Loaded).value

        suspend fun saveAndReload(state: EditorState): ProjectBoardSnapshot =
            saveAndReload(state.toBoardSnapshot(boardId, appearance))

        suspend fun saveAndReload(board: BoardSnapshot): ProjectBoardSnapshot {
            assertEquals(ProjectSaveResult.Saved, repository.saveBoard(projectId, board, nextSavedAt++))
            val reopened = load()
            assertEquals(board, reopened.board)
            assertPersistedOrdersAndForeignKeys(board)
            return reopened
        }

        fun assertPersistedOrdersAndForeignKeys(board: BoardSnapshot) {
            val db = database.openHelper.readableDatabase
            listOf("plot_nodes" to board.nodes.size, "plot_edges" to board.edges.size).forEach { (table, count) ->
                db.query(
                    "SELECT displayOrder FROM $table WHERE boardId = ? ORDER BY displayOrder",
                    arrayOf(boardId.value),
                ).use { cursor ->
                    assertEquals(count, cursor.count)
                    repeat(count) { index ->
                        assertTrue(cursor.moveToNext())
                        assertEquals(index, cursor.getInt(0))
                    }
                    assertFalse(cursor.moveToNext())
                }
            }
            db.query("PRAGMA foreign_key_check").use { cursor ->
                assertEquals(0, cursor.count)
            }
        }
    }
}
