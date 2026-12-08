package com.pulenge.plotcanvas.canvas

import org.junit.Assert.assertEquals
import org.junit.Test

class CanvasTransformTest {
    @Test
    fun identityTransformLeavesCoordinatesUnchanged() {
        val transform = CanvasTransform()
        val point = CanvasPoint(x = 48.5, y = -12.25)

        assertPointEquals(point, transform.worldToScreen(point))
        assertPointEquals(point, transform.screenToWorld(point))
    }

    @Test
    fun worldToScreenAppliesScaleThenOffset() {
        val transform = CanvasTransform(
            offset = CanvasPoint(x = 12.0, y = -8.0),
            scale = 2.5,
        )

        assertPointEquals(
            expected = CanvasPoint(x = 22.0, y = -15.5),
            actual = transform.worldToScreen(CanvasPoint(x = 4.0, y = -3.0)),
        )
    }

    @Test
    fun screenToWorldReversesScaleAndOffset() {
        val transform = CanvasTransform(
            offset = CanvasPoint(x = 12.0, y = -8.0),
            scale = 2.5,
        )

        assertPointEquals(
            expected = CanvasPoint(x = 4.0, y = -3.0),
            actual = transform.screenToWorld(CanvasPoint(x = 22.0, y = -15.5)),
        )
    }

    @Test
    fun worldScreenWorldRoundTripIsStable() {
        val transform = CanvasTransform(
            offset = CanvasPoint(x = -731.25, y = 188.75),
            scale = 0.625,
        )
        val points = listOf(
            CanvasPoint.Zero,
            CanvasPoint(x = 1.0, y = -1.0),
            CanvasPoint(x = 12_345.678, y = -98_765.432),
        )

        points.forEach { world ->
            assertPointEquals(world, transform.screenToWorld(transform.worldToScreen(world)))
        }
    }

    @Test
    fun panUpdatesOffsetAndMapping() {
        val transform = CanvasTransform(
            offset = CanvasPoint(x = 10.0, y = 20.0),
            scale = 2.0,
        )

        val panned = transform.panBy(CanvasPoint(x = -3.0, y = 5.0))

        assertPointEquals(CanvasPoint(x = 7.0, y = 25.0), panned.offset)
        assertPointEquals(
            expected = CanvasPoint(x = 15.0, y = 19.0),
            actual = panned.worldToScreen(CanvasPoint(x = 4.0, y = -3.0)),
        )
    }

    @Test
    fun zoomAroundFocusKeepsWorldPointStable() {
        val transform = CanvasTransform(
            offset = CanvasPoint(x = 35.0, y = -70.0),
            scale = 0.75,
        )
        val focus = CanvasPoint(x = 420.0, y = 280.0)
        val worldAtFocus = transform.screenToWorld(focus)

        val zoomed = transform.zoomAround(screenFocus = focus, zoomFactor = 2.0)

        assertPointEquals(worldAtFocus, zoomed.screenToWorld(focus))
    }

    @Test
    fun zoomBelowMinimumIsClampedAndKeepsFocusStable() {
        val transform = CanvasTransform()
        val focus = CanvasPoint(x = 300.0, y = 500.0)
        val worldAtFocus = transform.screenToWorld(focus)

        val zoomed = transform.zoomAround(screenFocus = focus, zoomFactor = 0.001)

        assertEquals(CanvasTransform.MIN_SCALE, zoomed.scale, TOLERANCE)
        assertPointEquals(worldAtFocus, zoomed.screenToWorld(focus))
    }

    @Test
    fun zoomAboveMaximumIsClampedAndKeepsFocusStable() {
        val transform = CanvasTransform()
        val focus = CanvasPoint(x = -120.0, y = 640.0)
        val worldAtFocus = transform.screenToWorld(focus)

        val zoomed = transform.zoomAround(screenFocus = focus, zoomFactor = 100.0)

        assertEquals(CanvasTransform.MAX_SCALE, zoomed.scale, TOLERANCE)
        assertPointEquals(worldAtFocus, zoomed.screenToWorld(focus))
    }

    @Test
    fun combinedPanAndZoomMovesOldFocusByPanExactlyOnce() {
        val transform = CanvasTransform(
            offset = CanvasPoint(x = 10.0, y = -20.0),
            scale = 2.0,
        )
        val previousCentroid = CanvasPoint(x = 100.0, y = 200.0)
        val pan = CanvasPoint(x = 12.0, y = -7.0)
        val worldAtPreviousCentroid = transform.screenToWorld(previousCentroid)

        val updated = transform.applyGesture(
            screenFocus = previousCentroid,
            pan = pan,
            zoomFactor = 1.5,
        )

        assertEquals(3.0, updated.scale, TOLERANCE)
        assertPointEquals(
            expected = previousCentroid + pan,
            actual = updated.worldToScreen(worldAtPreviousCentroid),
        )
        assertEquals(
            transform.zoomAround(previousCentroid, 1.5).panBy(pan),
            updated,
        )
    }

    @Test
    fun invalidZoomFactorsDoNotPolluteState() {
        val transform = CanvasTransform(
            offset = CanvasPoint(x = 25.0, y = -40.0),
            scale = 1.25,
        )
        val focus = CanvasPoint(x = 100.0, y = 200.0)
        val invalidFactors = listOf(
            0.0,
            -1.0,
            Double.NaN,
            Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
        )

        invalidFactors.forEach { invalidFactor ->
            assertEquals(
                transform,
                transform.zoomAround(screenFocus = focus, zoomFactor = invalidFactor),
            )
        }
    }

    @Test
    fun nonFiniteGestureCoordinatesDoNotPolluteState() {
        val transform = CanvasTransform()

        assertEquals(
            transform,
            transform.applyGesture(
                screenFocus = CanvasPoint(x = Double.NaN, y = 0.0),
                pan = CanvasPoint.Zero,
                zoomFactor = 2.0,
            ),
        )
        assertEquals(
            transform,
            transform.applyGesture(
                screenFocus = CanvasPoint.Zero,
                pan = CanvasPoint(x = Double.POSITIVE_INFINITY, y = 0.0),
                zoomFactor = 2.0,
            ),
        )
    }

    private fun assertPointEquals(expected: CanvasPoint, actual: CanvasPoint) {
        assertEquals(expected.x, actual.x, TOLERANCE)
        assertEquals(expected.y, actual.y, TOLERANCE)
    }

    companion object {
        private const val TOLERANCE = 1e-9
    }
}
