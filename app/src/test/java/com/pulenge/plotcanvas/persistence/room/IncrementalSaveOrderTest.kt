package com.pulenge.plotcanvas.persistence.room

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Exercises the real base DAO algorithm with immediate, per-row uniqueness checks. This fake is not
 * SQLite and does not prove Room transaction rollback; Android tests cover that boundary.
 */
class IncrementalSaveOrderTest {
    @Test
    fun insertsMiddleNodeWithoutTakingOccupiedOrder() = runBlocking {
        val dao = FakeDao(snapshot(nodes(1, 3)))
        val desired = snapshot(nodes(1, 2, 3))
        dao.saveIncrementally(desired)
        dao.assertContent(desired)
        assertEquals(1, dao.temporaryNodeWrites)
    }

    @Test
    fun splitsFirstEdgeAndMovesLaterEdgeBack() = runBlocking {
        val dao = FakeDao(snapshot(nodes(1, 2, 3), edges(edge(1, 1, 2), edge(2, 2, 3))))
        val desired = snapshot(nodes(1, 2, 3, 4), edges(edge(3, 1, 4), edge(4, 4, 2), edge(2, 2, 3)))
        dao.saveIncrementally(desired)
        dao.assertContent(desired)
        assertEquals(1, dao.temporaryEdgeWrites)
    }

    @Test
    fun restoresDeletedMiddleNodeAndIncidentEdges() = runBlocking {
        val original = snapshot(nodes(1, 2, 3), triangle())
        val dao = FakeDao(original)
        val deleted = snapshot(nodes(1, 3), edges(edge(3, 1, 3)))
        dao.saveIncrementally(deleted)
        dao.assertContent(deleted)
        dao.saveIncrementally(original)
        dao.assertContent(original)
        assertTrue(dao.temporaryNodeWrites > 0)
    }

    @Test
    fun restoresDeletedMiddleEdgeAtOriginalPosition() = runBlocking {
        val original = snapshot(nodes(1, 2, 3), triangle())
        val dao = FakeDao(original)
        val deleted = snapshot(nodes(1, 2, 3), edges(edge(1, 1, 2), edge(3, 1, 3)))
        dao.saveIncrementally(deleted)
        dao.assertContent(deleted)
        dao.saveIncrementally(original)
        dao.assertContent(original)
        assertTrue(dao.temporaryEdgeWrites > 0)
    }

    @Test
    fun arbitraryPermutationsPreserveEveryFieldOverRepeatedSaves() = runBlocking {
        val originalNodes = nodes(1, 2, 3, 4, 5, 6, 7, 8)
        val originalEdges = (1L..8L).map { edge(it, it, it % 8L + 1L) }
        val dao = FakeDao(snapshot(originalNodes, orderedEdges(originalEdges)))
        val random = Random(20261017)
        repeat(60) {
            val desired = snapshot(orderedNodes(originalNodes.shuffled(random)), orderedEdges(originalEdges.shuffled(random)))
            dao.saveIncrementally(desired)
            dao.assertContent(desired)
        }
    }

    @Test
    fun ordinaryFieldChangesNeverUseTemporaryOrders() = runBlocking {
        val original = snapshot(nodes(1, 2), edges(edge(1, 1, 2)))
        val dao = FakeDao(original)
        val desired = original.copy(
            nodes = original.nodes.map { it.copy(text = "完整正文\n下一行", x = 123.0, width = 245.0) },
            edges = original.edges.map {
                it.copy(colorKey = "Purple", controlX = 23.0, controlY = 45.0,
                    relationshipText = "关系", detailNote = "详细\n备注", noteAnchorProgress = 0.68)
            },
        )
        dao.saveIncrementally(desired)
        dao.assertContent(desired)
        assertEquals(0, dao.temporaryNodeWrites)
        assertEquals(0, dao.temporaryEdgeWrites)
    }

