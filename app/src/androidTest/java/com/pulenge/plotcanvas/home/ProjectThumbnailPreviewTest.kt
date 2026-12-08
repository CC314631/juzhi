package com.pulenge.plotcanvas.home

import android.graphics.BitmapFactory
import android.graphics.Color

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.persistence.room.renderProjectThumbnail
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import com.pulenge.plotcanvas.project.toBoardSnapshot
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProjectThumbnailPreviewTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun renderedGraphThumbnailContainsGeometryInsteadOfOnlyBackground() {
        val png = graphThumbnail()
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
        val background = Color.rgb(245, 244, 250)
        var nonBackgroundPixels = 0
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                if (bitmap.getPixel(x, y) != background) nonBackgroundPixels++
            }
        }
        bitmap.recycle()

        assertTrue("thumbnail must visibly summarize graph geometry", nonBackgroundPixels > 500)
    }

    @Test
    fun generatedThumbnailIsRenderedAsImageInProjectCardPreview() {
        val png = graphThumbnail()

        composeRule.setContent {
            PlotCanvasDemoTheme {
                ProjectThumbnailPreview(png)
            }
        }

        composeRule.onNodeWithContentDescription("项目缩略图", useUnmergedTree = true).assertExists()
    }

    @Test
    fun thumbnailUsesOnlyTheSelectedPaperColorNotGridOrAxes() {
        CanvasPaperPreset.entries.forEach { preset ->
            val snapshot = EditorState().toBoardSnapshot(
                boardId = BoardId("paper-${preset.storageKey}"),
                canvasAppearance = CanvasAppearance(preset, showGrid = true, showAxes = true),
            )
            val png = renderProjectThumbnail(snapshot)
            val bitmap = requireNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
            try {
                assertTrue("${preset.storageKey} alpha", Color.alpha(bitmap.getPixel(0, 0)) == 255)
                org.junit.Assert.assertEquals(preset.argb, bitmap.getPixel(0, 0))
                org.junit.Assert.assertEquals(preset.argb, bitmap.getPixel(bitmap.width - 1, bitmap.height - 1))
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun graphThumbnail(): ByteArray {
        val first = PlotNode(PlotNodeId(1L), CanvasPoint(20.0, 30.0), "bbhjbhjbj", 180.0)
        val second = PlotNode(PlotNodeId(2L), CanvasPoint(330.0, 150.0), "target", 150.0)
        val state = EditorState(
            nodes = listOf(first, second),
            edges = listOf(PlotEdge(PlotEdgeId(1L), first.id, second.id)),
            nextNodeIdValue = 3L,
            nextEdgeIdValue = 2L,
        )
        return renderProjectThumbnail(state.toBoardSnapshot(BoardId("thumbnail-board")))
    }
}
