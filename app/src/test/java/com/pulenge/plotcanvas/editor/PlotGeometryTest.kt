package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlotGeometryTest {
    @Test
    fun boundaryIntersectionHandlesAxisAndDiagonalDirections() {
        val rect = WorldRect(left = 0.0, top = 0.0, right = 100.0, bottom = 80.0)

        assertPointEquals(
            CanvasPoint(x = 100.0, y = 40.0),
            requireNotNull(boundaryPointToward(rect, CanvasPoint(x = 200.0, y = 40.0))),
        )
        assertPointEquals(
            CanvasPoint(x = 90.0, y = 80.0),
            requireNotNull(boundaryPointToward(rect, CanvasPoint(x = 130.0, y = 120.0))),
        )
    }

    @Test
    fun straightEdgeRunsFromSourceBoundaryToTargetBoundaryAndPointsAtTarget() {
        val source = WorldRect(left = 0.0, top = 0.0, right = 100.0, bottom = 80.0)
        val target = WorldRect(left = 220.0, top = 0.0, right = 320.0, bottom = 80.0)

        val geometry = requireNotNull(straightEdgeBetween(source, target))

        assertPointEquals(CanvasPoint(x = 100.0, y = 40.0), geometry.segment.start)
        assertPointEquals(CanvasPoint(x = 220.0, y = 40.0), geometry.segment.end)
        assertPointEquals(CanvasPoint(x = 1.0, y = 0.0), geometry.directionToTarget)
        val arrow = requireNotNull(arrowHeadFor(geometry.segment, length = 12.0, halfWidth = 6.0))
        assertPointEquals(geometry.segment.end, arrow.tip)
        assertTrue(arrow.left.x < arrow.tip.x)
        assertTrue(arrow.right.x < arrow.tip.x)
    }

    @Test
    fun diagonalStraightEdgeUsesOpposingRectangleCorners() {
        val source = WorldRect(left = 0.0, top = 0.0, right = 100.0, bottom = 100.0)
        val target = WorldRect(left = 200.0, top = 200.0, right = 300.0, bottom = 300.0)

        val geometry = requireNotNull(straightEdgeBetween(source, target))

        assertPointEquals(CanvasPoint(x = 100.0, y = 100.0), geometry.segment.start)
        assertPointEquals(CanvasPoint(x = 200.0, y = 200.0), geometry.segment.end)
        assertEquals(1.0, geometry.directionToTarget.x * geometry.directionToTarget.x +
            geometry.directionToTarget.y * geometry.directionToTarget.y, TOLERANCE)
    }

    @Test
    fun degenerateAndNonFiniteGeometryReturnsNoDrawableEdge() {
        val valid = WorldRect(left = 0.0, top = 0.0, right = 100.0, bottom = 100.0)
        val overlapping = WorldRect(left = 50.0, top = 50.0, right = 150.0, bottom = 150.0)
        val sameCenter = WorldRect(left = 25.0, top = 25.0, right = 75.0, bottom = 75.0)
        val invalid = WorldRect(
            left = Double.NaN,
            top = 0.0,
            right = 100.0,
            bottom = 100.0,
        )

        assertNull(straightEdgeBetween(valid, overlapping))
        assertNull(straightEdgeBetween(valid, sameCenter))
        assertNull(straightEdgeBetween(valid, invalid))
        assertNull(boundaryPointToward(valid, valid.center))
        assertNull(arrowHeadFor(LineSegment(CanvasPoint.Zero, CanvasPoint.Zero), 10.0, 5.0))
    }

    @Test
    fun pointToSegmentDistanceHandlesProjectionEndpointsAndZeroLength() {
        val segment = LineSegment(
            start = CanvasPoint(x = 0.0, y = 0.0),
            end = CanvasPoint(x = 100.0, y = 0.0),
        )

        assertEquals(12.0, pointToSegmentDistance(CanvasPoint(x = 40.0, y = 12.0), segment), TOLERANCE)
        assertEquals(10.0, pointToSegmentDistance(CanvasPoint(x = 110.0, y = 0.0), segment), TOLERANCE)
        assertEquals(
            5.0,
            pointToSegmentDistance(
                CanvasPoint(x = 3.0, y = 4.0),
                LineSegment(CanvasPoint.Zero, CanvasPoint.Zero),
            ),
            TOLERANCE,
        )
        assertEquals(
            Double.POSITIVE_INFINITY,
            pointToSegmentDistance(
                CanvasPoint(x = Double.NaN, y = 0.0),
                segment,
            ),
            0.0,
        )
    }

    @Test
    fun fixedScreenHitToleranceConvertsAtRepresentativeScales() {
        assertEquals(24.0, requireNotNull(worldHitTolerance(12.0, 0.5)), TOLERANCE)
        assertEquals(12.0, requireNotNull(worldHitTolerance(12.0, 1.0)), TOLERANCE)
        assertEquals(6.0, requireNotNull(worldHitTolerance(12.0, 2.0)), TOLERANCE)
        assertNull(worldHitTolerance(12.0, 0.0))
    }

    @Test
    fun overlappingEdgeHitsUseDistanceThenStableEdgeId() {
        val horizontal = LineSegment(CanvasPoint.Zero, CanvasPoint(x = 100.0, y = 0.0))
        val nearer = LineSegment(
            CanvasPoint(x = 0.0, y = 3.0),
            CanvasPoint(x = 100.0, y = 3.0),
        )

        assertEquals(
            PlotEdgeId(2L),
            closestEdgeAtPoint(
                pointWorld = CanvasPoint(x = 50.0, y = 4.0),
                candidates = listOf(
                    EdgeHitCandidate(PlotEdgeId(1L), horizontal),
                    EdgeHitCandidate(PlotEdgeId(2L), nearer),
                ),
                toleranceWorld = 8.0,
            ),
        )
        assertEquals(
            PlotEdgeId(1L),
            closestEdgeAtPoint(
                pointWorld = CanvasPoint(x = 50.0, y = 0.0),
                candidates = listOf(
                    EdgeHitCandidate(PlotEdgeId(2L), horizontal),
                    EdgeHitCandidate(PlotEdgeId(1L), horizontal),
                ),
                toleranceWorld = 8.0,
            ),
        )
    }

    @Test
    fun basePlacementAlignsCentersInAllFourDirections() {
        val source = WorldRect(left = 100.0, top = 100.0, right = 220.0, bottom = 180.0)
        val occupied = listOf(source)

        val right = place(source, occupied, PlotDirection.Right)
        val left = place(source, occupied, PlotDirection.Left)
        val down = place(source, occupied, PlotDirection.Down)
        val up = place(source, occupied, PlotDirection.Up)

        assertPointEquals(CanvasPoint(x = 260.0, y = 110.0), right.topLeftWorld)
        assertPointEquals(CanvasPoint(x = -40.0, y = 110.0), left.topLeftWorld)
        assertPointEquals(CanvasPoint(x = 110.0, y = 220.0), down.topLeftWorld)
        assertPointEquals(CanvasPoint(x = 110.0, y = 0.0), up.topLeftWorld)
        assertEquals(listOf(0, 0, 0, 0), listOf(right.slot, left.slot, down.slot, up.slot))
    }

    @Test
    fun occupiedPlacementUsesStablePositiveThenNegativeSlotOrder() {
        val source = WorldRect(left = 0.0, top = 0.0, right = 120.0, bottom = 80.0)
        val base = WorldRect(left = 160.0, top = 10.0, right = 260.0, bottom = 70.0)
        val plusOne = WorldRect(left = 160.0, top = 110.0, right = 260.0, bottom = 170.0)

        val placement = place(
            source = source,
            occupied = listOf(source, base, plusOne),
            direction = PlotDirection.Right,
        )

        assertEquals(-1, placement.slot)
        assertPointEquals(CanvasPoint(x = 160.0, y = -90.0), placement.topLeftWorld)
        assertEquals(listOf(0, 1, -1, 2, -2), (0..4).map(::placementSlotAt))
    }

    @Test
    fun invalidPlacementInputIsRejected() {
        val source = WorldRect(left = 0.0, top = 0.0, right = 100.0, bottom = 100.0)

        assertNull(
            findDirectionalPlacement(
                source = source,
                occupied = listOf(source),
                direction = PlotDirection.Right,
                newNodeWidthWorld = Double.NaN,
                newNodeHeightWorld = 60.0,
                gapWorld = 40.0,
                slotSpacingWorld = 100.0,
            ),
        )
    }

    private fun place(
        source: WorldRect,
        occupied: List<WorldRect>,
        direction: PlotDirection,
    ): DirectionalPlacement = requireNotNull(
        findDirectionalPlacement(
            source = source,
            occupied = occupied,
            direction = direction,
            newNodeWidthWorld = 100.0,
            newNodeHeightWorld = 60.0,
            gapWorld = 40.0,
            slotSpacingWorld = 100.0,
        ),
    )

    private fun assertPointEquals(expected: CanvasPoint, actual: CanvasPoint) {
        assertEquals(expected.x, actual.x, TOLERANCE)
        assertEquals(expected.y, actual.y, TOLERANCE)
    }

    companion object {
        private const val TOLERANCE = 1e-9
    }
}
