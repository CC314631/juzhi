package com.pulenge.plotcanvas.ui

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.MeasuredNodeHeight
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.nodeMeasurementCacheKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeMeasurementBatchTest {
    private val first = PlotNode(PlotNodeId(1L), CanvasPoint.Zero, "第一段剧情", 320.0)
    private val second = PlotNode(PlotNodeId(2L), CanvasPoint(500.0, 0.0), "第二段剧情", 320.0)

    @Test
    fun sameFrameKeepsOnlyLatestHeightAndPublishesOneChangedBatch() {
        val batch = NodeMeasurementBatch()
        val measurements = mutableMapOf<PlotNodeId, MeasuredNodeHeight>()
        batch.record(height(first, 90.0))
        batch.record(height(second, 120.0))
        batch.record(height(first, 140.0))
        assertTrue(measurements.isEmpty())
        assertTrue(batch.flushInto(measurements, listOf(first, second), 1L))
        assertEquals(height(first, 140.0), measurements[first.id])
        assertEquals(height(second, 120.0), measurements[second.id])
        assertFalse(batch.flushInto(measurements, listOf(first, second), 1L))
    }

    @Test
    fun textWidthAndLayoutChangesRejectOldFeedback() {
        for (current in listOf(first.copy(text = "已经编辑的新内容"), first.copy(widthWorld = 480.0))) {
            val batch = NodeMeasurementBatch()
            val measurements = mutableMapOf<PlotNodeId, MeasuredNodeHeight>()
            batch.record(height(first, 90.0))
            assertFalse(batch.flushInto(measurements, listOf(current), 1L))
            assertTrue(measurements.isEmpty())
        }
        val batch = NodeMeasurementBatch()
        val measurements = mutableMapOf<PlotNodeId, MeasuredNodeHeight>()
        batch.record(height(first, 90.0))
        assertFalse(batch.flushInto(measurements, listOf(first), 2L))
        assertTrue(measurements.isEmpty())
    }

    @Test
    fun deletionOrDisposalDropsPendingFeedbackWithoutResurrectingIt() {
        val batch = NodeMeasurementBatch()
        val measurements = mutableMapOf<PlotNodeId, MeasuredNodeHeight>()
        batch.record(height(first, 90.0))
        assertFalse(batch.flushInto(measurements, emptyList(), 1L))
        assertFalse(batch.flushInto(measurements, listOf(first), 1L))
        batch.record(height(first, 100.0))
        batch.clear()
        assertFalse(batch.flushInto(measurements, listOf(first), 1L))
        assertTrue(measurements.isEmpty())
    }

    @Test
    fun identicalFeedbackDoesNotRequestAnotherGeometryUpdate() {
        val batch = NodeMeasurementBatch()
        val measurement = height(first, 90.0)
        val measurements = mutableMapOf(first.id to measurement)
        repeat(80) { batch.record(measurement) }
        assertFalse(batch.flushInto(measurements, listOf(first), 1L))
        assertEquals(mapOf(first.id to measurement), measurements)
    }

    private fun height(node: PlotNode, heightWorld: Double) = MeasuredNodeHeight(
        requireNotNull(nodeMeasurementCacheKey(node, 1L)), heightWorld,
    )
}
