package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class M4AEdgeStateTest {
    @Test
    fun plotEdgeDefaultsMigrateM3EdgesToStraightGray() {
        val edge = PlotEdge(PlotEdgeId(1L), nodeId(1), nodeId(2))

        assertNull(edge.controlPoint)
        assertEquals(PlotEdgeColor.DefaultGray, edge.color)
        assertEquals(
            listOf(
                PlotEdgeColor.DefaultGray,
                PlotEdgeColor.Red,
                PlotEdgeColor.Orange,
                PlotEdgeColor.Green,
                PlotEdgeColor.Blue,
                PlotEdgeColor.Purple,
            ),
            PlotEdgeColor.entries,
        )
    }

    @Test
    fun controlPointAndColorUpdatesAreImmutableAndFieldLocal() {
        val original = connectedState()
        val point = EdgeControlPoint(CanvasPoint(180.0, -90.0))

        val bent = original.updateEdgeControlPoint(PlotEdgeId(1L), point)
        val colored = bent.updateEdgeColor(PlotEdgeId(1L), PlotEdgeColor.Blue)

        assertNull(original.edges.single().controlPoint)
        assertEquals(point, bent.edges.single().controlPoint)
        assertEquals(PlotEdgeColor.DefaultGray, bent.edges.single().color)
        assertEquals(point, colored.edges.single().controlPoint)
        assertEquals(PlotEdgeColor.Blue, colored.edges.single().color)
        assertEquals(original.nodes, colored.nodes)
        assertEquals(original.selectedEdgeId, colored.selectedEdgeId)
        assertSame(colored, colored.updateEdgeColor(PlotEdgeId(99L), PlotEdgeColor.Red))
    }

    @Test
    fun reverseOfStraightEdgeAtomicallyBendsBothToOppositeSides() {
        val original = connectedState()

        val applied = original.connectNodes(
            sourceNodeId = nodeId(2),
            targetNodeId = nodeId(1),
            nodeBounds = nodeBounds(),
        ).applied()
        val result = applied.state
        val first = result.edges.first()
        val second = result.edges.last()
        val firstDistance = signedDistanceFromCenterLine(
            requireNotNull(first.controlPoint).positionWorld,
            nodeBounds().getValue(nodeId(1)).center,
            nodeBounds().getValue(nodeId(2)).center,
        )
        val secondDistance = signedDistanceFromCenterLine(
            requireNotNull(second.controlPoint).positionWorld,
            nodeBounds().getValue(nodeId(1)).center,
            nodeBounds().getValue(nodeId(2)).center,
        )

        assertEquals(2, result.edges.size)
        assertEquals(PlotEdgeId(2L), applied.createdEdgeId)
        assertEquals(PlotEdgeId(2L), result.selectedEdgeId)
        assertTrue(firstDistance * secondDistance < 0.0)
        assertEquals(firstDistance, -secondDistance, TOLERANCE)
    }

    @Test
    fun reverseOfManualCurvePreservesOriginalAndMirrorsNewControlPoint() {
        val manual = EdgeControlPoint(CanvasPoint(170.0, -120.0))
        val original = connectedState().updateEdgeControlPoint(PlotEdgeId(1L), manual)

        val result = original.connectNodes(
            sourceNodeId = nodeId(2),
            targetNodeId = nodeId(1),
            nodeBounds = nodeBounds(),
        ).applied().state

        assertEquals(manual, result.edges.first().controlPoint)
        assertEquals(
            EdgeControlPoint(CanvasPoint(170.0, 200.0)),
            result.edges.last().controlPoint,
        )
    }

    @Test
    fun reverseOfCenterLineManualPointUsesDeterministicOppositeBend() {
        val centerLinePoint = EdgeControlPoint(CanvasPoint(200.0, 40.0))
        val original = connectedState().updateEdgeControlPoint(PlotEdgeId(1L), centerLinePoint)

        val result = original.connectNodes(
            sourceNodeId = nodeId(2),
            targetNodeId = nodeId(1),
            nodeBounds = nodeBounds(),
        ).applied().state

        assertEquals(centerLinePoint, result.edges.first().controlPoint)
        assertNotNull(result.edges.last().controlPoint)
        assertTrue(result.edges.last().controlPoint!!.positionWorld.y < 40.0)
    }

    @Test
    fun reverseCreationWithMissingOrDegenerateBoundsHasNoPartialMutation() {
        val original = connectedState()

        val missing = original.connectNodes(nodeId(2), nodeId(1), emptyMap())
        val overlapping = original.connectNodes(
            nodeId(2),
            nodeId(1),
            mapOf(
                nodeId(1) to WorldRect(0.0, 0.0, 100.0, 80.0),
                nodeId(2) to WorldRect(50.0, 0.0, 150.0, 80.0),
            ),
        )

        assertRejectedSame(original, missing)
        assertRejectedSame(original, overlapping)
    }

    @Test
    fun deletingOneDirectionKeepsTheOppositeEdgeAndItsShape() {
        val bidirectional = connectedState().connectNodes(
            sourceNodeId = nodeId(2),
            targetNodeId = nodeId(1),
            nodeBounds = nodeBounds(),
        ).applied().state
        val firstControl = bidirectional.edges.first().controlPoint
        val selectedFirst = bidirectional.selectEdge(PlotEdgeId(1L))

        val deleted = selectedFirst.confirmDeleteEdge(PlotEdgeId(1L)).applied().state

        assertEquals(1, deleted.edges.size)
        assertEquals(PlotEdgeId(2L), deleted.edges.single().id)
        assertEquals(nodeId(2), deleted.edges.single().sourceNodeId)
        assertEquals(nodeId(1), deleted.edges.single().targetNodeId)
        assertTrue(deleted.edges.single().controlPoint != firstControl)
    }

    private fun connectedState(): EditorState {
        val nodes = listOf(
            PlotNode(id = nodeId(1), topLeftWorld = CanvasPoint(0.0, 0.0), widthWorld = 100.0),
            PlotNode(id = nodeId(2), topLeftWorld = CanvasPoint(300.0, 0.0), widthWorld = 100.0),
        )
        return EditorState(
            nodes = nodes,
            nextNodeIdValue = 3L,
        ).connectNodes(nodeId(1), nodeId(2)).applied().state
    }

    private fun nodeBounds(): Map<PlotNodeId, WorldRect> = mapOf(
        nodeId(1) to WorldRect(0.0, 0.0, 100.0, 80.0),
        nodeId(2) to WorldRect(300.0, 0.0, 400.0, 80.0),
    )

    private fun GraphEditResult.applied(): GraphEditResult.Applied {
        assertTrue("Expected Applied but was $this", this is GraphEditResult.Applied)
        return this as GraphEditResult.Applied
    }

    private fun assertRejectedSame(original: EditorState, result: GraphEditResult) {
        assertTrue(result is GraphEditResult.Rejected)
        result as GraphEditResult.Rejected
        assertEquals(GraphEditRejection.InvalidGeometry, result.reason)
        assertSame(original, result.state)
        assertEquals(1, original.edges.size)
        assertNull(original.edges.single().controlPoint)
    }

    private fun nodeId(value: Long) = PlotNodeId(value)

    companion object {
        private const val TOLERANCE = 1e-9
    }
}