package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.GraphEditResult
import com.pulenge.plotcanvas.editor.PlotDirection
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.quadraticEdgeBetween
import com.pulenge.plotcanvas.editor.quadraticPointAt
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

class M4AEdgeInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var editorState: MutableState<EditorState>

    @Test
    fun selectedEdgeShowsFixedScreenControlAndContextAtRepresentativeScales() {
        var referenceWidth = 0f
        setEditorContent(connectedState(scale = 0.5))
        listOf(0.5, 1.0, 2.0).forEachIndexed { index, scale ->
            if (index > 0) {
                composeRule.runOnIdle { editorState.value = connectedState(scale) }
                composeRule.waitForIdle()
            }
            val control = composeRule.onNodeWithTag(EditorTestTags.edgeControl(1L))
                .assertExists()
            composeRule.onNodeWithTag(EditorTestTags.EdgeContextBar).assertExists()
            val width = control.fetchSemanticsNode().boundsInRoot.width
            if (index == 0) referenceWidth = width else assertEquals(referenceWidth, width, 0.5f)
        }
        composeRule.runOnIdle { editorState.value = editorState.value.clearSelectionAndEditing() }
        composeRule.onNodeWithTag(EditorTestTags.edgeControl(1L)).assertDoesNotExist()
        composeRule.onNodeWithTag(EditorTestTags.EdgeContextBar).assertDoesNotExist()
    }

    @Test
    fun controlDragCommitsAndDraggingBackToCenterLineRestoresStraightEdge() {
        setEditorContent(connectedState(scale = 1.0))
        val controlTag = EditorTestTags.edgeControl(1L)
        val initialTransform = editorState.value.canvasTransform

        composeRule.onNodeWithTag(controlTag).performTouchInput {
            swipe(center, center + Offset(0f, -180f), durationMillis = 500)
        }
        composeRule.waitUntil { editorState.value.edges.single().controlPoint != null }
        composeRule.runOnIdle {
            assertEquals(initialTransform, editorState.value.canvasTransform)
        }

        val firstCenter = composeRule.onNodeWithTag(EditorTestTags.node(1L))
            .fetchSemanticsNode().boundsInRoot.center
        val secondCenter = composeRule.onNodeWithTag(EditorTestTags.node(2L))
            .fetchSemanticsNode().boundsInRoot.center
        val centerLineMidpoint = Offset(
            (firstCenter.x + secondCenter.x) / 2f,
            (firstCenter.y + secondCenter.y) / 2f,
        )
        val movedControl = composeRule.onNodeWithTag(controlTag)
        val controlBounds = movedControl.fetchSemanticsNode().boundsInRoot
        movedControl.performTouchInput {
            swipe(center, centerLineMidpoint - controlBounds.topLeft, durationMillis = 500)
        }
        composeRule.waitUntil { editorState.value.edges.single().controlPoint == null }
    }

    @Test
    fun secondPointerCancelsControlDraftWithoutChangingGraph() {
        val initialControl = EdgeControlPoint(CanvasPoint(420.0, 360.0))
        setEditorContent(
            connectedState(scale = 1.0)
                .updateEdgeControlPoint(PlotEdgeId(1L), initialControl),
        )

        composeRule.onNodeWithTag(EditorTestTags.edgeControl(1L)).performTouchInput {
            down(pointerId = 0, position = center)
            moveBy(pointerId = 0, delta = Offset(0f, -100f), delayMillis = 100)
            down(pointerId = 1, position = center + Offset(30f, 0f))
            moveBy(pointerId = 0, delta = Offset(0f, -30f), delayMillis = 50)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initialControl, editorState.value.edges.single().controlPoint)
        }
    }

    @Test
    fun colorPaletteChangesBusinessColorWithoutChangingShapeOrSelection() {
        val control = EdgeControlPoint(CanvasPoint(420.0, 360.0))
        setEditorContent(
            connectedState(scale = 1.0)
                .updateEdgeControlPoint(PlotEdgeId(1L), control),
        )

        composeRule.onNodeWithTag(EditorTestTags.EdgeColorButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeColorPalette).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.edgeColor(PlotEdgeColor.Blue.name))
            .performClick()
        composeRule.waitUntil { editorState.value.edges.single().color == PlotEdgeColor.Blue }

        composeRule.runOnIdle {
            val state = editorState.value
            assertEquals(PlotEdgeColor.Blue, state.edges.single().color)
            assertEquals(control, state.edges.single().controlPoint)
            assertEquals(PlotEdgeId(1L), state.selectedEdgeId)
        }
    }

    @Test
    fun curvedEdgeCanBeSelectedAtTheCurveInsteadOfItsChord() {
        val control = EdgeControlPoint(CanvasPoint(420.0, 360.0))
        setEditorContent(
            connectedState(scale = 1.0)
                .updateEdgeControlPoint(PlotEdgeId(1L), control)
                .clearSelectionAndEditing(),
        )
        val first = composeRule.onNodeWithTag(EditorTestTags.node(1L))
            .fetchSemanticsNode().boundsInRoot
        val second = composeRule.onNodeWithTag(EditorTestTags.node(2L))
            .fetchSemanticsNode().boundsInRoot
        val geometry = requireNotNull(
            quadraticEdgeBetween(
                source = WorldRect(
                    first.left.toDouble(),
                    first.top.toDouble(),
                    first.right.toDouble(),
                    first.bottom.toDouble(),
                ),
                target = WorldRect(
                    second.left.toDouble(),
                    second.top.toDouble(),
                    second.right.toDouble(),
                    second.bottom.toDouble(),
                ),
                controlPointWorld = control.positionWorld,
            ),
        )
        val curveMidpoint = quadraticPointAt(geometry.curve, 0.5)

        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
            click(Offset(curveMidpoint.x.toFloat(), curveMidpoint.y.toFloat()))
        }
        composeRule.waitUntil { editorState.value.selectedEdgeId == PlotEdgeId(1L) }
    }

    @Test
    fun draggingDirectionControlCreatesReverseEdgeAndBendsBothAtomically() {
        setEditorContent(connectedState(scale = 1.0).selectNode(PlotNodeId(2L)))
        val handle = composeRule.onNodeWithTag(
            EditorTestTags.directionControl(2L, PlotDirection.Left),
        )
        val targetBounds = composeRule.onNodeWithTag(EditorTestTags.node(1L))
            .fetchSemanticsNode().boundsInRoot
        val handleBounds = handle.fetchSemanticsNode().boundsInRoot

        handle.performTouchInput {
            swipe(
                start = center,
                end = targetBounds.center - handleBounds.topLeft,
                durationMillis = 600,
            )
        }
        composeRule.waitUntil { editorState.value.edges.size == 2 }

        composeRule.runOnIdle {
            val state = editorState.value
            assertEquals(PlotNodeId(1L), state.edges.first().sourceNodeId)
            assertEquals(PlotNodeId(2L), state.edges.first().targetNodeId)
            assertEquals(PlotNodeId(2L), state.edges.last().sourceNodeId)
            assertEquals(PlotNodeId(1L), state.edges.last().targetNodeId)
            assertNotNull(state.edges.first().controlPoint)
            assertNotNull(state.edges.last().controlPoint)
            assertEquals(PlotEdgeId(2L), state.selectedEdgeId)
        }
    }

    private fun connectedState(scale: Double): EditorState {
        var state = EditorState(canvasTransform = CanvasTransform(scale = scale))
        listOf(CanvasPoint(120.0, 600.0), CanvasPoint(720.0, 600.0)).forEach { position ->
            state = state.clearSelectionAndEditing().createNodeAtScreen(
                screenTopLeft = position,
                effectiveViewportWidthPx = VIEWPORT_WIDTH,
            )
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

    companion object {
        private const val VIEWPORT_WIDTH = 450.0
    }
}
