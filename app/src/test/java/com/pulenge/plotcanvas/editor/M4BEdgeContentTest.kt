package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class M4BEdgeContentTest {
    @Test
    fun relationshipTextNormalizesLineBreakRunsWithoutTruncatingOrCollapsingSpaces() {
        val longTail = "长".repeat(500)
        val normalized = normalizeRelationshipText("  导致\r\n\n  三年后\r误会  $longTail  ")

        assertEquals("导致   三年后 误会  $longTail", normalized)
        assertEquals(500, normalized.takeLastWhile { it == '长' }.length)
        assertTrue('\n' !in normalized && '\r' !in normalized)
    }

    @Test
    fun relationshipUpdateIsImmutableAndKeepsOtherEdgeFields() {
        val original = stateWithEdge().updateEdgeControlPoint(
            EDGE_ID,
            EdgeControlPoint(CanvasPoint(300.0, -120.0)),
        ).updateEdgeColor(EDGE_ID, PlotEdgeColor.Purple)

        val updated = original.updateEdgeRelationshipText(EDGE_ID, "  因为\n所以  ")

        assertEquals("因为 所以", updated.edges.single().relationshipText)
        assertEquals(original.edges.single().controlPoint, updated.edges.single().controlPoint)
        assertEquals(PlotEdgeColor.Purple, updated.edges.single().color)
        assertSame(updated, updated.updateEdgeRelationshipText(PlotEdgeId(99L), "无效"))
    }

    @Test
    fun detailNoteCreatesPreservesAndClearsItsSingleAnchor() {
        val original = stateWithEdge()
        val created = original.updateEdgeDetailNote(EDGE_ID, "第一行\n第二行")
        val moved = created.updateEdgeNoteAnchor(EDGE_ID, 0.2)
        val edited = moved.updateEdgeDetailNote(EDGE_ID, "更新后的备注")
        val cleared = edited.updateEdgeDetailNote(EDGE_ID, " \n\t ")

        assertEquals(DEFAULT_EDGE_NOTE_PROGRESS, created.edges.single().noteAnchor!!.progress, 0.0)
        assertEquals(0.2, moved.edges.single().noteAnchor!!.progress, 0.0)
        assertEquals(0.2, edited.edges.single().noteAnchor!!.progress, 0.0)
        assertEquals("更新后的备注", edited.edges.single().detailNote)
        assertEquals("", cleared.edges.single().detailNote)
        assertNull(cleared.edges.single().noteAnchor)
    }

    @Test
    fun noteProgressClampsAndCannotExistWithoutContent() {
        val withNote = stateWithEdge().updateEdgeDetailNote(EDGE_ID, "备注")
        val low = withNote.updateEdgeNoteAnchor(EDGE_ID, -100.0)
        val high = low.updateEdgeNoteAnchor(EDGE_ID, 100.0)

        assertEquals(MIN_EDGE_NOTE_PROGRESS, low.edges.single().noteAnchor!!.progress, 0.0)
        assertEquals(MAX_EDGE_NOTE_PROGRESS, high.edges.single().noteAnchor!!.progress, 0.0)
        assertSame(high, high.updateEdgeNoteAnchor(EDGE_ID, Double.NaN))
        val withoutNote = stateWithEdge()
        assertSame(withoutNote, withoutNote.updateEdgeNoteAnchor(EDGE_ID, 0.4))
        assertThrows(IllegalArgumentException::class.java) {
            EdgeNoteAnchor(0.01)
        }
    }

    @Test
    fun plotEdgeConstructorRejectsUnnormalizedAndBrokenNotePairs() {
        assertThrows(IllegalArgumentException::class.java) {
            PlotEdge(EDGE_ID, nodeId(1), nodeId(2), relationshipText = "有\n换行")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PlotEdge(EDGE_ID, nodeId(1), nodeId(2), detailNote = "备注")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PlotEdge(
                EDGE_ID,
                nodeId(1),
                nodeId(2),
                detailNote = "",
                noteAnchor = EdgeNoteAnchor(DEFAULT_EDGE_NOTE_PROGRESS),
            )
        }
    }

    @Test
    fun straightProjectionUsesAnalyticProgressAndEndpointSafetyRange() {
        val path = EdgePathGeometry.Straight(
            LineSegment(CanvasPoint(0.0, 0.0), CanvasPoint(100.0, 0.0)),
        )

        val middle = closestProgressOnEdgePath(CanvasPoint(37.0, 20.0), path, 0.5)!!
        val before = closestProgressOnEdgePath(CanvasPoint(-100.0, 0.0), path, 0.5)!!
        val after = closestProgressOnEdgePath(CanvasPoint(300.0, 0.0), path, 0.5)!!

        assertEquals(0.37, middle.progress, 1e-9)
        assertEquals(CanvasPoint(37.0, 0.0), middle.pointWorld)
        assertEquals(MIN_EDGE_NOTE_PROGRESS, before.progress, 0.0)
        assertEquals(MAX_EDGE_NOTE_PROGRESS, after.progress, 0.0)
    }

    @Test
    fun quadraticProjectionFindsActualCurveProgress() {
        val curve = QuadraticBezier(
            CanvasPoint(0.0, 0.0),
            CanvasPoint(120.0, -180.0),
            CanvasPoint(300.0, 0.0),
        )
        val path = EdgePathGeometry.Quadratic(curve)
        val expected = quadraticPointAt(curve, 0.63)
        val projection = closestProgressOnEdgePath(expected, path, flatnessWorld = 0.25)!!

        assertEquals(0.63, projection.progress, 2e-3)
        assertTrue(projection.distanceWorld < 0.05)
        assertEquals(expected.x, projection.pointWorld.x, 0.5)
        assertEquals(expected.y, projection.pointWorld.y, 0.5)
    }

    @Test
    fun pathPointAndTangentRemainFiniteWhenGeometryChanges() {
        val first = requireNotNull(
            quadraticEdgeBetween(SOURCE, TARGET, CanvasPoint(360.0, -240.0)),
        ).curve
        val moved = requireNotNull(
            quadraticEdgeBetween(SOURCE, WorldRect(800.0, 120.0, 940.0, 220.0), CanvasPoint(360.0, -240.0)),
        ).curve

        listOf(first, moved).forEach { curve ->
            val path = EdgePathGeometry.Quadratic(curve)
            assertTrue(requireNotNull(pointOnEdgePath(path, 0.68)).isFinite)
            assertTrue(requireNotNull(tangentOnEdgePath(path, 0.68)).isFinite)
        }
        assertNotEquals(
            pointOnEdgePath(EdgePathGeometry.Quadratic(first), 0.68),
            pointOnEdgePath(EdgePathGeometry.Quadratic(moved), 0.68),
        )
    }

    @Test
    fun quadraticSplitHasOneContinuousPointAndTangentDirection() {
        val curve = QuadraticBezier(
            CanvasPoint(0.0, 0.0),
            CanvasPoint(200.0, -180.0),
            CanvasPoint(500.0, 80.0),
        )
        val (left, right) = requireNotNull(splitQuadraticAt(curve, 0.43))
        val leftTangent = quadraticDerivativeAt(left, 1.0)
        val rightTangent = quadraticDerivativeAt(right, 0.0)
        val cross = leftTangent.x * rightTangent.y - leftTangent.y * rightTangent.x
        val dot = leftTangent.x * rightTangent.x + leftTangent.y * rightTangent.y

        assertEquals(left.end, right.start)
        assertEquals(quadraticPointAt(curve, 0.43), left.end)
        assertEquals(0.0, cross, 1e-8)
        assertTrue(dot > 0.0)
    }

    @Test
    fun invalidOrDegenerateProjectionAndSplitFailSafely() {
        val zero = EdgePathGeometry.Straight(LineSegment(CanvasPoint.Zero, CanvasPoint.Zero))
        val curve = QuadraticBezier(CanvasPoint.Zero, CanvasPoint(1.0, 1.0), CanvasPoint(2.0, 0.0))

        assertNull(closestProgressOnEdgePath(CanvasPoint.Zero, zero, 0.5))
        assertNull(closestProgressOnEdgePath(CanvasPoint(Double.NaN, 0.0), zero, 0.5))
        assertNull(splitQuadraticAt(curve, 0.0))
        assertNull(splitQuadraticAt(curve, Double.NaN))
        assertNull(pointOnEdgePath(EdgePathGeometry.Quadratic(curve), Double.NaN))
    }

    private fun stateWithEdge(): EditorState {
        val nodes = listOf(
            PlotNode(nodeId(1), CanvasPoint(0.0, 0.0), widthWorld = 100.0),
            PlotNode(nodeId(2), CanvasPoint(700.0, 0.0), widthWorld = 100.0),
        )
        return EditorState(nodes = nodes, nextNodeIdValue = 3L)
            .connectNodes(nodeId(1), nodeId(2)).let { it as GraphEditResult.Applied }.state
    }

    private fun nodeId(value: Long) = PlotNodeId(value)

    companion object {
        private val EDGE_ID = PlotEdgeId(1L)
        private val SOURCE = WorldRect(0.0, 0.0, 100.0, 80.0)
        private val TARGET = WorldRect(700.0, 0.0, 800.0, 80.0)
    }
}
