package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.DEFAULT_EDGE_NOTE_PROGRESS
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.GraphEditResult
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import com.pulenge.plotcanvas.editor.WorldRect
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.sqrt

class M4BEdgeContentInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var editorState: MutableState<EditorState>

    @Test
    fun fiveItemToolbarKeepsReachableContentTargetsAtRepresentativeScales() {
        setEditorContent(contentState(scale = 0.5))

        var labelWidth = 0f
        var markerWidth = 0f
        listOf(0.5, 1.0, 2.0).forEachIndexed { index, scale ->
            if (index > 0) {
                composeRule.runOnIdle { editorState.value = contentState(scale) }
                composeRule.waitForIdle()
            }
            composeRule.onNodeWithTag(EditorTestTags.EdgeContextBar).assertExists()
            composeRule.onNodeWithTag(EditorTestTags.EdgeTextButton).assertExists()
            composeRule.onNodeWithTag(EditorTestTags.EdgeNoteButton).assertExists()
            composeRule.onNodeWithTag(EditorTestTags.EdgeColorButton).assertExists()
            composeRule.onNodeWithTag(EditorTestTags.EdgeInsertButton).assertExists()
            composeRule.onNodeWithTag(EditorTestTags.DeleteButton).assertExists()
            val label = composeRule.onNodeWithTag(EditorTestTags.relationshipLabel(1L))
                .assertExists()
            val marker = composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(1L))
                .assertExists()
            val currentLabelWidth = label.fetchSemanticsNode().boundsInRoot.width
            val currentMarkerWidth = marker.fetchSemanticsNode().boundsInRoot.width
            if (index == 0) {
                labelWidth = currentLabelWidth
                markerWidth = currentMarkerWidth
            } else {
                assertEquals(labelWidth, currentLabelWidth, PIXEL_TOLERANCE)
                assertEquals(markerWidth, currentMarkerWidth, PIXEL_TOLERANCE)
            }
        }
    }

    @Test
    fun relationshipEditorCancelsThenSavesNormalizedFullTextBehindEllipsizedLabel() {
        setEditorContent(connectedState().selectEdge(PlotEdgeId(1L)))
        val raw = "  触发\r\n下一幕  " + "很长的关系正文".repeat(40) + "  "
        val expected = "触发 下一幕  " + "很长的关系正文".repeat(40)

        composeRule.onNodeWithTag(EditorTestTags.EdgeTextButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextField)
            .performTextReplacement(raw)
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextCancel).performClick()
        composeRule.runOnIdle {
            assertEquals("", editorState.value.edges.single().relationshipText)
        }

        composeRule.onNodeWithTag(EditorTestTags.EdgeTextButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextField)
            .performTextReplacement(raw)
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextSave).performClick()
        composeRule.waitUntil { editorState.value.edges.single().relationshipText == expected }

        composeRule.onNodeWithTag(EditorTestTags.relationshipLabel(1L)).assertExists()
        composeRule.onNodeWithText(expected, useUnmergedTree = true).assertExists()
        composeRule.runOnIdle {
            assertEquals(expected, editorState.value.edges.single().relationshipText)
        }
    }

    @Test
    fun detailNoteSaveMarkerClickAndClearFollowSingleAnchorLifecycle() {
        setEditorContent(connectedState().selectEdge(PlotEdgeId(1L)))
        val note = "第一行\n第二行的详细说明"

        composeRule.onNodeWithTag(EditorTestTags.EdgeNoteButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeNoteField)
            .performTextReplacement(note)
        composeRule.onNodeWithTag(EditorTestTags.EdgeNoteSave).performClick()
        composeRule.waitUntil { editorState.value.edges.single().noteAnchor != null }
        composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(1L)).assertExists()
        composeRule.runOnIdle {
            val edge = editorState.value.edges.single()
            assertEquals(note, edge.detailNote)
            assertEquals(DEFAULT_EDGE_NOTE_PROGRESS, edge.noteAnchor?.progress ?: -1.0, TOLERANCE)
        }

        composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(1L)).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeNoteDialog).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.EdgeNoteField)
            .performTextReplacement("")
        composeRule.onNodeWithTag(EditorTestTags.EdgeNoteSave).performClick()
        composeRule.waitUntil { editorState.value.edges.single().noteAnchor == null }
        composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(1L)).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals("", editorState.value.edges.single().detailNote)
            assertNull(editorState.value.edges.single().noteAnchor)
        }
    }

    @Test
    fun noteMarkerTouchDoesNotPanCanvasOrMoveControlAtRepresentativeScales() {
        setEditorContent(contentState(scale = 0.5))

        listOf(0.5, 1.0, 2.0).forEach { scale ->
            val initial = contentState(scale)
            composeRule.runOnIdle { editorState.value = initial }
            composeRule.waitForIdle()
            val marker = composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(1L))
            val markerCenter = marker.fetchSemanticsNode().boundsInRoot.center
            val controlBounds = composeRule.onNodeWithTag(EditorTestTags.edgeControl(1L))
                .fetchSemanticsNode().boundsInRoot
            assertTrue(
                "scale=$scale markerCenter=$markerCenter controlBounds=$controlBounds",
                !controlBounds.contains(markerCenter),
            )
            val edge = initial.edges.single()
            val source = initial.nodes.single { it.id == edge.sourceNodeId }.topLeftWorld
            val target = initial.nodes.single { it.id == edge.targetNodeId }.topLeftWorld
            val directionX = target.x - source.x
            val directionY = target.y - source.y
            val directionLength = sqrt(directionX * directionX + directionY * directionY)
            val forwardDrag = Offset(
                x = (directionX / directionLength * 100.0).toFloat(),
                y = (directionY / directionLength * 100.0).toFloat(),
            )
            marker.performTouchInput {
                swipe(start = center, end = center + forwardDrag, durationMillis = 500)
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                val updatedEdge = editorState.value.edges.single()
                val progress = updatedEdge.noteAnchor?.progress
                assertNotNull(progress)
                assertEquals(
                    "scale=$scale canvas transform",
                    initial.canvasTransform,
                    editorState.value.canvasTransform,
                )
                assertNull("scale=$scale controlPoint=${updatedEdge.controlPoint}", updatedEdge.controlPoint)
                assertTrue("scale=$scale progress=$progress", progress!! in 0.0..1.0)
                assertEquals(initial.edges.single().detailNote, updatedEdge.detailNote)
            }
        }
    }

    @Test
    fun secondPointerCancelsNoteDraftAndTransfersGestureToCanvas() {
        val initial = contentState(scale = 1.0)
        setEditorContent(initial)
        val marker = composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(1L))

        marker.performTouchInput {
            val first = center
            down(pointerId = 0, position = first)
            moveBy(pointerId = 0, delta = Offset(90f, 0f), delayMillis = 100)
            val moved = first + Offset(90f, 0f)
            val second = moved + Offset(0f, 50f)
            down(pointerId = 1, position = second)
            moveTo(pointerId = 0, position = moved - Offset(60f, 0f), delayMillis = 100)
            moveTo(pointerId = 1, position = second + Offset(60f, 0f), delayMillis = 100)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(initial.edges, editorState.value.edges)
            assertEquals(PlotEdgeId(1L), editorState.value.selectedEdgeId)
            assertNotEquals(initial.canvasTransform, editorState.value.canvasTransform)
        }
    }

    @Test
    fun straightInsertionRequiresConfirmationAndCancelIsAtomic() {
        val initial = connectedState().selectEdge(PlotEdgeId(1L))
        setEditorContent(initial)

        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertDialog).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertCancel).performClick()
        composeRule.runOnIdle { assertEquals(initial, editorState.value) }

        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertConfirm).performClick()
        composeRule.waitUntil { editorState.value.nodes.size == 3 }
        composeRule.runOnIdle {
            val state = editorState.value
            assertEquals(3, state.nodes.size)
            assertEquals(2, state.edges.size)
            assertTrue(state.edges.all { it.controlPoint == null })
            assertEquals(PlotNodeId(3L), state.selectedNodeId)
            assertEquals(PlotNodeId(3L), state.editingNodeId)
        }
    }

    @Test
    fun curvedInsertionMovesContentAndLeavesReversePartnerByteForByteUnchanged() {
        var initial = contentState(scale = 1.0, curved = true, includeReverse = true)
        initial = initial.selectEdge(PlotEdgeId(1L))
        val reverseBefore = initial.edges.single { it.id == PlotEdgeId(2L) }
        setEditorContent(initial)

        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertConfirm).performClick()
        composeRule.waitUntil { editorState.value.nodes.size == 3 }
        composeRule.runOnIdle {
            val state = editorState.value
            val reverseAfter = state.edges.single { it.id == PlotEdgeId(2L) }
            val splitEdges = state.edges.filter { it.id != PlotEdgeId(2L) }
            assertEquals(reverseBefore, reverseAfter)
            assertEquals(2, splitEdges.size)
            assertTrue(splitEdges.all { it.controlPoint != null })
            assertTrue(splitEdges.all { it.color == PlotEdgeColor.Blue })
            assertEquals("推动", splitEdges.first().relationshipText)
            assertEquals("保留到前半段", splitEdges.first().detailNote)
            assertEquals("", splitEdges.last().relationshipText)
            assertEquals("", splitEdges.last().detailNote)
        }
    }

    @Test
    fun insertionFailureShowsReasonAndLeavesGraphAndIdsUntouched() {
        val initial = crowdedState()
        setEditorContent(initial)

        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertConfirm).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertFailureDialog).assertExists()
        composeRule.runOnIdle { assertEquals(initial, editorState.value) }
        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertFailureDismiss).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeInsertFailureDialog).assertDoesNotExist()
    }

    private fun connectedState(scale: Double = 1.0): EditorState {
        var state = EditorState(canvasTransform = CanvasTransform(scale = scale))
        listOf(CanvasPoint(100.0, 360.0), CanvasPoint(850.0, 360.0)).forEach { position ->
            state = state.clearSelectionAndEditing().createNodeAtScreen(
                screenTopLeft = position,
                effectiveViewportWidthPx = CREATION_VIEWPORT_WIDTH,
            )
        }
        return (state.connectNodes(PlotNodeId(1L), PlotNodeId(2L)) as GraphEditResult.Applied).state
    }

    private fun contentState(
        scale: Double,
        curved: Boolean = false,
        includeReverse: Boolean = false,
    ): EditorState {
        var state = connectedState(scale)
            .updateEdgeRelationshipText(PlotEdgeId(1L), "推动")
            .updateEdgeDetailNote(PlotEdgeId(1L), "保留到前半段")
            .updateEdgeColor(PlotEdgeId(1L), PlotEdgeColor.Blue)
        if (curved) {
            val control = state.canvasTransform.screenToWorld(CanvasPoint(475.0, -300.0))
            state = state.updateEdgeControlPoint(
                PlotEdgeId(1L),
                EdgeControlPoint(control),
            )
        }
        if (includeReverse) {
            val bounds = state.nodes.associate { node ->
                node.id to WorldRect(
                    left = node.topLeftWorld.x,
                    top = node.topLeftWorld.y,
                    right = node.topLeftWorld.x + node.widthWorld,
                    bottom = node.topLeftWorld.y + TEST_NODE_HEIGHT_WORLD,
                )
            }
            state = (state.connectNodes(
                PlotNodeId(2L),
                PlotNodeId(1L),
                bounds,
            ) as GraphEditResult.Applied).state
        }
        return state.selectEdge(PlotEdgeId(1L))
    }

    private fun crowdedState(): EditorState {
        var state = EditorState()
        listOf(CanvasPoint(100.0, 360.0), CanvasPoint(340.0, 360.0)).forEach { position ->
            state = state.clearSelectionAndEditing().createNodeAtScreen(
                screenTopLeft = position,
                effectiveViewportWidthPx = CREATION_VIEWPORT_WIDTH,
            )
        }
        return (state.connectNodes(PlotNodeId(1L), PlotNodeId(2L)) as GraphEditResult.Applied)
            .state
            .selectEdge(PlotEdgeId(1L))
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
        private const val CREATION_VIEWPORT_WIDTH = 450.0
        private const val PIXEL_TOLERANCE = 1.5f
        private const val TEST_NODE_HEIGHT_WORLD = 80.0
        private const val TOLERANCE = 1e-9
    }
}
