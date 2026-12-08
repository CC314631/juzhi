package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CanvasAppearanceInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var appearance: MutableState<CanvasAppearance>
    private lateinit var editorState: MutableState<EditorState>

    @Test
    fun fiveFixedControlsPreviewIndependentlyWithoutChangingCanvasTransform() {
        val transform = CanvasTransform(CanvasPoint(72.0, -35.0), 1.6)
        setContent(EditorState(canvasTransform = transform))

        val undoBounds = composeRule.onNodeWithTag(EditorTestTags.UndoButton).fetchSemanticsNode().boundsInRoot
        val redoBounds = composeRule.onNodeWithTag(EditorTestTags.RedoButton).fetchSemanticsNode().boundsInRoot
        val paperBounds = composeRule.onNodeWithTag(EditorTestTags.CanvasPaperButton).fetchSemanticsNode().boundsInRoot
        val gridBounds = composeRule.onNodeWithTag(EditorTestTags.CanvasGridButton).fetchSemanticsNode().boundsInRoot
        val axesBounds = composeRule.onNodeWithTag(EditorTestTags.CanvasAxesButton).fetchSemanticsNode().boundsInRoot
        assertTrue(undoBounds.left < redoBounds.left && redoBounds.left < paperBounds.left)
        assertTrue(paperBounds.left < gridBounds.left && gridBounds.left < axesBounds.left)

        composeRule.onNodeWithTag(EditorTestTags.CanvasPaperButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.CanvasPaperMenu, useUnmergedTree = true).assertExists()
        listOf(
            EditorTestTags.CanvasPaperWhite,
            EditorTestTags.CanvasPaperWarmWhite,
            EditorTestTags.CanvasPaperPaleGreen,
            EditorTestTags.CanvasPaperLightGray,
        ).forEach { tag ->
            composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertExists()
        }
        composeRule.onNodeWithTag(EditorTestTags.CanvasPaperWarmWhite, useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag(EditorTestTags.CanvasGridButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.CanvasAxesButton).performClick()
        composeRule.runOnIdle {
            assertEquals(CanvasPaperPreset.WarmWhite, appearance.value.paperPreset)
            assertTrue(appearance.value.showGrid)
            assertTrue(appearance.value.showAxes)
            assertEquals(transform, editorState.value.canvasTransform)
        }
    }

    private fun setContent(initialState: EditorState) {
        composeRule.setContent {
            PlotCanvasDemoTheme(dynamicColor = false) {
                val editorSession = remember { EditorSessionState(initialState) }
                appearance = remember { mutableStateOf(CanvasAppearance()) }
                editorState = editorSession.editorState
                InfiniteCanvasContent(
                    editorSession = editorSession,
                    canvasAppearance = appearance.value,
                    onCanvasAppearanceChanged = { appearance.value = it },
                )
            }
        }
        composeRule.waitForIdle()
    }
}
