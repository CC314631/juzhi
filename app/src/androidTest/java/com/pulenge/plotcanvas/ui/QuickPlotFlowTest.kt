package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.GraphEditResult
import com.pulenge.plotcanvas.editor.PlotDirection
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class QuickPlotFlowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var editorState: MutableState<EditorState>

    @Test
    fun directionControlsRequireSelectionAndRemainVisibleWhileEditing() {
        val unselected = stateWithNodes(1).clearSelectionAndEditing()
        setEditorContent(unselected)

        PlotDirection.entries.forEach { direction ->
            composeRule.onNodeWithTag(directionTag(1L, direction)).assertDoesNotExist()
        }

        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput { click() }
        composeRule.waitUntil { editorState.value.selectedNodeId == PlotNodeId(1L) }
        PlotDirection.entries.forEach { direction ->
            composeRule.onNodeWithTag(directionTag(1L, direction)).assertExists()
        }

        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput { doubleClick() }
        composeRule.waitUntil { editorState.value.editingNodeId == PlotNodeId(1L) }
        PlotDirection.entries.forEach { direction ->
            composeRule.onNodeWithTag(directionTag(1L, direction)).assertExists()
        }
    }

    @Test
    fun clickingEveryDirectionCreatesDirectedSuccessorAndKeepsNewEditorOwner() {
        setEditorContent(stateWithNodes(1))

        PlotDirection.entries.forEach { direction ->
            composeRule.runOnIdle {
                editorState.value = stateWithNodes(1)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(directionTag(1L, direction)).assertExists()

            composeRule.onNodeWithTag(directionTag(1L, direction)).performTouchInput { click() }
            composeRule.waitUntil { editorState.value.nodes.size == 2 }

            composeRule.runOnIdle {
                val state = editorState.value
                val source = state.nodes.first()
                val target = state.nodes.last()
                assertEquals(1, state.edges.size)
                assertEquals(source.id, state.edges.single().sourceNodeId)
                assertEquals(target.id, state.edges.single().targetNodeId)
                assertEquals(target.id, state.selectedNodeId)
                assertEquals(target.id, state.editingNodeId)
                assertNull(state.selectedEdgeId)
                when (direction) {
                    PlotDirection.Up -> assertTrue(target.topLeftWorld.y < source.topLeftWorld.y)
                    PlotDirection.Right -> assertTrue(target.topLeftWorld.x > source.topLeftWorld.x)
                    PlotDirection.Down -> assertTrue(target.topLeftWorld.y > source.topLeftWorld.y)
                    PlotDirection.Left -> assertTrue(target.topLeftWorld.x < source.topLeftWorld.x)
                }
            }
        }
    }

    @Test
    fun draggingDirectionControlToBlankCreatesNodeAndEdge() {
        setEditorContent(stateWithNodes(1).selectNode(PlotNodeId(1L)))
        val handle = composeRule.onNodeWithTag(directionTag(1L, PlotDirection.Right))

        handle.performTouchInput {
            swipe(
                start = center,
                end = center + Offset(x = 40f, y = 300f),
                durationMillis = 500,
            )
        }
        composeRule.waitUntil { editorState.value.nodes.size == 2 }

        composeRule.runOnIdle {
            val state = editorState.value
            assertEquals(2, state.nodes.size)
            assertEquals(1, state.edges.size)
            assertEquals(state.nodes.last().id, state.editingNodeId)
            assertEquals(state.nodes.last().id, state.edges.single().targetNodeId)
        }
    }

    @Test
    fun draggingDirectionControlToExistingNodeCreatesOnlySelectedEdge() {
        setEditorContent(
            stateWithNodes(
                count = 2,
                screenPositions = listOf(
                    CanvasPoint(x = 80.0, y = 320.0),
                    CanvasPoint(x = 650.0, y = 320.0),
                ),
            ).selectNode(PlotNodeId(1L)),
        )
        val handle = composeRule.onNodeWithTag(directionTag(1L, PlotDirection.Right))
        val targetBounds = composeRule.onNodeWithTag(EditorTestTags.node(2L))
            .fetchSemanticsNode().boundsInRoot
        val handleBounds = handle.fetchSemanticsNode().boundsInRoot
        val targetInHandle = targetBounds.center - handleBounds.topLeft

        handle.performTouchInput {
            swipe(start = center, end = targetInHandle, durationMillis = 600)
        }
        composeRule.waitUntil { editorState.value.edges.size == 1 }

        composeRule.runOnIdle {
            val state = editorState.value
            assertEquals(2, state.nodes.size)
            assertEquals(1, state.edges.size)
            assertEquals(PlotNodeId(1L), state.edges.single().sourceNodeId)
            assertEquals(PlotNodeId(2L), state.edges.single().targetNodeId)
            assertEquals(state.edges.single().id, state.selectedEdgeId)
            assertNull(state.selectedNodeId)
            assertNull(state.editingNodeId)
        }
    }

    @Test
    fun draggingToAlreadyConnectedTargetLeavesGraphUnchanged() {
        setEditorContent(connectedState(scale = 1.0).selectNode(PlotNodeId(1L)))
        val handle = composeRule.onNodeWithTag(directionTag(1L, PlotDirection.Right))
        val targetBounds = composeRule.onNodeWithTag(EditorTestTags.node(2L))
            .fetchSemanticsNode().boundsInRoot
        val handleBounds = handle.fetchSemanticsNode().boundsInRoot

        handle.performTouchInput {
            swipe(
                start = center,
                end = targetBounds.center - handleBounds.topLeft,
                durationMillis = 600,
            )
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(2, editorState.value.nodes.size)
            assertEquals(1, editorState.value.edges.size)
            assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
            assertNull(editorState.value.selectedEdgeId)
        }
    }

    @Test
    fun repeatedDirectionalClicksBuildChainAndBranch() {
        setEditorContent(
            stateWithNodes(
                count = 1,
                scale = 0.5,
                screenPositions = listOf(CanvasPoint(x = 100.0, y = 500.0)),
                viewportWidth = EDGE_TEST_VIEWPORT_WIDTH,
            ),
        )

        composeRule.onNodeWithTag(directionTag(1L, PlotDirection.Right))
            .performTouchInput { click() }
        composeRule.waitUntil { editorState.value.nodes.size == 2 }
        composeRule.onNodeWithTag(directionTag(2L, PlotDirection.Right))
            .performTouchInput { click() }
        composeRule.waitUntil { editorState.value.nodes.size == 3 }

        composeRule.runOnIdle {
            editorState.value = editorState.value.selectNode(PlotNodeId(1L))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(directionTag(1L, PlotDirection.Down))
            .performTouchInput { click() }
        composeRule.waitUntil { editorState.value.nodes.size == 4 }

        composeRule.runOnIdle {
            val state = editorState.value
            assertEquals(3, state.edges.size)
            assertEquals(2, state.edges.count { it.sourceNodeId == PlotNodeId(1L) })
            assertEquals(
                listOf(PlotNodeId(2L), PlotNodeId(3L)),
                state.edges.take(2).map { it.targetNodeId },
            )
        }
    }

    @Test
    fun edgeCanBeSelectedWithStableScreenToleranceAtRepresentativeScales() {
        setEditorContent(connectedState(scale = 1.0).clearSelectionAndEditing())
        val canvas = composeRule.onNodeWithTag(EditorTestTags.CanvasInput)

        listOf(0.5, 1.0, 2.0).forEach { scale ->
            composeRule.runOnIdle {
                editorState.value = connectedState(scale).clearSelectionAndEditing()
            }
            composeRule.waitForIdle()
            val first = composeRule.onNodeWithTag(EditorTestTags.node(1L))
                .fetchSemanticsNode().boundsInRoot
            val second = composeRule.onNodeWithTag(EditorTestTags.node(2L))
                .fetchSemanticsNode().boundsInRoot
            val edgeMidpoint = Offset(
                x = (first.right + second.left) / 2f,
                y = (first.center.y + second.center.y) / 2f,
            )

            canvas.performTouchInput { click(edgeMidpoint) }
            composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
                editorState.value.selectedEdgeId == PlotEdgeId(1L)
            }
            composeRule.runOnIdle {
                assertEquals(PlotEdgeId(1L), editorState.value.selectedEdgeId)
                assertNull(editorState.value.selectedNodeId)
            }
        }
    }

    @Test
    fun edgeHitTracksNodeMoveResizeAndTextHeightChanges() {
        val initial = stateWithNodes(
            count = 2,
            screenPositions = listOf(
                CanvasPoint(x = 100.0, y = 280.0),
                CanvasPoint(x = 740.0, y = 500.0),
            ),
            viewportWidth = TEST_VIEWPORT_WIDTH,
        )
        val connected = (initial.connectNodes(
            PlotNodeId(1L),
            PlotNodeId(2L),
        ) as GraphEditResult.Applied).state.selectNode(PlotNodeId(1L))
        setEditorContent(connected)
        val firstNode = composeRule.onNodeWithTag(EditorTestTags.node(1L))
        val initialWidth = editorState.value.nodes.first().widthWorld

        firstNode.performTouchInput {
            swipe(start = center, end = center + Offset(x = 30f, y = 110f))
        }
        composeRule.onNodeWithTag(EditorTestTags.widthHandle(1L)).performTouchInput {
            swipe(start = center, end = center + Offset(x = 90f, y = 0f))
        }
        composeRule.runOnIdle {
            assertTrue(
                "Expected width > $initialWidth but was ${editorState.value.nodes.first().widthWorld}",
                editorState.value.nodes.first().widthWorld > initialWidth,
            )
        }
        firstNode.performTouchInput { doubleClick() }
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).performTextInput(
            "A changing plot node wraps over multiple lines. ".repeat(10),
        )
        composeRule.waitForIdle()

        val firstBounds = firstNode.fetchSemanticsNode().boundsInRoot
        val secondBounds = composeRule.onNodeWithTag(EditorTestTags.node(2L))
            .fetchSemanticsNode().boundsInRoot
        val currentEdgeMidpoint = Offset(
            x = (firstBounds.center.x + secondBounds.center.x) / 2f,
            y = (firstBounds.center.y + secondBounds.center.y) / 2f,
        )
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
            click(currentEdgeMidpoint)
        }
        composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
            editorState.value.selectedEdgeId == PlotEdgeId(1L)
        }

        composeRule.runOnIdle {
            assertEquals(PlotEdgeId(1L), editorState.value.selectedEdgeId)
            assertTrue(editorState.value.nodes.first().text.isNotEmpty())
        }
    }

    @Test
    fun edgeDeletionRequiresConfirmationAndCancelPreservesGraph() {
        setEditorContent(connectedState(scale = 1.0))

        composeRule.onNodeWithTag(EditorTestTags.DeleteButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.DeleteDialog).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.CancelDeleteButton).performClick()
        composeRule.runOnIdle {
            assertEquals(1, editorState.value.edges.size)
            assertEquals(PlotEdgeId(1L), editorState.value.selectedEdgeId)
        }

        composeRule.onNodeWithTag(EditorTestTags.DeleteButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.ConfirmDeleteButton).performClick()
        composeRule.waitUntil { editorState.value.edges.isEmpty() }
        composeRule.runOnIdle {
            assertTrue(editorState.value.edges.isEmpty())
            assertEquals(2, editorState.value.nodes.size)
            assertNull(editorState.value.selectedEdgeId)
        }
    }

    @Test
    fun nodeDeletionConfirmationCascadesConnectedEdges() {
        val connected = connectedState(scale = 1.0).selectNode(PlotNodeId(1L))
        setEditorContent(connected)

        composeRule.onNodeWithTag(EditorTestTags.DeleteButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.ConfirmDeleteButton).performClick()
        composeRule.waitUntil { editorState.value.nodes.size == 1 }

        composeRule.runOnIdle {
            assertEquals(listOf(PlotNodeId(2L)), editorState.value.nodes.map { it.id })
            assertTrue(editorState.value.edges.isEmpty())
            assertNull(editorState.value.selectedNodeId)
        }
    }

    @Test
    fun fixedCreateButtonStillCreatesIndependentNodeWithoutEdge() {
        setEditorContent(connectedState(scale = 1.0).clearSelectionAndEditing())
        val originalEdgeCount = editorState.value.edges.size

        composeRule.onNodeWithTag(EditorTestTags.CreateButton).performClick()
        composeRule.waitUntil { editorState.value.nodes.size == 3 }

        composeRule.runOnIdle {
            assertEquals(originalEdgeCount, editorState.value.edges.size)
            assertEquals(PlotNodeId(3L), editorState.value.selectedNodeId)
            assertEquals(PlotNodeId(3L), editorState.value.editingNodeId)
        }
    }

    private fun stateWithNodes(
        count: Int,
        scale: Double = 1.0,
        screenPositions: List<CanvasPoint> = List(count) { index ->
            CanvasPoint(x = 280.0 + index * 420.0, y = 600.0)
        },
        viewportWidth: Double = TEST_VIEWPORT_WIDTH,
    ): EditorState {
        var state = EditorState(canvasTransform = CanvasTransform(scale = scale))
        repeat(count) { index ->
            state = state
                .clearSelectionAndEditing()
                .createNodeAtScreen(
                    screenTopLeft = screenPositions[index],
                    effectiveViewportWidthPx = viewportWidth,
                )
        }
        return state
    }

    private fun connectedState(scale: Double): EditorState {
        val state = stateWithNodes(
            count = 2,
            scale = scale,
            screenPositions = listOf(
                CanvasPoint(x = 120.0, y = 360.0),
                CanvasPoint(x = 720.0, y = 360.0),
            ),
            viewportWidth = EDGE_TEST_VIEWPORT_WIDTH,
        )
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

    private fun directionTag(nodeId: Long, direction: PlotDirection): String =
        EditorTestTags.directionControl(nodeId, direction)

    companion object {
        private const val TEST_VIEWPORT_WIDTH = 900.0
        private const val EDGE_TEST_VIEWPORT_WIDTH = 450.0
        private const val SINGLE_TAP_TIMEOUT_MILLIS = 2_000L
    }
}