    @Test
    fun appendingRowsDoesNotUseTemporaryOrders() = runBlocking {
        val dao = FakeDao(snapshot(nodes(1, 2), edges(edge(1, 1, 2))))
        val desired = snapshot(nodes(1, 2, 3), edges(edge(1, 1, 2), edge(2, 2, 3)))
        dao.saveIncrementally(desired)
        dao.assertContent(desired)
        assertEquals(0, dao.temporaryNodeWrites)
        assertEquals(0, dao.temporaryEdgeWrites)
    }

    @Test
    fun bulkDeletesStayWithin900IdBindBudget() = runBlocking {
        val originalNodes = (1L..1201L).mapIndexed { index, id -> node(id, index) }
        val originalEdges = (1L..1201L).mapIndexed { index, id -> edge(id, id, id % 1201L + 1L).copy(displayOrder = index) }
        val dao = FakeDao(snapshot(originalNodes, originalEdges))
        val desired = snapshot(nodes(1))
        dao.saveIncrementally(desired)
        dao.assertContent(desired)
        assertEquals(1200, dao.nodeDeleteBatchSizes.sum())
        assertEquals(1201, dao.edgeDeleteBatchSizes.sum())
        assertTrue(dao.nodeDeleteBatchSizes.all { it in 1..900 })
        assertTrue(dao.edgeDeleteBatchSizes.all { it in 1..900 })
    }

    @Test
    fun mixedRemovalInsertionReorderAndFieldChangesMatchCompleteSnapshot() = runBlocking {
        val original = snapshot(nodes(1, 2, 3, 4), edges(edge(1, 1, 2), edge(2, 2, 3), edge(3, 3, 4)))
        val dao = FakeDao(original)
        val desired = snapshot(
            orderedNodes(listOf(node(4, 0).copy(text = "保留并移动"), node(5, 0), node(1, 0))),
            edges(edge(4, 4, 5).copy(colorKey = "Red"), edge(5, 5, 1)),
        ).copy(board = original.board.copy(offsetX = 8.0, scale = 0.5, showGrid = true))
        dao.saveIncrementally(desired)
        dao.assertContent(desired)
    }

    private class FakeDao(initial: RoomProjectBoardSnapshot) : BoardSnapshotDao() {
        private var project = initial.project
        private var board = initial.board
        private val nodeRows = initial.nodes.associateByTo(linkedMapOf(), PlotNodeEntity::nodeId)
        private val edgeRows = initial.edges.associateByTo(linkedMapOf(), PlotEdgeEntity::edgeId)
        var temporaryNodeWrites = 0
            private set
        var temporaryEdgeWrites = 0
            private set
        val nodeDeleteBatchSizes = mutableListOf<Int>()
        val edgeDeleteBatchSizes = mutableListOf<Int>()

        override suspend fun activeProject(projectId: String) = project.takeIf { it.projectId == projectId }
        override suspend fun boardForProject(projectId: String) = board.takeIf { it.projectId == projectId }
        override suspend fun nodesForBoard(boardId: String) = nodeRows.values.sortedBy { it.displayOrder }
        override suspend fun edgesForBoard(boardId: String) = edgeRows.values.sortedBy { it.displayOrder }
        override suspend fun updateBoard(value: BoardEntity) { board = value }

        override suspend fun updateNodes(values: List<PlotNodeEntity>) {
            values.forEach { value ->
                check(value.nodeId in nodeRows) { "Cannot update a missing node." }
                checkNode(value)
                if (value.displayOrder < 0) temporaryNodeWrites++
                nodeRows[value.nodeId] = value
            }
        }

        override suspend fun updateEdges(values: List<PlotEdgeEntity>) {
            values.forEach { value ->
                check(value.edgeId in edgeRows) { "Cannot update a missing edge." }
                checkEdge(value)
                if (value.displayOrder < 0) temporaryEdgeWrites++
                edgeRows[value.edgeId] = value
            }
        }

        override suspend fun insertNodes(values: List<PlotNodeEntity>) {
            values.forEach { value ->
                check(value.nodeId !in nodeRows) { "Duplicate node ID." }
                checkNode(value)
                nodeRows[value.nodeId] = value
            }
        }

        override suspend fun insertEdges(values: List<PlotEdgeEntity>) {
            values.forEach { value ->
                check(value.edgeId !in edgeRows) { "Duplicate edge ID." }
                checkEdge(value)
                edgeRows[value.edgeId] = value
            }
        }

