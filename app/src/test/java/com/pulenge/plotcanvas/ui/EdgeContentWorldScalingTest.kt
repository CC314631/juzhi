package com.pulenge.plotcanvas.ui

import com.pulenge.plotcanvas.canvas.CanvasTransform
import org.junit.Assert.assertEquals
import org.junit.Test

class EdgeContentWorldScalingTest {
    @Test
    fun relationshipAndNoteVisualsFollowEveryRepresentativeCanvasScale() {
        val baseNoteOffsetPx = 28.0

        listOf(0.25, 0.5, 1.0, 2.0, 4.0).forEach { scale ->
            val visualScale = edgeContentVisualScale(CanvasTransform(scale = scale))

            assertEquals("scale=$scale", scale.toFloat(), visualScale, 0f)
            assertEquals(
                "scale=$scale",
                baseNoteOffsetPx * scale,
                edgeNotePathOffsetPx(baseNoteOffsetPx, visualScale),
                1e-6,
            )
        }
    }
}