package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeGeometryVisibilityTest {
    @Test
    fun broadBoundsContainEntireEndpointRectanglesAndControlWithOutwardRounding() {
        val source = WorldRect(-300.0, 70.0, -180.0, 250.0)
        val target = WorldRect(340.0, -40.0, 480.0, 100.0)
        val control = CanvasPoint(50.0, -600.0)
        val bounds = requireNotNull(conservativeEdgeWorldAabb(source, target, control))

        assertTrue(bounds.left < source.left)
        assertTrue(bounds.top < control.y)
        assertTrue(bounds.right > target.right)
        assertTrue(bounds.bottom > source.bottom)
        listOf(source, target).forEach { rectangle ->
            assertTrue(bounds.contains(CanvasPoint(rectangle.left, rectangle.top)))
            assertTrue(bounds.contains(CanvasPoint(rectangle.right, rectangle.bottom)))
        }
        assertTrue(bounds.contains(control))
    }

    @Test
    fun fixedSeedClippedCrossScreenCurvesAreNeverRejectedByPreparedBounds() {
        val random = Random(9_041_017L)
        val sourceId = PlotNodeId(1L)
        val targetId = PlotNodeId(2L)
        repeat(200) { index ->
            val sourceX = -1_500.0 + random.nextDouble() * 500.0
            val targetX = 700.0 + random.nextDouble() * 500.0
            val sourceY = -200.0 + random.nextDouble() * 400.0
            val targetY = -200.0 + random.nextDouble() * 400.0
            val source = WorldRect(sourceX, sourceY, sourceX + 100.0, sourceY + 80.0)
            val target = WorldRect(targetX, targetY, targetX + 120.0, targetY + 100.0)
            val control = CanvasPoint(
                -200.0 + random.nextDouble() * 400.0,
                (400.0 + random.nextDouble() * 1_000.0) * if (index % 2 == 0) -1.0 else 1.0,
            )
            val edge = PlotEdge(
                PlotEdgeId(index.toLong() + 1L), sourceId, targetId, EdgeControlPoint(control),
            )
            val path = requireNotNull(edgePathBetween(source, target, edge.controlPoint)).first
            val center = requireNotNull(pointOnEdgePath(path, 0.5))
            val viewport = WorldAabb(center.x - 3.0, center.y - 3.0, center.x + 3.0, center.y + 3.0)
            assertFalse(viewport.contains(path.start))
            assertFalse(viewport.contains(path.end))
            assertTrue("actual curve must cross query $index", edgePathIntersectsWorldAabb(path, viewport))

            val prepared = prepareCoarseEdgeVisibilityCandidates(
                listOf(edge), mapOf(sourceId to source, targetId to target),
            )
            assertEquals(setOf(edge.id), queryCoarseEdgeVisibilityCandidates(prepared, viewport))
            val coarse = requireNotNull(prepared.single().boundsWorld)
            repeat(101) { sample ->
                assertTrue(
                    "curve $index sample $sample escaped its broad bounds",
                    coarse.contains(requireNotNull(pointOnEdgePath(path, sample / 100.0))),
                )
            }
        }
    }

    @Test
    fun straightCrossScreenPathAndBoundaryTouchRemainCandidates() {
        val first = PlotNodeId(1L)
        val second = PlotNodeId(2L)
        val edge = PlotEdge(PlotEdgeId(1L), first, second)
        val prepared = prepareCoarseEdgeVisibilityCandidates(
            listOf(edge),
            mapOf(
                first to WorldRect(-300.0, -40.0, -200.0, 40.0),
                second to WorldRect(200.0, -40.0, 300.0, 40.0),
            ),
        )

        assertEquals(
            setOf(edge.id),
            queryCoarseEdgeVisibilityCandidates(prepared, WorldAabb(-5.0, -5.0, 5.0, 5.0)),
        )
        assertEquals(
            setOf(edge.id),
            queryCoarseEdgeVisibilityCandidates(prepared, WorldAabb(300.0, 40.0, 320.0, 60.0)),
        )
    }

    @Test
    fun queryRetainsUnknownsAndStableOrderButRejectsKnownOffscreenBounds() {
        val first = PlotEdgeId(8L)
        val unknown = PlotEdgeId(3L)
        val invalid = PlotEdgeId(11L)
        val offscreen = PlotEdgeId(2L)
        val prepared = listOf(
            CoarseEdgeVisibilityCandidate(first, WorldAabb(-20.0, -20.0, 20.0, 20.0)),
            CoarseEdgeVisibilityCandidate(unknown, null),
            CoarseEdgeVisibilityCandidate(invalid, WorldAabb(Double.NaN, 0.0, 10.0, 10.0)),
            CoarseEdgeVisibilityCandidate(offscreen, WorldAabb(200.0, 200.0, 300.0, 300.0)),
        )

        val result = requireNotNull(
            queryCoarseEdgeVisibilityCandidates(prepared, WorldAabb(0.0, 0.0, 100.0, 100.0)),
        )
        assertEquals(listOf(first, unknown, invalid), result.toList())
        assertEquals(
            setOf(unknown, invalid),
            queryCoarseEdgeVisibilityCandidates(prepared, WorldAabb(500.0, 500.0, 600.0, 600.0)),
        )
    }

    @Test
    fun invalidQueryReturnsNoCullSignal() {
        val prepared = listOf(CoarseEdgeVisibilityCandidate(PlotEdgeId(1L), null))
        assertNull(queryCoarseEdgeVisibilityCandidates(prepared, null))
        assertNull(
            queryCoarseEdgeVisibilityCandidates(prepared, WorldAabb(100.0, 0.0, 0.0, 100.0)),
        )
        assertNull(
            queryCoarseEdgeVisibilityCandidates(prepared, WorldAabb(0.0, 0.0, Double.POSITIVE_INFINITY, 1.0)),
        )
    }

    @Test
    fun controlDraftExpandsBroadBoundsAndCancellationRestoresOriginalWithoutMutation() {
        val first = PlotNodeId(1L)
        val second = PlotNodeId(2L)
        val edge = PlotEdge(PlotEdgeId(1L), first, second)
        val edges = listOf(edge)
        val bounds = mapOf(
            first to WorldRect(-300.0, 400.0, -200.0, 480.0),
            second to WorldRect(200.0, 400.0, 300.0, 480.0),
        )
        val query = WorldAabb(-10.0, -20.0, 10.0, 20.0)
        val initial = prepareCoarseEdgeVisibilityCandidates(edges, bounds)
        val draft = prepareCoarseEdgeVisibilityCandidates(
            edges, bounds, edge.id, CanvasPoint(0.0, -600.0),
        )

        assertTrue(requireNotNull(queryCoarseEdgeVisibilityCandidates(initial, query)).isEmpty())
        assertEquals(setOf(edge.id), queryCoarseEdgeVisibilityCandidates(draft, query))
        assertEquals(initial, prepareCoarseEdgeVisibilityCandidates(edges, bounds))
        assertNull(edge.controlPoint)
        assertNull(prepareCoarseEdgeVisibilityCandidates(edges, bounds, edge.id).single().boundsWorld)
        assertNull(
            prepareCoarseEdgeVisibilityCandidates(
                edges, bounds, edge.id, CanvasPoint(Double.NaN, 0.0),
            ).single().boundsWorld,
        )
    }

    @Test
    fun missingInvalidAndOverflowingBoundsStayUnknown() {
        val valid = WorldRect(0.0, 0.0, 100.0, 80.0)
        val invalid = WorldRect(200.0, 0.0, 100.0, 80.0)
        val overflowing = WorldRect(Double.MAX_VALUE / 2.0, 0.0, Double.MAX_VALUE, 80.0)
        assertNull(conservativeEdgeWorldAabb(null, valid, null))
        assertNull(conservativeEdgeWorldAabb(valid, invalid, null))
        assertNull(conservativeEdgeWorldAabb(valid, overflowing, null))
        assertNull(conservativeEdgeWorldAabb(valid, valid, CanvasPoint(0.0, Double.POSITIVE_INFINITY)))

        val edge = PlotEdge(PlotEdgeId(1L), PlotNodeId(1L), PlotNodeId(2L))
        val prepared = prepareCoarseEdgeVisibilityCandidates(listOf(edge), mapOf(edge.sourceNodeId to valid))
        assertNull(prepared.single().boundsWorld)
        assertEquals(
            setOf(edge.id),
            queryCoarseEdgeVisibilityCandidates(prepared, WorldAabb(500.0, 500.0, 600.0, 600.0)),
        )
    }
}
