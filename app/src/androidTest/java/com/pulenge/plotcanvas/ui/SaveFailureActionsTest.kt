package com.pulenge.plotcanvas.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.CommandManager
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.ProjectEditorUiState
import com.pulenge.plotcanvas.editor.SaveFailureActionState
import com.pulenge.plotcanvas.persistence.PersistenceStatus
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Exercises an isolated editor host and callbacks; never opens the application's project database. */
class SaveFailureActionsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var loaded: MutableState<ProjectEditorUiState.Loaded>
    private lateinit var failureActions: MutableState<SaveFailureActionState>
    private var published: CommandManager? = null
    private val exported = mutableListOf<CommandManager>()
    private var exportOutcomeMessage: String? = null
    private var retryCount = 0
    private var discardCount = 0
    private var exitCount = 0

    @Test
    fun failedSaveOffersRetryExportAndExplicitDiscardWithoutLeavingEditor() {
        setContent()

        composeRule.onNodeWithTag(EditorTestTags.SaveFailurePanel).assertIsDisplayed()
        failureButtons.forEach { composeRule.onNodeWithTag(it).assertIsEnabled() }
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertExists()
        composeRule.runOnIdle {
            assertEquals(0, exitCount)
            assertEquals(0, discardCount)
            assertTrue(exported.isEmpty())
        }
    }

    @Test
    fun exportCommitsLatestInlineDraftExactlyOnceAndPreservesUndoRedoAndViewport() {
        val original = fixtureState("原始正文")
        setContent(original)
        val complete = "刚输入的完整中文正文\n包含第二行与结尾。"
        editNodeText(complete)
        composeRule.runOnIdle {
            assertEquals("原始正文", requireNotNull(published).editorState.nodes.single().text)
            assertTrue(requireNotNull(published).hasTextTransaction)
        }

        composeRule.onNodeWithTag(EditorTestTags.SaveFailureExport).performClick()

        composeRule.runOnIdle {
            val captured = exported.single()
            assertEquals(complete, captured.editorState.nodes.single().text)
            assertEquals(original.canvasTransform, captured.editorState.canvasTransform)
            assertFalse(captured.hasTextTransaction)
            assertFalse(captured.hasPointerTransaction)
            assertNull(captured.editorState.editingNodeId)
            assertEquals(1, captured.undoCount)
            assertEquals("原始正文", captured.undo().editorState.nodes.single().text)
            assertEquals(complete, captured.undo().redo().editorState.nodes.single().text)
            assertEquals(0, exitCount)
        }

        composeRule.onNodeWithTag(EditorTestTags.SaveFailureExport).performClick()
        composeRule.runOnIdle {
            assertEquals(2, exported.size)
            assertEquals(1, exported.last().undoCount)
            assertEquals(complete, exported.last().editorState.nodes.single().text)
        }
    }

    @Test
    fun exportingUnchangedEmptyBodyKeepsLegalEmptyNodeAndAddsNoHistory() {
        setContent(fixtureState(""))
        editNodeText("")

        composeRule.onNodeWithTag(EditorTestTags.SaveFailureExport).performClick()

        composeRule.runOnIdle {
            val captured = exported.single()
            assertEquals(1, captured.editorState.nodes.size)
            assertEquals("", captured.editorState.nodes.single().text)
            assertEquals(0, captured.undoCount)
            assertFalse(captured.hasTextTransaction)
            assertEquals(0, exitCount)
        }
    }

    @Test
    fun exportingBodyDeletedToEmptyPreservesNodeAndSingleTextHistory() {
        setContent(fixtureState("要清空的正文"))
        editNodeText("")

        composeRule.onNodeWithTag(EditorTestTags.SaveFailureExport).performClick()

        composeRule.runOnIdle {
            val captured = exported.single()
            assertEquals(1, captured.editorState.nodes.size)
            assertEquals("", captured.editorState.nodes.single().text)
            assertEquals(1, captured.undoCount)
            assertEquals("要清空的正文", captured.undo().editorState.nodes.single().text)
        }
    }

    @Test
    fun cancelledOrFailedExportKeepsCurrentGraphAndDisplaysMessageWithoutExit() {
        setContent()
        val latest = "另存取消或失败也必须保留当前正文"
        editNodeText(latest)

        listOf("已取消另存，当前画布仍保留。", "另存失败，请更换位置后重试。").forEach { message ->
            composeRule.runOnIdle { exportOutcomeMessage = message }
            composeRule.onNodeWithTag(EditorTestTags.SaveFailureExport).performClick()

            composeRule.onNodeWithText(message).assertIsDisplayed()
            composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertExists()
            failureButtons.forEach { composeRule.onNodeWithTag(it).assertIsEnabled() }
            composeRule.runOnIdle {
                assertEquals(latest, exported.last().editorState.nodes.single().text)
                assertEquals(latest, requireNotNull(published).editorState.nodes.single().text)
                assertEquals(1, requireNotNull(published).undoCount)
                assertEquals(0, discardCount)
                assertEquals(0, exitCount)
            }
        }
    }

    @Test
    fun discardRequiresConfirmationAndCancelLeavesGraphUntouched() {
        val original = fixtureState("保留的正文")
        setContent(original)

        composeRule.onNodeWithTag(EditorTestTags.SaveFailureDiscard).performClick()
        composeRule.onNodeWithTag(EditorTestTags.DiscardUnsavedDialog).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, discardCount) }
        composeRule.onNodeWithTag(EditorTestTags.CancelDiscardUnsaved).performClick()
        composeRule.onNodeWithTag(EditorTestTags.DiscardUnsavedDialog).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(0, discardCount)
            assertEquals(original.nodes, requireNotNull(published).editorState.nodes)
            assertEquals(0, exitCount)
        }

        composeRule.onNodeWithTag(EditorTestTags.SaveFailureDiscard).performClick()
        composeRule.onNodeWithTag(EditorTestTags.ConfirmDiscardUnsaved).performClick()

        composeRule.onNodeWithTag(EditorTestTags.DiscardUnsavedDialog).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(1, discardCount)
            assertEquals(0, retryCount)
            assertTrue(exported.isEmpty())
        }
    }

    @Test
    fun exportingAndDiscardingDisableActionsAndBlockCanvasAndSystemBack() {
        val original = fixtureState()
        setContent(original)

        listOf(
            SaveFailureActionState(exporting = true),
            SaveFailureActionState(discarding = true),
        ).forEach { busyState ->
            composeRule.runOnIdle { failureActions.value = busyState }
            failureButtons.forEach { composeRule.onNodeWithTag(it).assertIsNotEnabled() }
            composeRule.onNodeWithTag(EditorTestTags.CanvasInput).performTouchInput {
                swipe(Offset(width * 0.65f, height * 0.45f), Offset(width * 0.85f, height * 0.55f))
            }
            composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

            composeRule.runOnIdle {
                assertEquals(original.canvasTransform, requireNotNull(published).editorState.canvasTransform)
                assertEquals(original.nodes, requireNotNull(published).editorState.nodes)
                assertEquals(0, exitCount)
                assertEquals(0, retryCount)
                assertEquals(0, discardCount)
                assertTrue(exported.isEmpty())
            }
        }

        composeRule.runOnIdle { failureActions.value = SaveFailureActionState() }
        failureButtons.forEach { composeRule.onNodeWithTag(it).assertIsEnabled() }
    }

    @Test
    fun normallySavedGraphHasNoFailureActions() {
        setContent(status = PersistenceStatus.Saved)

        composeRule.onNodeWithTag(EditorTestTags.SaveFailurePanel).assertDoesNotExist()
        failureButtons.forEach { composeRule.onNodeWithTag(it).assertDoesNotExist() }
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertExists()
    }

    @Test
    fun retryCommitsCurrentTextButDoesNotDiscardExportOrExit() {
        setContent()
        val latest = "重试前尚在编辑的完整正文"
        editNodeText(latest)

        composeRule.onNodeWithTag(EditorTestTags.SaveFailureRetry).performClick()

        composeRule.runOnIdle {
            assertEquals(1, retryCount)
            assertEquals(latest, requireNotNull(published).editorState.nodes.single().text)
            assertEquals(1, requireNotNull(published).undoCount)
            assertFalse(requireNotNull(published).hasTextTransaction)
            assertEquals(0, discardCount)
            assertEquals(0, exitCount)
            assertTrue(exported.isEmpty())
        }
        composeRule.onNodeWithTag(EditorTestTags.SaveFailurePanel).assertExists()
    }

    private fun editNodeText(value: String) {
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).performTouchInput { doubleClick() }
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).performTextReplacement(value)
        composeRule.waitForIdle()
    }

    private fun setContent(
        initial: EditorState = fixtureState(),
        status: PersistenceStatus = PersistenceStatus.Failed(IllegalStateException("isolated test failure")),
    ) {
        loaded = mutableStateOf(
            ProjectEditorUiState.Loaded(BoardId("save-failure-test-board"), initial, CanvasAppearance(), status),
        )
        failureActions = mutableStateOf(SaveFailureActionState())
        composeRule.setContent {
            PlotCanvasDemoTheme(dynamicColor = false) {
                ProjectEditorHost(
                    state = loaded.value,
                    onPublished = { manager ->
                        published = manager
                        loaded.value = loaded.value.copy(editorState = manager.editorState)
                    },
                    onCanvasAppearanceChanged = { appearance, _ ->
                        loaded.value = loaded.value.copy(canvasAppearance = appearance)
                    },
                    onExitRequested = { exitCount++ },
                    onRetry = { retryCount++ },
                    failureActions = failureActions.value,
                    onExportCurrent = { manager ->
                        exported += manager
                        exportOutcomeMessage?.let { message ->
                            failureActions.value = SaveFailureActionState(message = message)
                        }
                    },
                    onDiscardUnsaved = { discardCount++ },
                    onClearFailureMessage = {
                        failureActions.value = failureActions.value.copy(message = null)
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun fixtureState(text: String = "原始正文"): EditorState = EditorState(
        nodes = listOf(PlotNode(PlotNodeId(1L), CanvasPoint(120.0, 300.0), text, 280.0)),
        canvasTransform = CanvasTransform(CanvasPoint(20.0, 10.0), 1.0),
        nextNodeIdValue = 2L,
    )

    private val failureButtons = listOf(
        EditorTestTags.SaveFailureRetry,
        EditorTestTags.SaveFailureExport,
        EditorTestTags.SaveFailureDiscard,
    )
}
