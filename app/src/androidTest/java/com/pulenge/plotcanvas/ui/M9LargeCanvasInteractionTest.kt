package com.pulenge.plotcanvas.ui

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.testing.M9GraphScale
import com.pulenge.plotcanvas.testing.M9LargeGraphFixtureFactory
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class M9LargeCanvasInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var editorState: MutableState<EditorState>

    @Test
    fun supportedGraphUsesSemanticDetailAndCullsFarContentAtFourScales() {
        val startedAt = SystemClock.elapsedRealtime()
        val fixture = M9LargeGraphFixtureFactory.create(M9GraphScale.Supported)
        val base = fixture.project.board.validatedEditorState().clearSelectionAndEditing()
        val contentEdge = base.edges.first { it.relationshipText.isNotEmpty() && it.noteAnchor != null }
        val nearby = requireNotNull(base.nodes.firstOrNull { it.id == contentEdge.sourceNodeId })
        val far = base.nodes.last()
        setEditorContent(base)

        listOf(0.25, 0.5, 1.0, 2.0).forEach { scale ->
            val transform = CanvasTransform(
                offset = CanvasPoint(
                    x = 420.0 - nearby.topLeftWorld.x * scale,
                    y = 520.0 - nearby.topLeftWorld.y * scale,
                ),
                scale = scale,
            )
            composeRule.runOnIdle {
                editorState.value = base.copy(canvasTransform = transform)
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(EditorTestTags.node(nearby.id.sessionValue)).assertExists()
            composeRule.onNodeWithTag(EditorTestTags.node(far.id.sessionValue)).assertDoesNotExist()
            when (scale) {
                0.25 -> {
                    composeRule.onNodeWithTag(EditorTestTags.nodeOverview(nearby.id.sessionValue)).assertExists()
                    composeRule.onNodeWithTag(EditorTestTags.nodePreview(nearby.id.sessionValue)).assertDoesNotExist()
                    composeRule.onNodeWithTag(EditorTestTags.relationshipLabel(contentEdge.id.sessionValue)).assertDoesNotExist()
                    composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(contentEdge.id.sessionValue)).assertDoesNotExist()
                }
                0.5 -> {
                    composeRule.onNodeWithTag(EditorTestTags.nodePreview(nearby.id.sessionValue)).assertExists()
                    composeRule.onNodeWithTag(EditorTestTags.nodeOverview(nearby.id.sessionValue)).assertDoesNotExist()
                    composeRule.onNodeWithTag(EditorTestTags.relationshipLabel(contentEdge.id.sessionValue)).assertDoesNotExist()
                    composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(contentEdge.id.sessionValue)).assertDoesNotExist()
                }
                else -> {
                    composeRule.onNodeWithTag(EditorTestTags.nodePreview(nearby.id.sessionValue)).assertDoesNotExist()
                    composeRule.onNodeWithTag(EditorTestTags.nodeOverview(nearby.id.sessionValue)).assertDoesNotExist()
                    composeRule.onNodeWithTag(EditorTestTags.relationshipLabel(contentEdge.id.sessionValue)).assertExists()
                    composeRule.onNodeWithTag(EditorTestTags.edgeNoteMarker(contentEdge.id.sessionValue)).assertExists()
                }
            }
        }
        Log.i(
            PerformanceLogTag,
            "canvas_scale=Supported|nodes=5000|edges=10000|semantic_four_scales_ms=" +
                (SystemClock.elapsedRealtime() - startedAt) +
                "|pss_mib=" + formatMiB(Debug.getPss().toDouble() / 1024.0),
        )
    }

    @Test
    fun supportedGraphCommitsOneNodeGestureOneTextSessionAndOneRelationshipSave() {
        val fixture = M9LargeGraphFixtureFactory.create(M9GraphScale.Supported)
        val base = fixture.project.board.validatedEditorState().clearSelectionAndEditing()
        val node = base.nodes.first()
        val positioned = base.copy(
            canvasTransform = CanvasTransform(
                offset = CanvasPoint(
                    x = 420.0 - node.topLeftWorld.x,
                    y = 520.0 - node.topLeftWorld.y,
                ),
                scale = 1.0,
            ),
        )
        setEditorContent(positioned)
        val startedAt = SystemClock.elapsedRealtime()
        val nodeUi = composeRule.onNodeWithTag(EditorTestTags.node(node.id.sessionValue))

        nodeUi.performTouchInput { click() }
        composeRule.waitUntil { editorState.value.selectedNodeId == node.id }
        nodeUi.performTouchInput {
            swipe(
                start = center,
                end = center + Offset(96f, 64f),
                durationMillis = 500,
            )
        }
        composeRule.waitForIdle()
        val moved = editorState.value.nodes.first { it.id == node.id }
        assertNotEquals(node.topLeftWorld, moved.topLeftWorld)

        nodeUi.performTouchInput { doubleClick() }
        val editor = composeRule.onNodeWithTag(EditorTestTags.textEditor(node.id.sessionValue))
        editor.performTextInput("增补")
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
            click(Offset(40f, height * 0.5f))
        }
        composeRule.waitUntil { editorState.value.nodes.first { it.id == node.id }.text.contains("增补") }

        val relationshipEdge = editorState.value.edges.first { it.relationshipText.isNotEmpty() }
        composeRule.onNodeWithTag(
            EditorTestTags.relationshipLabel(relationshipEdge.id.sessionValue),
        ).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextField)
            .performTextClearance()
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextField)
            .performTextInput("大图关系更新")
        composeRule.onNodeWithTag(EditorTestTags.EdgeTextSave).performClick()
        composeRule.runOnIdle {
            assertEquals(
                "大图关系更新",
                editorState.value.edges.first { it.id == relationshipEdge.id }.relationshipText,
            )
        }

        Log.i(
            PerformanceLogTag,
            "edit_scale=Supported|nodes=5000|edges=10000|node_drag_text_edge_save_ms=" +
                (SystemClock.elapsedRealtime() - startedAt) +
                "|pss_mib=" + formatMiB(Debug.getPss().toDouble() / 1024.0),
        )
    }

    @Test
    fun stressGraphOpensPansAndPinchesWithoutComposingFarContent() {
        assumeTrue(
            "Run explicitly with m9Stress=true",
            InstrumentationRegistry.getArguments().getString("m9Stress") == "true",
        )
        val fixture = M9LargeGraphFixtureFactory.create(M9GraphScale.Stress)
        val base = fixture.project.board.validatedEditorState().clearSelectionAndEditing()
        val nearby = base.nodes.first()
        val far = base.nodes.last()
        val positioned = base.copy(
            canvasTransform = CanvasTransform(
                offset = CanvasPoint(
                    x = 420.0 - nearby.topLeftWorld.x,
                    y = 520.0 - nearby.topLeftWorld.y,
                ),
                scale = 1.0,
            ),
        )
        val startedAt = SystemClock.elapsedRealtime()
        setEditorContent(positioned)
        composeRule.onNodeWithTag(EditorTestTags.node(nearby.id.sessionValue)).assertExists()
        composeRule.onNodeWithTag(EditorTestTags.node(far.id.sessionValue)).assertDoesNotExist()

        val canvas = composeRule.onNodeWithTag(EditorTestTags.CanvasInput)
        val transformBeforePan = editorState.value.canvasTransform
        canvas.performTouchInput {
            val blankFocus = Offset(220f, height * 0.5f)
            swipe(
                start = blankFocus,
                end = blankFocus + Offset(180f, 120f),
                durationMillis = 500,
            )
        }
        composeRule.waitForIdle()
        assertTrue(editorState.value.canvasTransform.offset != transformBeforePan.offset)

        val scaleBeforePinch = editorState.value.canvasTransform.scale
        canvas.performTouchInput {
            val focus = Offset(220f, height * 0.5f)
            pinch(
                start0 = focus - Offset(70f, 0f),
                end0 = focus - Offset(150f, 0f),
                start1 = focus + Offset(70f, 0f),
                end1 = focus + Offset(150f, 0f),
            )
        }
        composeRule.waitForIdle()
        assertTrue(editorState.value.canvasTransform.scale > scaleBeforePinch)
        composeRule.onNodeWithTag(EditorTestTags.node(far.id.sessionValue)).assertDoesNotExist()

        Log.i(
            PerformanceLogTag,
            "canvas_scale=Stress|nodes=10000|edges=20000|compose_pan_pinch_ms=" +
                (SystemClock.elapsedRealtime() - startedAt) +
                "|pss_mib=" + formatMiB(Debug.getPss().toDouble() / 1024.0),
        )
    }

    @Test
    fun textInputStaysDraftUntilEditingSessionEnds() {
        val initial = EditorState().createNodeAtScreen(CanvasPoint(120.0, 180.0), 900.0)
        setEditorContent(initial)
        val editor = composeRule.onNodeWithTag(EditorTestTags.textEditor(1L))

        editor.performTextInput("一次大图编辑草稿")
        editor.assertTextContains("一次大图编辑草稿")
        composeRule.runOnIdle {
            assertEquals("", editorState.value.nodes.single().text)
        }

        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
            click(Offset(width - 24f, height - 24f))
        }
        composeRule.waitUntil {
            editorState.value.nodes.single().text == "一次大图编辑草稿"
        }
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
}

private fun formatMiB(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

private const val PerformanceLogTag = "M9_PERF"
