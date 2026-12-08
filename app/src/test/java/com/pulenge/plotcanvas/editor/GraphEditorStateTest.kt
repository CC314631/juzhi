package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphEditorStateTest {
    @Test
    fun legalConnectionCreatesDirectedUniqueEdgeAndSelectsIt() {
        val state = stateWithNodes(2)

        val result = state.connectNodes(nodeId(1), nodeId(2)).applied()

        assertEquals(PlotEdgeId(1L), result.createdEdgeId)
        assertEquals(
            PlotEdge(
                id = PlotEdgeId(1L),
                sourceNodeId = nodeId(1),
                targetNodeId = nodeId(2),
            ),
            result.state.edges.single(),
        )
        assertEquals(PlotEdgeId(1L), result.state.selectedEdgeId)
        assertNull(result.state.selectedNodeId)
        assertNull(result.state.editingNodeId)
    }

    @Test
    fun selfLoopAndSameDirectionDuplicateAreRejectedWithoutMutation() {
        val state = stateWithNodes(2)
        assertRejected(
            expected = GraphEditRejection.SelfLoop,
            original = state,
            result = state.connectNodes(nodeId(1), nodeId(1)),
        )

        val connected = state.connectNodes(nodeId(1), nodeId(2)).applied().state
        assertRejected(
            expected = GraphEditRejection.NodePairAlreadyConnected,
            original = connected,
            result = connected.connectNodes(nodeId(1), nodeId(2)),
        )
    }

    @Test
    fun missingConnectionEndpointsAreRejectedWithoutMutation() {
        val state = stateWithNodes(1)

        assertRejected(
            expected = GraphEditRejection.SourceNotFound,
            original = state,
            result = state.connectNodes(PlotNodeId(99L), nodeId(1)),
        )
        assertRejected(
            expected = GraphEditRejection.TargetNotFound,
            original = state,
            result = state.connectNodes(nodeId(1), PlotNodeId(99L)),
        )
    }

    @Test
    fun branchesMergesAndThreeNodeCycleAreLegal() {
        val nodes = stateWithNodes(4)
        val branchOne = nodes.connectNodes(nodeId(1), nodeId(2)).applied().state
        val branchTwo = branchOne.connectNodes(nodeId(1), nodeId(3)).applied().state
        val mergeOne = branchTwo.connectNodes(nodeId(2), nodeId(4)).applied().state
        val merged = mergeOne.connectNodes(nodeId(3), nodeId(4)).applied().state

        assertEquals(4, merged.edges.size)

        val cycleStart = stateWithNodes(3)
        val aToB = cycleStart.connectNodes(nodeId(1), nodeId(2)).applied().state
        val bToC = aToB.connectNodes(nodeId(2), nodeId(3)).applied().state
        val cycle = bToC.connectNodes(nodeId(3), nodeId(1)).applied().state

        assertEquals(3, cycle.edges.size)
        assertEquals(nodeId(3), cycle.edges.last().sourceNodeId)
        assertEquals(nodeId(1), cycle.edges.last().targetNodeId)
    }

    @Test
    fun nodeAndEdgeSelectionAreMutuallyExclusiveAndEditingSelectsNode() {
        val connected = stateWithNodes(2)
            .connectNodes(nodeId(1), nodeId(2))
            .applied()
            .state

        val selectedNode = connected.selectNode(nodeId(1))
        val editingNode = selectedNode.beginEditing(nodeId(2))
        val selectedEdge = editingNode.selectEdge(PlotEdgeId(1L))

        assertEquals(nodeId(1), selectedNode.selectedNodeId)
        assertNull(selectedNode.selectedEdgeId)
        assertEquals(nodeId(2), editingNode.selectedNodeId)
        assertEquals(nodeId(2), editingNode.editingNodeId)
        assertNull(editingNode.selectedEdgeId)
        assertEquals(PlotEdgeId(1L), selectedEdge.selectedEdgeId)
        assertNull(selectedEdge.selectedNodeId)
        assertNull(selectedEdge.editingNodeId)
    }

    @Test
    fun directionalSuccessorCreatesNodeAndEdgeAtomically() {
        val state = stateWithNodes(1)
        val sourceBounds = WorldRect(left = 0.0, top = 0.0, right = 120.0, bottom = 80.0)

        val result = state.createDirectionalSuccessor(
            sourceNodeId = nodeId(1),
            direction = PlotDirection.Right,
            nodeBounds = mapOf(nodeId(1) to sourceBounds),
            newNodeWidthWorld = 100.0,
            newNodeHeightWorld = 60.0,
            gapWorld = 40.0,
            slotSpacingWorld = 100.0,
            clearanceWorld = 10.0,
        ).applied()

        assertEquals(2, result.state.nodes.size)
        assertEquals(1, result.state.edges.size)
        assertEquals(CanvasPoint(x = 160.0, y = 10.0), result.state.nodes.last().topLeftWorld)
        assertEquals(result.createdNodeId, result.state.selectedNodeId)
        assertEquals(result.createdNodeId, result.state.editingNodeId)
        assertNull(result.state.selectedEdgeId)
        assertEquals(nodeId(1), result.state.edges.single().sourceNodeId)
        assertEquals(result.createdNodeId, result.state.edges.single().targetNodeId)
    }

    @Test
    fun invalidSuccessorInputLeavesBothCollectionsUnchanged() {
        val state = stateWithNodes(1)

        val result = state.createDirectionalSuccessor(
            sourceNodeId = nodeId(1),
            direction = PlotDirection.Right,
            nodeBounds = emptyMap(),
            newNodeWidthWorld = 100.0,
            newNodeHeightWorld = 60.0,
            gapWorld = 40.0,
            slotSpacingWorld = 100.0,
        )

        assertRejected(GraphEditRejection.InvalidGeometry, state, result)
        assertEquals(1, state.nodes.size)
        assertTrue(state.edges.isEmpty())
    }

    @Test
    fun draggedScreenCenterUsesCurrentTransformAndBecomesNodeCenter() {
        val state = stateWithNodes(
            count = 1,
            transform = CanvasTransform(
                offset = CanvasPoint(x = 40.0, y = -20.0),
                scale = 2.0,
            ),
        )

        val result = state.createSuccessorAtScreenCenter(
            sourceNodeId = nodeId(1),
            screenCenter = CanvasPoint(x = 440.0, y = 380.0),
            effectiveViewportWidthPx = 900.0,
            newNodeHeightWorld = 80.0,
        ).applied()

        val created = result.state.nodes.last()
        assertEquals(300.0, created.widthWorld, TOLERANCE)
        assertPointEquals(CanvasPoint(x = 50.0, y = 160.0), created.topLeftWorld)
        assertPointEquals(
            CanvasPoint(x = 200.0, y = 200.0),
            CanvasPoint(
                x = created.topLeftWorld.x + created.widthWorld / 2.0,
                y = created.topLeftWorld.y + 40.0,
            ),
        )
    }

    @Test
    fun deletingEdgeOnlyRemovesSelectedEdgeAndDoesNotReuseId() {
        val connected = stateWithNodes(3)
            .connectNodes(nodeId(1), nodeId(2))
            .applied()
            .state

        val deleted = connected.confirmDeleteEdge(PlotEdgeId(1L)).applied().state
        val reconnected = deleted.connectNodes(nodeId(1), nodeId(3)).applied().state

        assertTrue(deleted.edges.isEmpty())
        assertNull(deleted.selectedEdgeId)
        assertEquals(PlotEdgeId(2L), reconnected.edges.single().id)
    }

    @Test
    fun deletingNodeCascadesIncomingAndOutgoingEdgesWithoutDanglingReferences() {
        val nodes = stateWithNodes(5)
        val edgeOne = nodes.connectNodes(nodeId(1), nodeId(2)).applied().state
        val edgeTwo = edgeOne.connectNodes(nodeId(2), nodeId(3)).applied().state
        val edgeThree = edgeTwo.connectNodes(nodeId(4), nodeId(2)).applied().state
        val independentEdge = edgeThree.connectNodes(nodeId(4), nodeId(5)).applied().state
        val selectedNode = independentEdge.selectNode(nodeId(2))

        val deleted = selectedNode.confirmDeleteNode(nodeId(2)).applied().state

        assertEquals(
            listOf(nodeId(1), nodeId(3), nodeId(4), nodeId(5)),
            deleted.nodes.map { it.id },
        )
        assertEquals(1, deleted.edges.size)
        assertEquals(nodeId(4), deleted.edges.single().sourceNodeId)
        assertEquals(nodeId(5), deleted.edges.single().targetNodeId)
        val liveIds = deleted.nodes.mapTo(mutableSetOf()) { it.id }
        assertTrue(deleted.edges.all { it.sourceNodeId in liveIds && it.targetNodeId in liveIds })
        assertNull(deleted.selectedNodeId)
        assertNull(deleted.editingNodeId)
    }

    @Test
    fun deletedNodeIdsAreNotReused() {
        val state = stateWithNodes(2).selectNode(nodeId(2))
        val deleted = state.confirmDeleteNode(nodeId(2)).applied().state

        val recreated = deleted.createNodeAtScreen(
            screenTopLeft = CanvasPoint(x = 500.0, y = 200.0),
            effectiveViewportWidthPx = 900.0,
        )

        assertEquals(listOf(nodeId(1), nodeId(3)), recreated.nodes.map { it.id })
    }

    @Test
    fun staleDeleteConfirmationDoesNotDeleteAnotherSelection() {
        val nodes = stateWithNodes(2)
        val changedSelection = nodes.selectNode(nodeId(1)).selectNode(nodeId(2))

        assertRejected(
            expected = GraphEditRejection.StaleSelection,
            original = changedSelection,
            result = changedSelection.confirmDeleteNode(nodeId(1)),
        )
        assertEquals(2, changedSelection.nodes.size)
    }

    @Test
    fun editorStateConstructorRejectsDanglingAndSameDirectionDuplicateEdges() {
        val first = PlotNode(
            id = nodeId(1),
            topLeftWorld = CanvasPoint.Zero,
            widthWorld = 100.0,
        )
        val second = PlotNode(
            id = nodeId(2),
            topLeftWorld = CanvasPoint(x = 200.0, y = 0.0),
            widthWorld = 100.0,
        )

        assertThrows(IllegalArgumentException::class.java) {
            EditorState(
                nodes = listOf(first),
                edges = listOf(PlotEdge(PlotEdgeId(1L), nodeId(1), nodeId(2))),
                nextNodeIdValue = 2L,
                nextEdgeIdValue = 2L,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditorState(
                nodes = listOf(first, second),
                edges = listOf(
                    PlotEdge(PlotEdgeId(1L), nodeId(1), nodeId(2)),
                    PlotEdge(PlotEdgeId(2L), nodeId(1), nodeId(2)),
                ),
                nextNodeIdValue = 3L,
                nextEdgeIdValue = 3L,
            )
        }

        val opposing = EditorState(
            nodes = listOf(first, second),
            edges = listOf(
                PlotEdge(PlotEdgeId(1L), nodeId(1), nodeId(2)),
                PlotEdge(PlotEdgeId(2L), nodeId(2), nodeId(1)),
            ),
            nextNodeIdValue = 3L,
            nextEdgeIdValue = 3L,
        )
        assertEquals(2, opposing.edges.size)
    }

    private fun stateWithNodes(
        count: Int,
        transform: CanvasTransform = CanvasTransform(),
    ): EditorState {
        var state = EditorState(canvasTransform = transform)
        repeat(count) { index ->
            state = state
                .finishEditing(clearSelection = true)
                .createNodeAtScreen(
                    screenTopLeft = CanvasPoint(x = index * 240.0, y = index * 120.0),
                    effectiveViewportWidthPx = 900.0,
                )
        }
        return state
    }

    private fun GraphEditResult.applied(): GraphEditResult.Applied {
        assertTrue("Expected Applied but was $this", this is GraphEditResult.Applied)
        return this as GraphEditResult.Applied
    }

    private fun assertRejected(
        expected: GraphEditRejection,
        original: EditorState,
        result: GraphEditResult,
    ) {
        assertTrue("Expected Rejected but was $result", result is GraphEditResult.Rejected)
        result as GraphEditResult.Rejected
        assertEquals(expected, result.reason)
        assertSame(original, result.state)
    }

    private fun assertPointEquals(expected: CanvasPoint, actual: CanvasPoint) {
        assertEquals(expected.x, actual.x, TOLERANCE)
        assertEquals(expected.y, actual.y, TOLERANCE)
    }

    private fun nodeId(value: Long) = PlotNodeId(value)

    companion object {
        private const val TOLERANCE = 1e-9
    }
}
