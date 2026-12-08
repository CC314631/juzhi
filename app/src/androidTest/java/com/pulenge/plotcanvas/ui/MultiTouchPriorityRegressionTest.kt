package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.GraphEditResult
import com.pulenge.plotcanvas.editor.PlotDirection
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class MultiTouchPriorityRegressionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var editorState: MutableState<EditorState>

    @Test
    fun multiTouchFromUnselectedNodeBeforeSlopTransformsCanvasAtRepresentativeScales() {
        setEditorContent(singleNodeState(scale = 0.5, selected = false))

        listOf(0.5, 1.0, 2.0).forEach { scale ->
            val initial = singleNodeState(scale = scale, selected = false)
            composeRule.runOnIdle { editorState.value = initial }
            composeRule.waitForIdle()
            val node = composeRule.onNodeWithTag(EditorTestTags.node(1L))
            val bounds = node.fetchSemanticsNode().boundsInRoot
            val startFocus = bounds.center
            val worldAtFocus = initial.canvasTransform.screenToWorld(startFocus.toCanvasPoint())
            val pan = Offset(20f, 30f)

            composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
                val first = startFocus - Offset(25f, 0f)
                val second = startFocus + Offset(25f, 0f)
                down(pointerId = 0, position = first)
                down(pointerId = 1, position = second)
                // The first sample alone exceeds platform touch slop, so focal
                // stability can be asserted from this known pre-transform centroid.
                moveTo(pointerId = 0, position = first - Offset(100f, 0f) + pan, delayMillis = 100)
                moveTo(pointerId = 1, position = second + Offset(100f, 0f) + pan, delayMillis = 100)
                up(pointerId = 1)
                up(pointerId = 0)
            }
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                val final = editorState.value
                assertEquals(initial.nodes.single(), final.nodes.single())
                assertNull(final.selectedNodeId)
                assertNotEquals(initial.canvasTransform, final.canvasTransform)
                val mappedFocus = final.canvasTransform.worldToScreen(worldAtFocus)
                assertEquals(
                    (startFocus.x + pan.x).toDouble(),
                    mappedFocus.x,
                    FOCUS_TOLERANCE_PX,
                )
                assertEquals(
                    (startFocus.y + pan.y).toDouble(),
                    mappedFocus.y,
                    FOCUS_TOLERANCE_PX,
                )
            }
        }
    }

    @Test
    fun secondPointerAfterUnselectedNodePanContinuesCanvasWithoutSelectingNode() {
        val initial = singleNodeState(scale = 1.0, selected = false)
        setEditorContent(initial)
        val node = composeRule.onNodeWithTag(EditorTestTags.node(1L))

        node.performTouchInput {
            val first = center - Offset(25f, 0f)
            down(pointerId = 0, position = first)
            moveBy(pointerId = 0, delta = Offset(0f, 90f), delayMillis = 100)
            val firstAfterDrag = first + Offset(0f, 90f)
            val second = firstAfterDrag + Offset(50f, 0f)
            down(pointerId = 1, position = second)
            moveTo(pointerId = 0, position = firstAfterDrag - Offset(60f, 0f), delayMillis = 100)
            moveTo(pointerId = 1, position = second + Offset(60f, 0f), delayMillis = 100)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initial.nodes.single(), editorState.value.nodes.single())
            assertNull(editorState.value.selectedNodeId)
            assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
        }
    }

    @Test
    fun secondPointerRollsBackSelectedNodeDragButKeepsPriorSelection() {
        val initial = singleNodeState(scale = 1.0, selected = true)
        setEditorContent(initial)
        val node = composeRule.onNodeWithTag(EditorTestTags.node(1L))

        node.performTouchInput {
            val first = center - Offset(25f, 0f)
            down(pointerId = 0, position = first)
            moveBy(pointerId = 0, delta = Offset(0f, 90f), delayMillis = 100)
            val firstAfterDrag = first + Offset(0f, 90f)
            val second = firstAfterDrag + Offset(50f, 0f)
            down(pointerId = 1, position = second)
            moveTo(pointerId = 0, position = firstAfterDrag - Offset(60f, 0f), delayMillis = 100)
            moveTo(pointerId = 1, position = second + Offset(60f, 0f), delayMillis = 100)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initial.nodes.single(), editorState.value.nodes.single())
            assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
            assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
        }
    }

    @Test
    fun multiTouchInterruptsWidthHandleAndRestoresCommittedWidth() {
        val initial = singleNodeState(scale = 1.0, selected = true)
        setEditorContent(initial)
        val handle = composeRule.onNodeWithTag(EditorTestTags.widthHandle(1L))

        handle.performTouchInput {
            val first = center
            down(pointerId = 0, position = first)
            moveBy(pointerId = 0, delta = Offset(100f, 0f), delayMillis = 100)
            val firstAfterDrag = first + Offset(100f, 0f)
            val second = firstAfterDrag + Offset(0f, 50f)
            down(pointerId = 1, position = second)
            moveTo(pointerId = 0, position = firstAfterDrag - Offset(0f, 60f), delayMillis = 100)
            moveTo(pointerId = 1, position = second + Offset(0f, 60f), delayMillis = 100)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initial.nodes.single(), editorState.value.nodes.single())
            assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
            assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
        }
    }

    @Test
    fun multiTouchInterruptsEdgeControlAndDirectionControlWithoutGraphMutation() {
        val initialControl = EdgeControlPoint(CanvasPoint(420.0, 180.0))
        val edgeInitial = connectedState(scale = 1.0)
            .updateEdgeControlPoint(PlotEdgeId(1L), initialControl)
        setEditorContent(edgeInitial)

        composeRule.onNodeWithTag(EditorTestTags.edgeControl(1L)).performTouchInput {
            down(pointerId = 0, position = center)
            moveBy(pointerId = 0, delta = Offset(0f, -100f), delayMillis = 100)
            val firstAfterDrag = center + Offset(0f, -100f)
            val second = firstAfterDrag + Offset(50f, 0f)
            down(pointerId = 1, position = second)
            moveTo(pointerId = 0, position = firstAfterDrag - Offset(50f, 0f), delayMillis = 100)
            moveTo(pointerId = 1, position = second + Offset(50f, 0f), delayMillis = 100)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(initialControl, editorState.value.edges.single().controlPoint)
            assertNotEquals(edgeInitial.canvasTransform, editorState.value.canvasTransform)
        }

        val directionInitial = connectedState(scale = 1.0).selectNode(PlotNodeId(1L))
        composeRule.runOnIdle { editorState.value = directionInitial }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(
            EditorTestTags.directionControl(1L, PlotDirection.Up),
        ).performTouchInput {
            down(pointerId = 0, position = center)
            moveBy(pointerId = 0, delta = Offset(0f, -90f), delayMillis = 100)
            val firstAfterDrag = center + Offset(0f, -90f)
            val second = firstAfterDrag + Offset(50f, 0f)
            down(pointerId = 1, position = second)
            moveTo(pointerId = 0, position = firstAfterDrag - Offset(50f, 0f), delayMillis = 100)
            moveTo(pointerId = 1, position = second + Offset(50f, 0f), delayMillis = 100)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(directionInitial.nodes, editorState.value.nodes)
            assertEquals(directionInitial.edges, editorState.value.edges)
            assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
            assertNotEquals(directionInitial.canvasTransform, editorState.value.canvasTransform)
        }
    }

    private fun singleNodeState(scale: Double, selected: Boolean): EditorState =
        EditorState(canvasTransform = CanvasTransform(scale = scale))
            .createNodeAtScreen(CanvasPoint(320.0, 420.0), VIEWPORT_WIDTH)
            .finishEditing(clearSelection = !selected)

    private fun connectedState(scale: Double): EditorState {
        var state = EditorState(canvasTransform = CanvasTransform(scale = scale))
        listOf(CanvasPoint(180.0, 420.0), CanvasPoint(760.0, 420.0)).forEach { position ->
            state = state.clearSelectionAndEditing().createNodeAtScreen(position, VIEWPORT_WIDTH)
        }
        return (state.connectNodes(PlotNodeId(1L), PlotNodeId(2L)) as GraphEditResult.Applied).state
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

    private fun Offset.toCanvasPoint(): CanvasPoint = CanvasPoint(x.toDouble(), y.toDouble())

    companion object {
        private const val VIEWPORT_WIDTH = 900.0
        private const val FOCUS_TOLERANCE_PX = 3.0
    }
}
