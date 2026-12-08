package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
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
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotDirection
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EditHistoryInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var editorState: MutableState<EditorState>

    @Test
    fun fixedButtonsCreateUndoRedoAndNeverMoveCanvas() {
        setEditorContent(EditorState())
        val undo = composeRule.onNodeWithTag(EditorTestTags.UndoButton)
        val redo = composeRule.onNodeWithTag(EditorTestTags.RedoButton)
        undo.assertIsNotEnabled()
        redo.assertIsNotEnabled()
        val controlsBounds = undo.fetchSemanticsNode().boundsInRoot

        composeRule.onNodeWithTag(EditorTestTags.CreateButton).performClick()
        undo.assertIsEnabled()
        val canvas = composeRule.onNodeWithTag(EditorTestTags.CanvasInput)
        canvas.performTouchInput {
            swipe(
                start = Offset(100f, height * 0.72f),
                end = Offset(240f, height * 0.78f),
            )
        }
        composeRule.waitForIdle()
        val transformBeforeUndo = editorState.value.canvasTransform
        assertNotEquals(CanvasTransform(), transformBeforeUndo)
        assertRectNear(controlsBounds, undo.fetchSemanticsNode().boundsInRoot)

        undo.performClick()
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertDoesNotExist()
        redo.assertIsEnabled()
        composeRule.runOnIdle {
            assertEquals(transformBeforeUndo, editorState.value.canvasTransform)
        }

        redo.performClick()
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
            assertNull(editorState.value.editingNodeId)
            assertEquals(transformBeforeUndo, editorState.value.canvasTransform)
        }
    }

    @Test
    fun undoDuringInlineEditingRevertsWholeSessionAndDisablesRedoWhileEditing() {
        setEditorContent(EditorState())
        composeRule.onNodeWithTag(EditorTestTags.CreateButton).performClick()
        val redo = composeRule.onNodeWithTag(EditorTestTags.RedoButton)
        redo.assertIsNotEnabled()
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))
            .performTextInput("一次完整文字编辑")

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals("", editorState.value.nodes.single().text)
            assertNull(editorState.value.editingNodeId)
        }

        redo.assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals("一次完整文字编辑", editorState.value.nodes.single().text)
            assertNull(editorState.value.editingNodeId)
        }
    }

    @Test
    fun nodeDragIsOneHistoryIntent() {
        val initial = singleNodeState(scale = 1.0, selected = false)
        setEditorContent(initial)
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()

        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput { click() }
        composeRule.waitUntil { editorState.value.selectedNodeId == PlotNodeId(1L) }
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput {
            swipe(center, center + Offset(140f, 80f))
        }
        composeRule.waitForIdle()
        val moved = editorState.value.nodes.single()
        assertNotEquals(initial.nodes.single().topLeftWorld, moved.topLeftWorld)

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(initial.nodes.single(), editorState.value.nodes.single())
        }
        composeRule.onNodeWithTag(EditorTestTags.RedoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(moved, editorState.value.nodes.single())
        }
    }

    @Test
    fun widthGestureUndoWorksAtRepresentativeScales() {
        setEditorContent(singleNodeState(scale = 0.5, selected = true))
        listOf(0.5, 1.0, 2.0).forEach { scale ->
            val initial = singleNodeState(scale = scale, selected = true)
            composeRule.runOnIdle { editorState.value = initial }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()

            composeRule.onNodeWithTag(EditorTestTags.widthHandle(1L)).performTouchInput {
                swipe(center, center + Offset(100f, 0f))
            }
            composeRule.waitForIdle()
            val changedWidth = editorState.value.nodes.single().widthWorld
            assertTrue("scale=$scale", changedWidth > initial.nodes.single().widthWorld)

            composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
            composeRule.runOnIdle {
                assertEquals(
                    initial.nodes.single().widthWorld,
                    editorState.value.nodes.single().widthWorld,
                    0.0,
                )
            }
        }
    }

    @Test
    fun modalEditorBlocksHistoryAndCancelDoesNotAddEntry() {
        setEditorContent(connectedState())
        composeRule.onNodeWithTag(EditorTestTags.EdgeColorButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.edgeColor(PlotEdgeColor.Red.name)).performClick()
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsEnabled()

        composeRule.onNodeWithTag(EditorTestTags.EdgeTextButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextDialog).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
        composeRule.onNodeWithTag(EditorTestTags.RedoButton).assertIsNotEnabled()
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextCancel).performClick()

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(PlotEdgeColor.DefaultGray, editorState.value.edges.single().color)
        }
    }

    @Test
    fun edgeGesturesAndExplicitTextSaveRoundTripThroughHistory() {
        val edgeId = PlotEdgeId(1L)
        val initial = connectedState()
            .updateEdgeDetailNote(edgeId, "历史备注")
            .selectEdge(edgeId)
        setEditorContent(initial)

        composeRule.onNodeWithTag(EditorTestTags.edgeControl(1L)).performTouchInput {
            swipe(center, center + Offset(0f, 140f), durationMillis = 500)
        }
        composeRule.waitUntil { editorState.value.edges.single().controlPoint != null }
        val curvedControl = editorState.value.edges.single().controlPoint
        assertNotNull(curvedControl)

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
        composeRule.runOnIdle { assertNull(editorState.value.edges.single().controlPoint) }
        composeRule.onNodeWithTag(EditorTestTags.RedoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(curvedControl, editorState.value.edges.single().controlPoint)
        }

        // Start the independent note-anchor intent from the stable straight-edge baseline.
        composeRule.runOnIdle { editorState.value = initial }
        composeRule.waitForIdle()
        val initialProgress = requireNotNull(editorState.value.edges.single().noteAnchor).progress
        composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(1L)).performTouchInput {
            swipe(center, center + Offset(100f, 0f), durationMillis = 500)
        }
        composeRule.waitForIdle()
        val movedProgress = requireNotNull(editorState.value.edges.single().noteAnchor).progress
        assertNotEquals(initialProgress, movedProgress, 0.0)

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(
                initialProgress,
                requireNotNull(editorState.value.edges.single().noteAnchor).progress,
                0.0,
            )
        }
        composeRule.onNodeWithTag(EditorTestTags.RedoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(
                movedProgress,
                requireNotNull(editorState.value.edges.single().noteAnchor).progress,
                0.0,
            )
        }

        composeRule.onNodeWithTag(EditorTestTags.EdgeTextButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextField).performTextInput("历史关系")
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextSave).performClick()
        composeRule.runOnIdle {
            assertEquals("历史关系", editorState.value.edges.single().relationshipText)
        }
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
        composeRule.runOnIdle {
            assertEquals("", editorState.value.edges.single().relationshipText)
        }
        composeRule.onNodeWithTag(EditorTestTags.RedoButton).performClick()
        composeRule.runOnIdle {
            assertEquals("历史关系", editorState.value.edges.single().relationshipText)
        }
    }

    @Test
    fun successorCreationAndCascadeDeleteAreSeparateAtomicIntents() {
        setEditorContent(singleNodeState(scale = 1.0, selected = true))

        composeRule.onNodeWithTag(
            EditorTestTags.directionControl(1L, PlotDirection.Right),
        ).performClick()
        composeRule.waitUntil { editorState.value.nodes.size == 2 }
        val createdNode = editorState.value.nodes.last()
        val createdEdge = editorState.value.edges.single()

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(1, editorState.value.nodes.size)
            assertTrue(editorState.value.edges.isEmpty())
        }
        composeRule.onNodeWithTag(EditorTestTags.RedoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(createdNode, editorState.value.nodes.last())
            assertEquals(createdEdge, editorState.value.edges.single())
            assertNull(editorState.value.editingNodeId)
        }

        composeRule.onNodeWithTag(EditorTestTags.DeleteButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.ConfirmDeleteButton).performClick()
        composeRule.waitUntil { editorState.value.nodes.size == 1 }
        composeRule.runOnIdle { assertTrue(editorState.value.edges.isEmpty()) }

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(createdNode, editorState.value.nodes.last())
            assertEquals(createdEdge, editorState.value.edges.single())
        }
        composeRule.onNodeWithTag(EditorTestTags.RedoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(1, editorState.value.nodes.size)
            assertTrue(editorState.value.edges.isEmpty())
        }
    }

    @Test
    fun edgeInsertionIsOneAtomicHistoryEntry() {
        val initial = spaciousConnectedState().selectEdge(PlotEdgeId(1L))
        val originalEdge = initial.edges.single()
        setEditorContent(initial)

        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertConfirm).performClick()
        composeRule.waitUntil { editorState.value.nodes.size == 3 }
        val insertedNodes = editorState.value.nodes
        val splitEdges = editorState.value.edges
        assertEquals(2, splitEdges.size)

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(initial.nodes, editorState.value.nodes)
            assertEquals(listOf(originalEdge), editorState.value.edges)
            assertNull(editorState.value.editingNodeId)
        }
        composeRule.onNodeWithTag(EditorTestTags.RedoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(insertedNodes, editorState.value.nodes)
            assertEquals(splitEdges, editorState.value.edges)
            assertNull(editorState.value.editingNodeId)
        }
    }

    @Test
    fun reverseConnectionAndBothSymmetricCurvesAreOneHistoryEntry() {
        val initial = connectedState()
        val forwardBefore = initial.edges.single()
        setEditorContent(initial)
        composeRule.onNodeWithTag(EditorTestTags.node(2L)).performClick()
        composeRule.waitUntil { editorState.value.selectedNodeId == PlotNodeId(2L) }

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
        val pairedEdges = editorState.value.edges
        assertTrue(pairedEdges.all { it.controlPoint != null })

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(forwardBefore), editorState.value.edges)
            assertNull(editorState.value.edges.single().controlPoint)
        }
        composeRule.onNodeWithTag(EditorTestTags.RedoButton).performClick()
        composeRule.runOnIdle {
            assertEquals(pairedEdges, editorState.value.edges)
            assertTrue(editorState.value.edges.all { it.controlPoint != null })
        }
    }

    @Test
    fun secondPointerRollbackOfSelectedNodeDragDoesNotCreateHistory() {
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

        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(initial.nodes.single(), editorState.value.nodes.single())
            assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
            assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
        }
    }

    private fun singleNodeState(scale: Double, selected: Boolean): EditorState =
        EditorState(canvasTransform = CanvasTransform(scale = scale))
            .createNodeAtScreen(CanvasPoint(320.0, 420.0), VIEWPORT_WIDTH)
            .finishEditing(clearSelection = !selected)

    private fun connectedState(): EditorState {
        var state = EditorState()
        listOf(CanvasPoint(180.0, 700.0), CanvasPoint(760.0, 700.0)).forEach { position ->
            state = state.clearSelectionAndEditing().createNodeAtScreen(position, VIEWPORT_WIDTH)
        }
        return (state.connectNodes(PlotNodeId(1L), PlotNodeId(2L)) as GraphEditResult.Applied).state
    }


    private fun spaciousConnectedState(): EditorState {
        var state = EditorState()
        listOf(CanvasPoint(80.0, 600.0), CanvasPoint(1150.0, 600.0)).forEach { position ->
            state = state.clearSelectionAndEditing().createNodeAtScreen(
                screenTopLeft = position,
                effectiveViewportWidthPx = INSERTION_CREATION_VIEWPORT_WIDTH,
            )
        }
        return (state.connectNodes(
            PlotNodeId(1L),
            PlotNodeId(2L),
        ) as GraphEditResult.Applied).state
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

    private fun assertRectNear(
        expected: androidx.compose.ui.geometry.Rect,
        actual: androidx.compose.ui.geometry.Rect,
    ) {
        assertEquals(expected.left, actual.left, PIXEL_TOLERANCE)
        assertEquals(expected.top, actual.top, PIXEL_TOLERANCE)
        assertEquals(expected.right, actual.right, PIXEL_TOLERANCE)
        assertEquals(expected.bottom, actual.bottom, PIXEL_TOLERANCE)
    }

    companion object {
        private const val VIEWPORT_WIDTH = 900.0
        private const val PIXEL_TOLERANCE = 1.0f
        private const val INSERTION_CREATION_VIEWPORT_WIDTH = 450.0
    }
}
