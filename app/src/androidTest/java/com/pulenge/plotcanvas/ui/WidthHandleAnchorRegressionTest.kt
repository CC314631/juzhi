package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WidthHandleAnchorRegressionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var editorState: MutableState<EditorState>

    @Test
    fun longTextHandleStaysOnMeasuredCornerPastMaximumAndWhileDraggingBack() {
        val longText = "A long plot beat with enough text to wrap and reflow. ".repeat(40)
        val created = EditorState()
            .createNodeAtScreen(CanvasPoint(120.0, 180.0), TEST_VIEWPORT_WIDTH)
        val initial = created
            .resizeNodeByScreenDelta(
                nodeId = PlotNodeId(1L),
                screenDeltaX = INITIAL_NARROW_WIDTH_WORLD - created.nodes.single().widthWorld,
                minWidthWorld = INITIAL_NARROW_WIDTH_WORLD,
                maxWidthWorld = TEST_VIEWPORT_WIDTH,
            )
            .updateNodeText(PlotNodeId(1L), longText)
        setEditorContent(initial)

        val nodeTag = EditorTestTags.node(1L)
        val handleTag = EditorTestTags.widthHandle(1L)
        val editor = composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))
        val narrowHeight = composeRule.onNodeWithTag(nodeTag)
            .fetchSemanticsNode().boundsInRoot.height
        assertTrue(narrowHeight > 1_000f)
        val viewportWidth = composeRule.onNodeWithTag(EditorTestTags.CanvasInput)
            .fetchSemanticsNode().boundsInRoot.width.toDouble()
        val topLeftWorld = editorState.value.nodes.single().topLeftWorld

        listOf(0.5, 1.0, 2.0).forEach { scale ->
            val nearMaximumWidth = viewportWidth - WIDTH_BELOW_MAXIMUM_WORLD
            composeRule.runOnIdle {
                val scaled = editorState.value.copy(
                    canvasTransform = CanvasTransform(scale = scale),
                )
                val currentWidth = scaled.nodes.single().widthWorld
                val resized = scaled.resizeNodeByScreenDelta(
                    nodeId = PlotNodeId(1L),
                    screenDeltaX = (nearMaximumWidth - currentWidth) * scale,
                    minWidthWorld = viewportWidth / 4.0,
                    maxWidthWorld = viewportWidth,
                )
                val centeredOffsetX = viewportWidth / 2.0 -
                    (topLeftWorld.x + nearMaximumWidth) * scale
                editorState.value = resized.copy(
                    canvasTransform = CanvasTransform(
                        offset = CanvasPoint(centeredOffsetX, 0.0),
                        scale = scale,
                    ),
                )
            }
            composeRule.waitForIdle()

            editor.assertIsFocused()
            assertHandleAnchored(nodeTag, handleTag)

            val transformBeforeDrag = editorState.value.canvasTransform

            composeRule.onNodeWithTag(handleTag).performTouchInput {
                down(center)
                moveTo(center + Offset((80.0 * scale).toFloat(), 0f), delayMillis = 160)
                moveTo(center + Offset((300.0 * scale).toFloat(), 0f), delayMillis = 320)
                up()
            }
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                val state = editorState.value
                assertEquals(viewportWidth, state.nodes.single().widthWorld, TOLERANCE)
                assertEquals(topLeftWorld, state.nodes.single().topLeftWorld)
                assertEquals(longText, state.nodes.single().text)
                assertEquals(transformBeforeDrag, state.canvasTransform)
                assertEquals(PlotNodeId(1L), state.editingNodeId)
            }
            editor.assertIsFocused()
            assertHandleAnchored(nodeTag, handleTag)

            composeRule.onNodeWithTag(handleTag).performTouchInput {
                swipe(
                    start = center,
                    end = center - Offset((WIDTH_BACK_DRAG_WORLD * scale).toFloat(), 0f),
                    durationMillis = 500,
                )
            }
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                val widthAfterDraggingBack = editorState.value.nodes.single().widthWorld
                assertTrue(widthAfterDraggingBack < viewportWidth - MINIMUM_BACK_DRAG_WORLD)
                assertTrue(widthAfterDraggingBack >= viewportWidth / 4.0)
                assertEquals(topLeftWorld, editorState.value.nodes.single().topLeftWorld)
            }
            editor.assertIsFocused()
            assertHandleAnchored(nodeTag, handleTag)
        }
    }

    private fun assertHandleAnchored(nodeTag: String, handleTag: String) {
        val nodeBounds = composeRule.onNodeWithTag(nodeTag).fetchSemanticsNode().boundsInRoot
        val handleBounds = composeRule.onNodeWithTag(handleTag).fetchSemanticsNode().boundsInRoot
        assertEquals(nodeBounds.right, handleBounds.center.x, PIXEL_TOLERANCE)
        assertEquals(nodeBounds.bottom, handleBounds.center.y, PIXEL_TOLERANCE)
    }

    private fun setEditorContent(initialState: EditorState) {
        composeRule.setContent {
            PlotCanvasDemoTheme(dynamicColor = false) {
                val editorSession = remember { EditorSessionState(initialState) }
                editorState = editorSession.editorState
                InfiniteCanvasContent(editorSession = editorSession)
            }
        }
        composeRule.waitForIdle()
    }

    companion object {
        private const val TEST_VIEWPORT_WIDTH = 900.0
        private const val INITIAL_NARROW_WIDTH_WORLD = 120.0
        private const val WIDTH_BELOW_MAXIMUM_WORLD = 100.0
        private const val WIDTH_BACK_DRAG_WORLD = 240.0
        private const val MINIMUM_BACK_DRAG_WORLD = 100.0
        private const val PIXEL_TOLERANCE = 2.0f
        private const val TOLERANCE = 1e-6
    }
}
