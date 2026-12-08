package com.pulenge.plotcanvas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeDragIntentTest {
    @Test
    fun movementFromUnselectedNodeBelongsToCanvas() {
        val intent = NodeDragIntent(startedSelected = false, touchSlopPx = 8f)

        assertNull(intent.target)
        assertEquals(NodeDragTarget.Canvas, intent.onMovement(9f))
    }

    @Test
    fun movementFromAlreadySelectedNodeBelongsToNode() {
        val intent = NodeDragIntent(startedSelected = true, touchSlopPx = 8f)

        assertEquals(NodeDragTarget.Node, intent.onMovement(9f))
    }

    @Test
    fun smallJitterAndExactSlopDoNotChooseTarget() {
        for (selected in listOf(false, true)) {
            val intent = NodeDragIntent(startedSelected = selected, touchSlopPx = 8f)

            assertNull(intent.onMovement(0f))
            assertNull(intent.onMovement(3f))
            assertNull(intent.onMovement(8f))
            assertNull(intent.target)
        }
    }

    @Test
    fun longPressAfterSmallJitterClaimsNode() {
        val intent = NodeDragIntent(startedSelected = false, touchSlopPx = 8f)

        assertNull(intent.onMovement(7f))
        assertTrue(intent.onLongPress())
        assertEquals(NodeDragTarget.Node, intent.target)
        assertEquals(NodeDragTarget.Node, intent.onMovement(30f))
    }

    @Test
    fun canvasPanCannotBecomeNodeDragAfterLongPressTimeout() {
        val intent = NodeDragIntent(startedSelected = false, touchSlopPx = 8f)

        assertEquals(NodeDragTarget.Canvas, intent.onMovement(20f))
        assertFalse(intent.onLongPress())
        assertEquals(NodeDragTarget.Canvas, intent.onMovement(1f))
        assertEquals(NodeDragTarget.Canvas, intent.onMovement(100f))
    }

    @Test
    fun nodeDragRemainsClaimedWhenPointerReturnsToStart() {
        val intent = NodeDragIntent(startedSelected = true, touchSlopPx = 8f)

        assertEquals(NodeDragTarget.Node, intent.onMovement(20f))
        assertEquals(NodeDragTarget.Node, intent.onMovement(0f))
        assertFalse(intent.onLongPress())
    }

    @Test
    fun longPressOnlySucceedsOnce() {
        val intent = NodeDragIntent(startedSelected = false, touchSlopPx = 8f)

        assertTrue(intent.onLongPress())
        assertFalse(intent.onLongPress())
        assertEquals(NodeDragTarget.Node, intent.target)
    }

    @Test
    fun invalidMovementCannotChooseTargetOrChangeLockedTarget() {
        val intent = NodeDragIntent(startedSelected = false, touchSlopPx = 8f)

        for (distance in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -10f)) {
            assertNull(intent.onMovement(distance))
        }
        assertEquals(NodeDragTarget.Canvas, intent.onMovement(9f))
        assertEquals(NodeDragTarget.Canvas, intent.onMovement(Float.NaN))
    }

    @Test
    fun zeroSlopStillRequiresActualMovement() {
        val intent = NodeDragIntent(startedSelected = false, touchSlopPx = 0f)

        assertNull(intent.onMovement(0f))
        assertEquals(NodeDragTarget.Canvas, intent.onMovement(0.01f))
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeSlopIsRejected() {
        NodeDragIntent(startedSelected = false, touchSlopPx = -1f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun nanSlopIsRejected() {
        NodeDragIntent(startedSelected = false, touchSlopPx = Float.NaN)
    }

    @Test(expected = IllegalArgumentException::class)
    fun infiniteSlopIsRejected() {
        NodeDragIntent(startedSelected = false, touchSlopPx = Float.POSITIVE_INFINITY)
    }
}
