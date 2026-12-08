package com.pulenge.plotcanvas.ui

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.ScreenRect
import com.pulenge.plotcanvas.editor.WorldRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasSemanticZoomTest {
    @Test
    fun representativeScalesMapToReadablePreviewAndOverview() {
        assertEquals(CanvasSemanticZoom.Overview, initialCanvasSemanticZoom(0.25))
        assertEquals(CanvasSemanticZoom.Preview, initialCanvasSemanticZoom(0.5))
        assertEquals(CanvasSemanticZoom.Readable, initialCanvasSemanticZoom(1.0))
        assertEquals(CanvasSemanticZoom.Readable, initialCanvasSemanticZoom(2.0))
    }

    @Test
    fun hysteresisPreventsThresholdFlicker() {
        var mode = CanvasSemanticZoom.Readable
        mode = resolveCanvasSemanticZoom(0.74, mode)
        assertEquals(CanvasSemanticZoom.Readable, mode)
        mode = resolveCanvasSemanticZoom(0.69, mode)
        assertEquals(CanvasSemanticZoom.Preview, mode)
        mode = resolveCanvasSemanticZoom(0.76, mode)
        assertEquals(CanvasSemanticZoom.Preview, mode)
        mode = resolveCanvasSemanticZoom(0.81, mode)
        assertEquals(CanvasSemanticZoom.Readable, mode)

        mode = resolveCanvasSemanticZoom(0.34, mode)
        assertEquals(CanvasSemanticZoom.Overview, mode)
        mode = resolveCanvasSemanticZoom(0.42, mode)
        assertEquals(CanvasSemanticZoom.Overview, mode)
        mode = resolveCanvasSemanticZoom(0.46, mode)
        assertEquals(CanvasSemanticZoom.Preview, mode)
    }

    @Test
    fun semanticBoundsChangeOnlyRenderingAndSelectedNodeRemainsReadable() {
        val nodes = listOf(
            PlotNode(PlotNodeId(1L), CanvasPoint(10.0, 20.0), "甲".repeat(200), 300.0),
            PlotNode(PlotNodeId(2L), CanvasPoint(500.0, 600.0), "乙".repeat(200), 320.0),
        )
        val fullBounds = mapOf(
            nodes[0].id to WorldRect(10.0, 20.0, 310.0, 820.0),
            nodes[1].id to WorldRect(500.0, 600.0, 820.0, 1_500.0),
        )

        val preview = semanticNodeBounds(
            nodes,
            fullBounds,
            CanvasSemanticZoom.Preview,
            selectedNodeId = nodes[1].id,
            editingNodeId = null,
            previewHeightWorld = 72.0,
            overviewHeightWorld = 44.0,
        )
        assertEquals(72.0, requireNotNull(preview[nodes[0].id]).height, 0.0)
        assertSame(fullBounds[nodes[1].id], preview[nodes[1].id])

        val overview = semanticNodeBounds(
            nodes,
            fullBounds,
            CanvasSemanticZoom.Overview,
            selectedNodeId = null,
            editingNodeId = null,
            previewHeightWorld = 72.0,
            overviewHeightWorld = 44.0,
        )
        assertEquals(44.0, requireNotNull(overview[nodes[0].id]).height, 0.0)
        assertEquals(44.0, requireNotNull(overview[nodes[1].id]).height, 0.0)
        assertEquals("甲".repeat(200), nodes[0].text)
        assertEquals("乙".repeat(200), nodes[1].text)
    }

    @Test
    fun previewUsesFirstContentLineWithoutChangingStoredText() {
        val source = "\n  第一行剧情推进并包含足够多的文字用于预览截断  \n第二行仍完整保留"
        val preview = nodeTextPreview(source, maximumCharacters = 12)

        assertEquals("第一行剧情推进并包含足够…", preview)
        assertTrue(source.contains("第二行仍完整保留"))
    }

    @Test
    fun edgeContentAnchorMustBeInsideEffectiveViewport() {
        val viewport = ScreenRect(10.0, 20.0, 110.0, 220.0)

        assertTrue(screenPointWithinViewport(CanvasPoint(10.0, 20.0), viewport))
        assertTrue(screenPointWithinViewport(CanvasPoint(110.0, 220.0), viewport))
        assertFalse(screenPointWithinViewport(CanvasPoint(9.99, 100.0), viewport))
        assertFalse(screenPointWithinViewport(CanvasPoint(50.0, 221.0), viewport))
        assertFalse(screenPointWithinViewport(CanvasPoint(Double.NaN, 50.0), viewport))
        assertTrue(screenPointWithinViewport(CanvasPoint(-5_000.0, 5_000.0), null))
    }
}

