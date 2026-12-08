package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotDirection
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlotNodeEditorTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var editorState: MutableState<EditorState>

    @Test
    fun fixedCreateButtonCreatesFocusedEditableNode() {
        setEditorContent(EditorState())

        composeRule.onNodeWithTag(EditorTestTags.CreateButton).performClick()

        composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).assertIsFocused()
        composeRule.runOnIdle {
            assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
            assertEquals(PlotNodeId(1L), editorState.value.editingNodeId)
        }
    }

    @Test
    fun blankCanvasDoubleTapCreatesNodeAndSingleTapKeepsEmptyNode() {
        setEditorContent(EditorState())
        val canvas = composeRule.onNodeWithTag(EditorTestTags.CanvasInput)

        canvas.performTouchInput { doubleClick(Offset(x = 320f, y = 420f)) }

        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).assertIsFocused()
        canvas.performTouchInput {
            click(Offset(x = 40f, y = 500f))
        }
        composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
            editorState.value.editingNodeId == null
        }

        composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.EmptyPlaceholder).assertExists()
        composeRule.runOnIdle {
            assertEquals("", editorState.value.nodes.single().text)
            assertNull(editorState.value.selectedNodeId)
            assertNull(editorState.value.editingNodeId)
        }
    }

    @Test
    fun nodeSelectionReeditingAndOutsideTapFollowSingleOwnerState() {
        val initial = nodeState(screenTopLeft = CanvasPoint(x = 320.0, y = 420.0))
            .finishEditing(clearSelection = true)
        setEditorContent(initial)
        val node = composeRule.onNodeWithTag(EditorTestTags.node(1L))

        node.performTouchInput {
            click()
        }
        composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
            editorState.value.selectedNodeId == PlotNodeId(1L)
        }
        composeRule.runOnIdle {
            assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
            assertNull(editorState.value.editingNodeId)
        }

        node.performTouchInput { doubleClick() }
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).assertIsFocused()
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
            click(Offset(x = 40f, y = 600f))
        }
        composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
            editorState.value.selectedNodeId == null &&
                editorState.value.editingNodeId == null
        }
        composeRule.runOnIdle {
            assertNull(editorState.value.selectedNodeId)
            assertNull(editorState.value.editingNodeId)
        }

        node.performTouchInput { doubleClick() }
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).assertIsFocused()
        composeRule.runOnIdle {
            assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
            assertEquals(PlotNodeId(1L), editorState.value.editingNodeId)
        }
    }

    @Test
    fun longTextGrowsNodeAndClearingTextShrinksIt() {
        setEditorContent(nodeState(screenTopLeft = CanvasPoint(x = 120.0, y = 160.0)))
        val node = composeRule.onNodeWithTag(EditorTestTags.node(1L))
        val editor = composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))
        val initialHeight = node.fetchSemanticsNode().boundsInRoot.height

        editor.performTextInput(
            "A long plot beat that wraps across several lines. ".repeat(12),
        )
        composeRule.waitForIdle()
        val expandedHeight = node.fetchSemanticsNode().boundsInRoot.height

        editor.performTextClearance()
        composeRule.waitForIdle()
        val clearedHeight = node.fetchSemanticsNode().boundsInRoot.height

        assertTrue(expandedHeight > initialHeight)
        assertTrue(clearedHeight < expandedHeight)
        composeRule.runOnIdle {
            assertEquals("", editorState.value.nodes.single().text)
        }
    }

    @Test
    fun editingTextSurvivesPinchOutAndBackIn() {
        setEditorContent(nodeState(screenTopLeft = CanvasPoint(x = 220.0, y = 360.0)))
        val editor = composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))
        val canvas = composeRule.onNodeWithTag(EditorTestTags.CanvasInput)
        val expected = "survives zoom"

        editor.performTextInput(expected)
        canvas.performTouchInput {
            val focus = Offset(centerX, height * 0.72f)
            pinch(
                start0 = focus - Offset(55f, 0f),
                end0 = focus - Offset(120f, 0f),
                start1 = focus + Offset(55f, 0f),
                end1 = focus + Offset(120f, 0f),
            )
        }
        canvas.performTouchInput {
            val focus = Offset(centerX, height * 0.72f)
            pinch(
                start0 = focus - Offset(120f, 0f),
                end0 = focus - Offset(55f, 0f),
                start1 = focus + Offset(120f, 0f),
                end1 = focus + Offset(55f, 0f),
            )
        }

        composeRule.runOnIdle {
            assertEquals(expected, editorState.value.nodes.single().text)
        }
    }

    @Test
    fun directionControlCommitsSourceTextBeforeCreatingSuccessor() {
        setEditorContent(nodeState(screenTopLeft = CanvasPoint(x = 240.0, y = 380.0)))
        val expected = "source before successor"

        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).performTextInput(expected)
        composeRule.onNodeWithTag(
            EditorTestTags.directionControl(1L, PlotDirection.Right),
        ).performTouchInput { click() }
        composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
            editorState.value.nodes.size == 2 && editorState.value.edges.size == 1
        }

        composeRule.runOnIdle {
            val state = editorState.value
            assertEquals(expected, state.nodes.first { it.id == PlotNodeId(1L) }.text)
            assertEquals("", state.nodes.first { it.id == PlotNodeId(2L) }.text)
            assertEquals(PlotNodeId(2L), state.editingNodeId)
        }
    }

    @Test
    fun repeatedBackspaceCommitsLegalEmptyText() {
        val initialText = "delete me"
        setEditorContent(
            nodeState(screenTopLeft = CanvasPoint(x = 180.0, y = 300.0))
                .updateNodeText(PlotNodeId(1L), initialText),
        )

        val editor = composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))
        for (remaining in initialText.length - 1 downTo 0) {
            editor.performTextReplacement(initialText.take(remaining))
        }
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
            click(Offset(x = 40f, y = 650f))
        }
        composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
            editorState.value.editingNodeId == null
        }

        composeRule.runOnIdle {
            assertEquals("", editorState.value.nodes.single().text)
        }
    }

    @Test
    fun leavingEditAndReopeningKeepsCommittedText() {
        setEditorContent(nodeState(screenTopLeft = CanvasPoint(x = 260.0, y = 360.0)))
        val expected = "leave and reopen"
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).performTextInput(expected)

        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
            click(Offset(x = 40f, y = 650f))
        }
        composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
            editorState.value.editingNodeId == null
        }
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput { doubleClick() }

        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))
            .assertIsFocused()
            .assertTextContains(expected)
        composeRule.runOnIdle {
            assertEquals(expected, editorState.value.nodes.single().text)
        }
    }

    @Test
    fun slidingOnAnotherUnselectedNodePansCanvasAndCommitsTheActiveTextDraft() {
        val initial = EditorState()
            .createNodeAtScreen(
                screenTopLeft = CanvasPoint(x = 120.0, y = 180.0),
                effectiveViewportWidthPx = TEST_VIEWPORT_WIDTH,
            )
            .finishEditing()
            .createNodeAtScreen(
                screenTopLeft = CanvasPoint(x = 520.0, y = 460.0),
                effectiveViewportWidthPx = TEST_VIEWPORT_WIDTH,
            )
            .finishEditing()
            .beginEditing(PlotNodeId(1L))
        setEditorContent(initial)
        val expected = "keep this before panning over another node"

        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).performTextInput(expected)
        val target = composeRule.onNodeWithTag(EditorTestTags.node(2L))
        val beforeBounds = target.fetchSemanticsNode().boundsInRoot
        val beforeNode = editorState.value.nodes.first { it.id == PlotNodeId(2L) }
        val beforeTransform = editorState.value.canvasTransform
        target.performTouchInput {
            swipe(
                start = center,
                end = center + Offset(x = 90f, y = 50f),
            )
        }
        composeRule.waitForIdle()

        val afterBounds = target.fetchSemanticsNode().boundsInRoot
        assertTrue(afterBounds.left > beforeBounds.left + 50f)
        composeRule.runOnIdle {
            val state = editorState.value
            assertEquals(expected, state.nodes.first { it.id == PlotNodeId(1L) }.text)
            assertEquals(beforeNode, state.nodes.first { it.id == PlotNodeId(2L) })
            assertTrue(state.canvasTransform != beforeTransform)
            assertTrue(state.selectedNodeId != PlotNodeId(2L))
            assertNull(state.editingNodeId)
        }
    }
    @Test
    fun textHitAndCaretInsertionWorkAtHalfScale() {
        assertTextHitAndCaretInsertion(scale = 0.5)
    }

    @Test
    fun textHitAndCaretInsertionWorkAtUnitScale() {
        assertTextHitAndCaretInsertion(scale = 1.0)
    }

    @Test
    fun textHitAndCaretInsertionWorkAtDoubleScale() {
        assertTextHitAndCaretInsertion(scale = 2.0)
    }

    @Test
    fun tapThenDragMovesOnlySelectedNodeAtRepresentativeScales() {
        setEditorContent(
            nodeState(
                screenTopLeft = CanvasPoint(x = 320.0, y = 420.0),
                scale = 0.5,
            ).finishEditing(clearSelection = true),
        )
        val node = composeRule.onNodeWithTag(EditorTestTags.node(1L))

        listOf(0.5, 1.0, 2.0).forEach { scale ->
            composeRule.runOnIdle {
                editorState.value = nodeState(
                    screenTopLeft = CanvasPoint(x = 320.0, y = 420.0),
                    scale = scale,
                ).finishEditing(clearSelection = true)
            }
            composeRule.waitForIdle()
            node.performTouchInput { click() }
            composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
                editorState.value.selectedNodeId == PlotNodeId(1L)
            }
            val beforeBounds = node.fetchSemanticsNode().boundsInRoot
            val beforeTransform = editorState.value.canvasTransform

            node.performTouchInput {
                swipe(
                    start = center,
                    end = center + Offset(x = 90f, y = 50f),
                )
            }
            composeRule.waitForIdle()
            val afterBounds = node.fetchSemanticsNode().boundsInRoot

            val screenDeltaX = afterBounds.left - beforeBounds.left
            val screenDeltaY = afterBounds.top - beforeBounds.top
            assertTrue("scale=$scale, screenDeltaX=$screenDeltaX", screenDeltaX > 50f)
            assertTrue("scale=$scale, screenDeltaY=$screenDeltaY", screenDeltaY > 20f)
            composeRule.runOnIdle {
                assertEquals(beforeTransform, editorState.value.canvasTransform)
            }

            val firstMoved = editorState.value.nodes.single().topLeftWorld
            node.performTouchInput {
                swipe(start = center, end = center + Offset(x = 70f, y = 40f))
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                val secondMoved = editorState.value.nodes.single().topLeftWorld
                assertTrue("scale=$scale, repeated drag x", secondMoved.x > firstMoved.x)
                assertTrue("scale=$scale, repeated drag y", secondMoved.y > firstMoved.y)
                assertEquals(beforeTransform, editorState.value.canvasTransform)
            }
        }
    }

    @Test
    fun widthHandleChangesOnlyWidthAndKeepsEditingFocus() {
        val initial = nodeState(screenTopLeft = CanvasPoint(x = 120.0, y = 180.0))
            .updateNodeText(PlotNodeId(1L), "Editable")
        setEditorContent(initial)
        val editor = composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))
        val handle = composeRule.onNodeWithTag(EditorTestTags.widthHandle(1L))
        val initialNode = editorState.value.nodes.single()
        val initialTransform = editorState.value.canvasTransform

        editor.assertIsFocused()
        handle.performTouchInput {
            swipe(center, center + Offset(x = 120f, y = 30f))
        }

        editor.assertIsFocused()
        composeRule.runOnIdle {
            val resized = editorState.value.nodes.single()
            assertTrue(resized.widthWorld > initialNode.widthWorld)
            assertEquals(initialNode.topLeftWorld, resized.topLeftWorld)
            assertEquals(initialNode.text, resized.text)
            assertEquals(initialTransform, editorState.value.canvasTransform)
            assertEquals(PlotNodeId(1L), editorState.value.editingNodeId)
        }
    }

    @Test
    fun canvasPanAndPinchKeepFixedButtonStationary() {
        val initial = nodeState(screenTopLeft = CanvasPoint(x = 120.0, y = 120.0))
            .finishEditing(clearSelection = true)
        setEditorContent(initial)
        val canvas = composeRule.onNodeWithTag(EditorTestTags.CanvasInput)
        val button = composeRule.onNodeWithTag(EditorTestTags.CreateButton)
        val buttonBounds = button.fetchSemanticsNode().boundsInRoot

        canvas.performTouchInput {
            swipe(
                start = Offset(x = 100f, y = height * 0.72f),
                end = Offset(x = 220f, y = height * 0.78f),
            )
        }
        composeRule.runOnIdle {
            assertTrue(editorState.value.canvasTransform.offset.x > 80.0)
            assertTrue(editorState.value.canvasTransform.offset.y > 20.0)
        }
        assertRectNear(buttonBounds, button.fetchSemanticsNode().boundsInRoot)

        canvas.performTouchInput {
            val focus = Offset(x = centerX, y = height * 0.65f)
            pinch(
                start0 = focus - Offset(x = 60f, y = 0f),
                end0 = focus - Offset(x = 130f, y = 0f),
                start1 = focus + Offset(x = 60f, y = 0f),
                end1 = focus + Offset(x = 130f, y = 0f),
            )
        }
        composeRule.runOnIdle {
            assertTrue(editorState.value.canvasTransform.scale > 1.5)
        }
        assertRectNear(buttonBounds, button.fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun scaledTextLongPressDoesNotLoseEditingOrCorruptContent() {
        val id = PlotNodeId(1L)
        setEditorContent(
            nodeState(screenTopLeft = CanvasPoint(x = 180.0, y = 220.0), scale = 2.0)
                .updateNodeText(id, "Select this plot text"),
        )
        val editor = composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))

        editor.performTouchInput { longClick(center) }

        editor.assertIsFocused()
        composeRule.runOnIdle {
            assertEquals(id, editorState.value.editingNodeId)
            assertEquals("Select this plot text", editorState.value.nodes.single().text)
        }
    }

    private fun assertTextHitAndCaretInsertion(scale: Double) {
        val id = PlotNodeId(1L)
        setEditorContent(
            nodeState(
                screenTopLeft = CanvasPoint(x = 320.0, y = 420.0),
                scale = scale,
            ).updateNodeText(id, "Scale"),
        )
        val editor = composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))

        editor.assertIsFocused()
        editor.performTouchInput {
            click(Offset(x = width - 3f, y = centerY))
        }
        editor.performTextInput("X")

        editor.assertIsFocused()
        editor.assertTextContains("ScaleX")
        composeRule.runOnIdle {
            assertEquals("Scale", editorState.value.nodes.single().text)
            assertEquals(id, editorState.value.editingNodeId)
        }

        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
            click(Offset(x = 40f, y = 600f))
        }
        composeRule.waitUntil(timeoutMillis = SINGLE_TAP_TIMEOUT_MILLIS) {
            editorState.value.nodes.single().text == "ScaleX"
        }
    }

    private fun nodeState(
        screenTopLeft: CanvasPoint,
        scale: Double = 1.0,
    ): EditorState = EditorState(
        canvasTransform = CanvasTransform(scale = scale),
    ).createNodeAtScreen(
        screenTopLeft = screenTopLeft,
        effectiveViewportWidthPx = TEST_VIEWPORT_WIDTH,
    )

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
        private const val TEST_VIEWPORT_WIDTH = 900.0
        private const val PIXEL_TOLERANCE = 1.0f
        private const val SINGLE_TAP_TIMEOUT_MILLIS = 2_000L
    }
}
