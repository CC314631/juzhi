package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class M4BInsertionStateTest {
    @Test
    fun straightInsertionAtomicallyCreatesNodeAndTwoStraightEdges() {
        val original = selectedEdgeState()
        val applied = original.insertNodeIntoEdge(
            EDGE_ID,
            bounds(),
            NEW_WIDTH,
            NEW_HEIGHT,
            CLEARANCE,
        ).applied()
        val result = applied.state
        val inserted = result.nodes.single { it.id == PlotNodeId(3L) }

        assertEquals(3, result.nodes.size)
        assertEquals(2, result.edges.size)
        assertEquals(PlotNodeId(3L), result.selectedNodeId)
        assertEquals(PlotNodeId(3L), result.editingNodeId)
        assertNull(result.selectedEdgeId)
        assertEquals(CanvasPoint(340.0, 0.0), inserted.topLeftWorld)
        assertEquals(PlotEdgeId(2L), result.edges[0].id)
        assertEquals(PlotEdgeId(3L), result.edges[1].id)
        assertEquals(PlotNodeId(1L), result.edges[0].sourceNodeId)
        assertEquals(PlotNodeId(3L), result.edges[0].targetNodeId)
        assertEquals(PlotNodeId(3L), result.edges[1].sourceNodeId)
        assertEquals(PlotNodeId(2L), result.edges[1].targetNodeId)
        assertNull(result.edges[0].controlPoint)
        assertNull(result.edges[1].controlPoint)
    }

    @Test
    fun insertionCopiesColorAndMovesContentOnlyToFirstEdge() {
        val original = selectedEdgeState()
            .updateEdgeColor(EDGE_ID, PlotEdgeColor.Green)
            .updateEdgeRelationshipText(EDGE_ID, "导致")
            .updateEdgeDetailNote(EDGE_ID, "完整备注")
        val result = original.insertNodeIntoEdge(
            EDGE_ID,
            bounds(),
            NEW_WIDTH,
            NEW_HEIGHT,
            CLEARANCE,
        ).applied().state

        assertTrue(result.edges.all { it.color == PlotEdgeColor.Green })
        assertEquals("导致", result.edges[0].relationshipText)
        assertEquals("完整备注", result.edges[0].detailNote)
        assertEquals(DEFAULT_EDGE_NOTE_PROGRESS, result.edges[0].noteAnchor!!.progress, 0.0)
        assertEquals("", result.edges[1].relationshipText)
        assertEquals("", result.edges[1].detailNote)
        assertNull(result.edges[1].noteAnchor)
    }

    @Test
    fun noteInFirstHalfMapsOntoFirstReplacementPath() {
        val original = selectedEdgeState()
            .updateEdgeDetailNote(EDGE_ID, "备注")
            .updateEdgeNoteAnchor(EDGE_ID, 0.2)
        val result = original.insertNodeIntoEdge(
            EDGE_ID,
            bounds(),
            NEW_WIDTH,
            NEW_HEIGHT,
            CLEARANCE,
        ).applied().state

        assertNotNull(result.edges[0].noteAnchor)
        assertTrue(result.edges[0].noteAnchor!!.progress in MIN_EDGE_NOTE_PROGRESS..MAX_EDGE_NOTE_PROGRESS)
        assertEquals("备注", result.edges[0].detailNote)
    }

    @Test
    fun quadraticInsertionUsesDeCasteljauControlsAndKeepsDirectionContinuous() {
        val control = EdgeControlPoint(CanvasPoint(400.0, -240.0))
        val original = selectedEdgeState().updateEdgeControlPoint(EDGE_ID, control)
        val result = original.insertNodeIntoEdge(
            EDGE_ID,
            bounds(),
            newNodeWidthWorld = 100.0,
            newNodeHeightWorld = 70.0,
            clearanceWorld = 8.0,
        ).applied().state
        val insertedBounds = WorldRect(350.0, -135.0, 450.0, -65.0)
        val first = result.edges[0]
        val second = result.edges[1]
        val firstControl = requireNotNull(first.controlPoint).positionWorld
        val secondControl = requireNotNull(second.controlPoint).positionWorld
        val join = insertedBounds.center
        val firstTangent = CanvasPoint(join.x - firstControl.x, join.y - firstControl.y)
        val secondTangent = CanvasPoint(secondControl.x - join.x, secondControl.y - join.y)
        val cross = firstTangent.x * secondTangent.y - firstTangent.y * secondTangent.x
        val dot = firstTangent.x * secondTangent.x + firstTangent.y * secondTangent.y

        assertEquals(CanvasPoint(350.0, -135.0), result.nodes.last().topLeftWorld)
        assertEquals(0.0, cross, 1e-8)
        assertTrue(dot > 0.0)
        assertNotNull(edgePathBetween(bounds().getValue(PlotNodeId(1L)), insertedBounds, first.controlPoint))
        assertNotNull(edgePathBetween(insertedBounds, bounds().getValue(PlotNodeId(2L)), second.controlPoint))
    }

    @Test
    fun insertingOneDirectionLeavesReversePartnerExactlyUnchanged() {
        val bidirectional = selectedEdgeState().connectNodes(
            PlotNodeId(2L),
            PlotNodeId(1L),
            bounds(),
        ).applied().state
        val reverse = bidirectional.edges.single { it.id == PlotEdgeId(2L) }
            .copy(
                color = PlotEdgeColor.Purple,
                relationshipText = "反向",
                detailNote = "反向备注",
                noteAnchor = EdgeNoteAnchor(0.3),
            )
        val prepared = bidirectional.copy(
            edges = bidirectional.edges.map { if (it.id == reverse.id) reverse else it },
        ).selectEdge(EDGE_ID)

        val result = prepared.insertNodeIntoEdge(
            EDGE_ID,
            bounds(),
            newNodeWidthWorld = 100.0,
            newNodeHeightWorld = 70.0,
            clearanceWorld = 8.0,
        ).applied().state

        assertEquals(reverse, result.edges.single { it.id == reverse.id })
        assertEquals(3, result.edges.size)
    }

    @Test
    fun occupiedMidpointRejectsWithoutMutationOrIdConsumption() {
        val original = selectedEdgeState()
        val occupied = bounds() + (
            PlotNodeId(99L) to WorldRect(330.0, -20.0, 470.0, 100.0)
        )
        val stateWithBlocker = original.copy(
            nodes = original.nodes + PlotNode(
                PlotNodeId(3L),
                CanvasPoint(330.0, -20.0),
                widthWorld = 140.0,
            ),
            nextNodeIdValue = 4L,
        )
        val actualBounds = occupied - PlotNodeId(99L) + (
            PlotNodeId(3L) to occupied.getValue(PlotNodeId(99L))
        )

        val rejected = stateWithBlocker.insertNodeIntoEdge(
            EDGE_ID,
            actualBounds,
            NEW_WIDTH,
            NEW_HEIGHT,
            CLEARANCE,
        )

        assertTrue(rejected is GraphEditResult.Rejected)
        assertEquals(GraphEditRejection.SpaceUnavailable, (rejected as GraphEditResult.Rejected).reason)
        assertSame(stateWithBlocker, rejected.state)
    }

    @Test
    fun staleSelectionMissingBoundsAndIdExhaustionRejectAtomically() {
        val original = selectedEdgeState()
        val staleState = original.clearSelectionAndEditing()
        val exhaustedState = original.copy(nextEdgeIdValue = Long.MAX_VALUE - 1L)
        val stale = staleState.insertNodeIntoEdge(
            EDGE_ID, bounds(), NEW_WIDTH, NEW_HEIGHT, CLEARANCE,
        )
        val missing = original.insertNodeIntoEdge(
            EDGE_ID, bounds() - PlotNodeId(2L), NEW_WIDTH, NEW_HEIGHT, CLEARANCE,
        )
        val exhausted = exhaustedState
            .insertNodeIntoEdge(EDGE_ID, bounds(), NEW_WIDTH, NEW_HEIGHT, CLEARANCE)

        assertRejectedSame(staleState, stale, GraphEditRejection.StaleSelection)
        assertRejectedSame(original, missing, GraphEditRejection.InvalidGeometry)
        assertRejectedSame(exhaustedState, exhausted, GraphEditRejection.IdExhausted)
    }

    @Test
    fun insertionGeometryRejectsOverlapsAndNonFiniteInputs() {
        assertNull(edgeInsertionGeometry(
            WorldRect(0.0, 0.0, 100.0, 80.0),
            WorldRect(50.0, 0.0, 150.0, 80.0),
            null,
        ))
        assertNull(edgeInsertionGeometry(
            bounds().getValue(PlotNodeId(1L)),
            bounds().getValue(PlotNodeId(2L)),
            EdgeControlPoint(CanvasPoint(Double.MAX_VALUE, Double.MAX_VALUE)),
        ))
    }

    private fun selectedEdgeState(): EditorState {
        val nodes = listOf(
            PlotNode(PlotNodeId(1L), CanvasPoint(0.0, 0.0), widthWorld = 100.0),
            PlotNode(PlotNodeId(2L), CanvasPoint(700.0, 0.0), widthWorld = 100.0),
        )
        return EditorState(nodes = nodes, nextNodeIdValue = 3L)
            .connectNodes(PlotNodeId(1L), PlotNodeId(2L)).applied().state
    }

    private fun bounds(): Map<PlotNodeId, WorldRect> = mapOf(
        PlotNodeId(1L) to WorldRect(0.0, 0.0, 100.0, 80.0),
        PlotNodeId(2L) to WorldRect(700.0, 0.0, 800.0, 80.0),
    )

    private fun GraphEditResult.applied(): GraphEditResult.Applied {
        assertTrue("Expected Applied but was $this", this is GraphEditResult.Applied)
        return this as GraphEditResult.Applied
    }

    private fun assertRejectedSame(
        expected: EditorState,
        result: GraphEditResult,
        reason: GraphEditRejection,
    ) {
        assertTrue(result is GraphEditResult.Rejected)
        result as GraphEditResult.Rejected
        assertEquals(reason, result.reason)
        assertSame(expected, result.state)
    }

    companion object {
        private val EDGE_ID = PlotEdgeId(1L)
        private const val NEW_WIDTH = 120.0
        private const val NEW_HEIGHT = 80.0
        private const val CLEARANCE = 10.0
    }
}
