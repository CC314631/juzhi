package com.pulenge.plotcanvas.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.pulenge.plotcanvas.editor.ProjectEditorUiState
import com.pulenge.plotcanvas.editor.RecoveryUiState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.recovery.RecoveryCopyId
import com.pulenge.plotcanvas.recovery.RecoveryCopySummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ProjectRecoveryEntryTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun invalidProjectOffersRestoreAndExportForValidCopy() {
        val copy = RecoveryCopySummary(
            id = RecoveryCopyId("10-3-test.juzhi"),
            sourceProjectId = ProjectId("broken-project"),
            projectName = "可恢复项目",
            savedAtEpochMillis = 10L,
            revision = 3L,
        )
        var restored: RecoveryCopyId? = null
        var exported: RecoveryCopySummary? = null
        composeRule.setContent {
            MaterialTheme {
                ProjectEditorHost(
                    state = ProjectEditorUiState.Invalid("校验失败", RecoveryUiState(listOf(copy))),
                    onPublished = {},
                    onCanvasAppearanceChanged = { _, _ -> },
                    onRetry = {},
                    onRestoreRecovery = { restored = it },
                    onExportRecovery = { exported = it },
                )
            }
        }

        composeRule.onNodeWithTag(RecoveryCopyPanelTestTag).assertIsDisplayed()
        composeRule.onNodeWithTag(RecoveryRestoreTestTagPrefix + copy.id.value).performClick()
        composeRule.onNodeWithTag(RecoveryExportTestTagPrefix + copy.id.value).performClick()

        composeRule.runOnIdle {
            assertEquals(copy.id, restored)
            assertEquals(copy, exported)
        }
    }
}
