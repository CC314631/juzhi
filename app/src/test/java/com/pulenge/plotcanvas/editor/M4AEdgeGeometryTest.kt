package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class M4AEdgeGeometryTest {
    @Test
    fun quadraticCurveIsClippedAtBothNodeRectangles() {
        val geometry = requireNotNull(
            quadraticEdgeBetween(SOURCE, TARGET, CanvasPoint(200.0, -160.0)),
        )

        assertTrue(SOURCE.contains(geometry.curve.start))
        assertTrue(TARGET.contains(geometry.curve.end))
        assertTrue(isOnBoundary(geometry.curve.start, SOURCE))
        assertTrue(isOnBoundary(geometry.curve.end, TARGET))
        assertTrue(!SOURCE.contains(quadraticPointAt(geometry.curve, 0.01)))
        assertTrue(!TARGET.contains(quadraticPointAt(geometry.curve, 0.99)))
    }

    @Test
    fun curvedArrowUsesTargetTangentRatherThanCenterChord() {
        val geometry = requireNotNull(
            quadraticEdgeBetween(SOURCE, TARGET, CanvasPoint(330.0, -180.0)),
        )
        val arrow = requireNotNull(
            arrowHeadForDirection(
                tip = geometry.curve.end,
                directionToTarget = geometry.directionToTarget,
                length = 12.0,
                halfWidth = 6.0,
            ),
        )
        val directionLength = hypot(
            geometry.directionToTarget.x,
            geometry.directionToTarget.y,
        )
        val leftFromTip = CanvasPoint(
            arrow.left.x - arrow.tip.x,
            arrow.left.y - arrow.tip.y,
        )

        assertEquals(1.0, directionLength, 1e-9)
        assertPointEquals(geometry.curve.end, arrow.tip)
        assertTrue(
            leftFromTip.x * geometry.directionToTarget.x +
                leftFromTip.y * geometry.directionToTarget.y < 0.0,
        )
        assertTrue(kotlin.math.abs(geometry.directionToTarget.y) > 0.05)
    }

    @Test
    fun edgePathPreservesStraightMigrationAndUsesControlForCurve() {
        val straight = requireNotNull(edgePathBetween(SOURCE, TARGET, null))
        val curved = requireNotNull(
            edgePathBetween(
                SOURCE,
                TARGET,
                EdgeControlPoint(CanvasPoint(200.0, -140.0)),
            ),
        )

        assertTrue(straight.first is EdgePathGeometry.Straight)
        assertTrue(curved.first is EdgePathGeometry.Quadratic)
    }

    @Test
    fun actualCurveHitDoesNotFallBackToItsChord() {
        val geometry = requireNotNull(
            quadraticEdgeBetween(SOURCE, TARGET, CanvasPoint(200.0, -180.0)),
        )
        val pointOnCurve = quadraticPointAt(geometry.curve, 0.5)
        val candidate = EdgeHitCandidate(
            edgeId = PlotEdgeId(1L),
            segment = LineSegment(geometry.curve.start, geometry.curve.end),
            quadraticControl = geometry.curve.control,
        )

        assertEquals(
            PlotEdgeId(1L),
            closestEdgeAtPoint(pointOnCurve, listOf(candidate), toleranceWorld = 1.0),
        )
        assertNull(
            closestEdgeAtPoint(
                pointOnCurve,
                listOf(candidate.copy(quadraticControl = null)),
                toleranceWorld = 1.0,
            ),
        )
    }

    @Test
    fun curvedHitToleranceIsStableInScreenSpaceAtRepresentativeScales() {
        val geometry = requireNotNull(
            quadraticEdgeBetween(SOURCE, TARGET, CanvasPoint(200.0, -180.0)),
        )
        val pointOnCurve = quadraticPointAt(geometry.curve, 0.5)
        val candidate = EdgeHitCandidate(
            edgeId = PlotEdgeId(7L),
            segment = LineSegment(geometry.curve.start, geometry.curve.end),
            quadraticControl = geometry.curve.control,
        )

        listOf(0.5, 1.0, 2.0).forEach { scale ->
            val tolerance = requireNotNull(worldHitTolerance(12.0, scale))
            val inside = CanvasPoint(pointOnCurve.x, pointOnCurve.y - 8.0 / scale)
            val outside = CanvasPoint(pointOnCurve.x, pointOnCurve.y - 16.0 / scale)
            assertEquals(
                "scale=$scale",
                PlotEdgeId(7L),
                closestEdgeAtPoint(inside, listOf(candidate), tolerance),
            )
            assertNull(
                "scale=$scale",
                closestEdgeAtPoint(outside, listOf(candidate), tolerance),
            )
        }
    }

    @Test
    fun straightSnapThresholdIsStableInScreenSpaceAtRepresentativeScales() {
        listOf(0.5, 1.0, 2.0).forEach { scale ->
            assertTrue(
                controlPointSnapsToStraight(
                    CanvasPoint(200.0, 11.0 / scale),
                    CanvasPoint(50.0, 0.0),
                    CanvasPoint(350.0, 0.0),
                    screenThresholdPx = 12.0,
                    scale = scale,
                ),
            )
            assertTrue(
                !controlPointSnapsToStraight(
                    CanvasPoint(200.0, 13.0 / scale),
                    CanvasPoint(50.0, 0.0),
                    CanvasPoint(350.0, 0.0),
                    screenThresholdPx = 12.0,
                    scale = scale,
                ),
            )
        }
    }

    @Test
    fun movingOrResizingNodeRecomputesClippedCurve() {
        val control = CanvasPoint(200.0, -140.0)
        val original = requireNotNull(quadraticEdgeBetween(SOURCE, TARGET, control))
        val movedTarget = WorldRect(420.0, 80.0, 580.0, 180.0)
        val recomputed = requireNotNull(quadraticEdgeBetween(SOURCE, movedTarget, control))

        assertTrue(original.curve.end != recomputed.curve.end)
        assertTrue(isOnBoundary(recomputed.curve.end, movedTarget))
    }

    @Test
    fun bidirectionalDefaultsAndMirroringAreSymmetric() {
        val controls = requireNotNull(
            defaultBidirectionalControlPoints(SOURCE.center, TARGET.center),
        )
        val existingDistance = signedDistanceFromCenterLine(
            controls.existing.positionWorld,
            SOURCE.center,
            TARGET.center,
        )
        val createdDistance = signedDistanceFromCenterLine(
            controls.created.positionWorld,
            SOURCE.center,
            TARGET.center,
        )
        val manual = EdgeControlPoint(CanvasPoint(170.0, -120.0))
        val mirrored = requireNotNull(
            mirrorControlPointAcrossCenterLine(manual, SOURCE.center, TARGET.center),
        )

        assertEquals(existingDistance, -createdDistance, 1e-9)
        assertEquals(CanvasPoint(170.0, 200.0), mirrored.positionWorld)
    }

    @Test
    fun degenerateAndNonFiniteQuadraticInputsFailSafely() {
        val overlapping = WorldRect(50.0, 20.0, 150.0, 100.0)
        val invalidPoint = CanvasPoint(Double.NaN, 0.0)
        val invalidCurve = QuadraticBezier(CanvasPoint.Zero, invalidPoint, CanvasPoint(1.0, 1.0))

        assertNull(quadraticEdgeBetween(SOURCE, overlapping, CanvasPoint(120.0, -80.0)))
        assertNull(quadraticEdgeBetween(SOURCE, TARGET, invalidPoint))
        assertNull(
            mirrorControlPointAcrossCenterLine(
                EdgeControlPoint(CanvasPoint.Zero),
                CanvasPoint.Zero,
                CanvasPoint.Zero,
            ),
        )
        assertNull(defaultBidirectionalControlPoints(CanvasPoint.Zero, CanvasPoint.Zero))
        assertEquals(
            Double.POSITIVE_INFINITY,
            pointToQuadraticDistance(CanvasPoint.Zero, invalidCurve, flatnessWorld = 0.5),
            0.0,
        )
        assertNull(
            arrowHeadForDirection(
                CanvasPoint.Zero,
                CanvasPoint.Zero,
                length = 10.0,
                halfWidth = 5.0,
            ),
        )
    }

    @Test
    fun quadraticClippingCoversFourDirectionsAndDiagonal() {
        val layouts = listOf(
            WorldRect(300.0, 0.0, 400.0, 80.0) to CanvasPoint(200.0, -140.0),
            WorldRect(-300.0, 0.0, -200.0, 80.0) to CanvasPoint(-100.0, 180.0),
            WorldRect(0.0, 300.0, 100.0, 380.0) to CanvasPoint(190.0, 190.0),
            WorldRect(0.0, -300.0, 100.0, -220.0) to CanvasPoint(-90.0, -110.0),
            WorldRect(300.0, 300.0, 400.0, 380.0) to CanvasPoint(90.0, 290.0),
        )

        layouts.forEach { (target, control) ->
            val geometry = requireNotNull(quadraticEdgeBetween(SOURCE, target, control))
            assertTrue(isOnBoundary(geometry.curve.start, SOURCE))
            assertTrue(isOnBoundary(geometry.curve.end, target))
            assertEquals(
                1.0,
                hypot(geometry.directionToTarget.x, geometry.directionToTarget.y),
                1e-9,
            )
        }
    }

    @Test
    fun overlappingCurvedHitsUseDistanceThenStableEdgeId() {
        val upper = requireNotNull(
            quadraticEdgeBetween(SOURCE, TARGET, CanvasPoint(200.0, -160.0)),
        ).curve
        val lower = requireNotNull(
            quadraticEdgeBetween(SOURCE, TARGET, CanvasPoint(200.0, 240.0)),
        ).curve
        val onUpper = quadraticPointAt(upper, 0.5)
        val upperCandidate = EdgeHitCandidate(
            PlotEdgeId(5L),
            LineSegment(upper.start, upper.end),
            upper.control,
        )
        val lowerCandidate = EdgeHitCandidate(
            PlotEdgeId(2L),
            LineSegment(lower.start, lower.end),
            lower.control,
        )

        assertEquals(
            PlotEdgeId(5L),
            closestEdgeAtPoint(onUpper, listOf(lowerCandidate, upperCandidate), 8.0),
        )
        assertEquals(
            PlotEdgeId(1L),
            closestEdgeAtPoint(
                onUpper,
                listOf(
                    upperCandidate.copy(edgeId = PlotEdgeId(3L)),
                    upperCandidate.copy(edgeId = PlotEdgeId(1L)),
                ),
                8.0,
            ),
        )
    }

    private fun isOnBoundary(point: CanvasPoint, rect: WorldRect): Boolean =
        kotlin.math.abs(point.x - rect.left) <= BOUNDARY_TOLERANCE ||
            kotlin.math.abs(point.x - rect.right) <= BOUNDARY_TOLERANCE ||
            kotlin.math.abs(point.y - rect.top) <= BOUNDARY_TOLERANCE ||
            kotlin.math.abs(point.y - rect.bottom) <= BOUNDARY_TOLERANCE

    private fun assertPointEquals(expected: CanvasPoint, actual: CanvasPoint) {
        assertEquals(expected.x, actual.x, 1e-9)
        assertEquals(expected.y, actual.y, 1e-9)
    }

    companion object {
        private val SOURCE = WorldRect(0.0, 0.0, 100.0, 80.0)
        private val TARGET = WorldRect(300.0, 0.0, 400.0, 80.0)
        private const val BOUNDARY_TOLERANCE = 1e-6
    }
}