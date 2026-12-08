package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NodeGestureOwnershipTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var editorState: MutableState<EditorState>
    private var longPressTimeoutMillis = 0L
    private var touchSlopPx = 0f
    private val haptics = mutableListOf<HapticFeedbackType>()

    @Test
    fun slidingOnUnselectedNodePansCanvasAtRepresentativeScales() {
        setEditorContent(singleNodeState(scale = 0.25))

        listOf(0.25, 0.5, 1.0, 2.0).forEach { scale ->
            val initial = singleNodeState(scale)
            composeRule.runOnIdle { editorState.value = initial }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput {
                swipe(center, center + Offset(110f, 80f), durationMillis = 160)
            }
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                assertEquals("scale=$scale", initial.nodes, editorState.value.nodes)
                assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
                assertTrue(editorState.value.canvasTransform.offset.x > initial.canvasTransform.offset.x)
                assertTrue(editorState.value.canvasTransform.offset.y > initial.canvasTransform.offset.y)
                assertEquals(scale, editorState.value.canvasTransform.scale, 0.0)
                assertNull(editorState.value.selectedNodeId)
                assertNull(editorState.value.editingNodeId)
                assertTrue(haptics.isEmpty())
            }
            composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
        }
    }

    @Test
    fun longPressWithSmallFingerMotionMovesNodeAsOneHistoryIntent() {
        setEditorContent(singleNodeState(scale = 0.5))

        listOf(0.5, 1.0, 2.0).forEachIndexed { index, scale ->
            val initial = singleNodeState(scale)
            composeRule.runOnIdle { editorState.value = initial }
            composeRule.waitForIdle()
            val smallMotion = minOf(touchSlopPx / 4f, 2f)

            composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput {
                down(center)
                moveBy(Offset(smallMotion, 0f), delayMillis = 40)
                advanceEventTime(longPressTimeoutMillis + 80)
                moveBy(Offset(60f, 30f), delayMillis = 60)
                moveBy(Offset(50f, 30f), delayMillis = 60)
                up()
            }
            composeRule.waitForIdle()
            val moved = editorState.value.nodes.single()

            composeRule.runOnIdle {
                assertTrue("scale=$scale", moved.topLeftWorld.x > initial.nodes.single().topLeftWorld.x)
                assertTrue("scale=$scale", moved.topLeftWorld.y > initial.nodes.single().topLeftWorld.y)
                assertEquals(initial.canvasTransform, editorState.value.canvasTransform)
                assertEquals(PlotNodeId(1L), editorState.value.selectedNodeId)
                assertNull(editorState.value.editingNodeId)
                assertEquals(index + 1, haptics.count { it == HapticFeedbackType.LongPress })
            }

            composeRule.onNodeWithTag(EditorTestTags.UndoButton).performClick()
            composeRule.runOnIdle { assertEquals(initial.nodes, editorState.value.nodes) }
            composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
            composeRule.onNodeWithTag(EditorTestTags.RedoButton).performClick()
            composeRule.runOnIdle { assertEquals(moved, editorState.value.nodes.single()) }
        }
    }

    @Test
    fun panPastSlopNeverTurnsIntoNodeMoveAfterHolding() {
        val initial = singleNodeState(scale = 1.0)
        setEditorContent(initial)

        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput {
            down(center)
            moveBy(Offset(touchSlopPx + 30f, 0f), delayMillis = 40)
            advanceEventTime(longPressTimeoutMillis + 80)
            moveBy(Offset(90f, 40f), delayMillis = 80)
            up()
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initial.nodes, editorState.value.nodes)
            assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
            assertNull(editorState.value.selectedNodeId)
            assertTrue(haptics.isEmpty())
        }
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
    }

    @Test
    fun panCrossingAnotherNodeKeepsCanvasOwnership() {
        val initial = singleNodeState(scale = 1.0)
            .createNodeAtScreen(CanvasPoint(700.0, 420.0), VIEWPORT_WIDTH)
            .finishEditing(clearSelection = true)
        setEditorContent(initial)
        val firstBounds = composeRule.onNodeWithTag(EditorTestTags.node(1L))
            .fetchSemanticsNode().boundsInRoot
        val secondBounds = composeRule.onNodeWithTag(EditorTestTags.node(2L))
            .fetchSemanticsNode().boundsInRoot

        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
            swipe(firstBounds.center, secondBounds.center, durationMillis = 180)
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initial.nodes, editorState.value.nodes)
            assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
            assertNull(editorState.value.selectedNodeId)
            assertTrue(haptics.isEmpty())
        }
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
    }

    @Test
    fun cancelAfterLongPressRollsBackNodeAndPreviousSelection() {
        val initial = singleNodeState(scale = 1.0)
            .createNodeAtScreen(CanvasPoint(700.0, 420.0), VIEWPORT_WIDTH)
            .finishEditing()
        setEditorContent(initial)

        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput {
            down(center)
            advanceEventTime(longPressTimeoutMillis + 80)
            moveBy(Offset(70f, 30f), delayMillis = 80)
            cancel()
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initial.nodes, editorState.value.nodes)
            assertEquals(initial.canvasTransform, editorState.value.canvasTransform)
            assertEquals(PlotNodeId(2L), editorState.value.selectedNodeId)
            assertEquals(listOf(HapticFeedbackType.LongPress), haptics)
        }
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
    }

    @Test
    fun secondPointerBeforeLongPressCannotReviveNodeOwnershipAfterTimeout() {
        val initial = singleNodeState(scale = 1.0)
        setEditorContent(initial)

        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput {
            val first = center - Offset(25f, 0f)
            val second = center + Offset(25f, 0f)
            down(pointerId = 0, position = first)
            down(pointerId = 1, position = second)
            advanceEventTime(longPressTimeoutMillis + 80)
            moveTo(pointerId = 0, position = first - Offset(60f, 0f), delayMillis = 100)
            moveTo(pointerId = 1, position = second + Offset(60f, 0f), delayMillis = 100)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initial.nodes, editorState.value.nodes)
            assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
            assertNull(editorState.value.selectedNodeId)
            assertNull(editorState.value.editingNodeId)
            assertTrue(haptics.isEmpty())
        }
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
    }

    @Test
    fun secondPointerCancelsLongPressNodeMoveAndTransfersToCanvas() {
        val initial = singleNodeState(scale = 1.0)
        setEditorContent(initial)

        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput {
            val first = center - Offset(25f, 0f)
            down(pointerId = 0, position = first)
            advanceEventTime(longPressTimeoutMillis + 80)
            moveBy(pointerId = 0, delta = Offset(0f, 70f), delayMillis = 80)
            val movedFirst = first + Offset(0f, 70f)
            val second = movedFirst + Offset(50f, 0f)
            down(pointerId = 1, position = second)
            moveTo(pointerId = 0, position = movedFirst - Offset(60f, 0f), delayMillis = 100)
            moveTo(pointerId = 1, position = second + Offset(60f, 0f), delayMillis = 100)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initial.nodes, editorState.value.nodes)
            assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
            assertNull(editorState.value.selectedNodeId)
            assertEquals(listOf(HapticFeedbackType.LongPress), haptics)
        }
        composeRule.onNodeWithTag(EditorTestTags.UndoButton).assertIsNotEnabled()
    }

    private fun singleNodeState(scale: Double): EditorState = EditorState(
        canvasTransform = CanvasTransform(scale = scale),
    ).createNodeAtScreen(CanvasPoint(320.0, 420.0), VIEWPORT_WIDTH)
        .finishEditing(clearSelection = true)

    private fun setEditorContent(initialState: EditorState) {
        composeRule.setContent {
            val viewConfiguration = LocalViewConfiguration.current
            longPressTimeoutMillis = viewConfiguration.longPressTimeoutMillis
            touchSlopPx = viewConfiguration.touchSlop
            val feedback = remember {
                object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        haptics += hapticFeedbackType
                    }
                }
            }
            CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                PlotCanvasDemoTheme(dynamicColor = false) {
                    val editorSession = remember { EditorSessionState(initialState) }
                    editorState = editorSession.editorState
                    InfiniteCanvasContent(editorSession = editorSession)
                }
            }
        }
        composeRule.waitForIdle()
    }

    companion object {
        private const val VIEWPORT_WIDTH = 900.0
    }
}