        override suspend fun deleteEdges(boardId: String, ids: List<Long>) {
            check(ids.size <= 900) { "Delete exceeds conservative SQLite bind budget." }
            edgeDeleteBatchSizes += ids.size
            ids.forEach(edgeRows::remove)
        }

        override suspend fun deleteNodes(boardId: String, ids: List<Long>) {
            check(ids.size <= 900) { "Delete exceeds conservative SQLite bind budget." }
            nodeDeleteBatchSizes += ids.size
            val removed = ids.toSet()
            ids.forEach(nodeRows::remove)
            val cascaded = edgeRows.values.filter {
                it.sourceNodeId in removed || it.targetNodeId in removed
            }.map { it.edgeId }
            cascaded.forEach(edgeRows::remove)
        }

        override suspend fun touchProject(projectId: String, timestamp: Long) {
            project = project.copy(updatedAtEpochMillis = timestamp, thumbnailRevision = project.thumbnailRevision + 1)
        }

        private fun checkNode(value: PlotNodeEntity) {
            check(value.boardId == board.boardId)
            check(nodeRows.values.none { it.nodeId != value.nodeId && it.displayOrder == value.displayOrder }) {
                "UNIQUE plot_nodes(boardId, displayOrder)"
            }
        }

        private fun checkEdge(value: PlotEdgeEntity) {
            check(value.boardId == board.boardId)
            check(value.sourceNodeId in nodeRows && value.targetNodeId in nodeRows) { "Edge endpoint missing." }
            check(edgeRows.values.none { it.edgeId != value.edgeId && it.displayOrder == value.displayOrder }) {
                "UNIQUE plot_edges(boardId, displayOrder)"
            }
            check(edgeRows.values.none {
                it.edgeId != value.edgeId && it.sourceNodeId == value.sourceNodeId && it.targetNodeId == value.targetNodeId
            }) { "Duplicate directed edge." }
        }

        fun assertContent(expected: RoomProjectBoardSnapshot) {
            assertEquals(expected.board, board)
            assertEquals(expected.nodes, nodeRows.values.sortedBy { it.displayOrder })
            assertEquals(expected.edges, edgeRows.values.sortedBy { it.displayOrder })
            assertEquals(expected.nodes.indices.toList(), nodeRows.values.map { it.displayOrder }.sorted())
            assertEquals(expected.edges.indices.toList(), edgeRows.values.map { it.displayOrder }.sorted())
        }
    }

    companion object {
        private const val BOARD_ID = "order-test-board"
        private const val PROJECT_ID = "order-test-project"
        private fun node(id: Long, order: Int) = PlotNodeEntity(BOARD_ID, id, id * 10.0, id * 20.0, 180.0, "节点 $id", order)
        private fun nodes(vararg ids: Long) = ids.mapIndexed { index, id -> node(id, index) }
        private fun orderedNodes(values: List<PlotNodeEntity>) = values.mapIndexed { index, value -> value.copy(displayOrder = index) }
        private fun edge(id: Long, source: Long, target: Long) = PlotEdgeEntity(BOARD_ID, id, source, target, "DefaultGray", null, null, "关系 $id", "", null, 0)
        private fun edges(vararg values: PlotEdgeEntity) = orderedEdges(values.toList())
        private fun orderedEdges(values: List<PlotEdgeEntity>) = values.mapIndexed { index, value -> value.copy(displayOrder = index) }
        private fun triangle() = edges(edge(1, 1, 2), edge(2, 2, 3), edge(3, 1, 3))
        private fun snapshot(nodes: List<PlotNodeEntity>, edges: List<PlotEdgeEntity> = emptyList()) = RoomProjectBoardSnapshot(
            ProjectEntity(PROJECT_ID, "Order regression", 1L, 2L, "Active", 0L, 0L),
            BoardEntity(BOARD_ID, PROJECT_ID, 0.0, 0.0, 1.0, 100000L, 100000L, "white", false, false),
            nodes, edges,
        )
    }
}
