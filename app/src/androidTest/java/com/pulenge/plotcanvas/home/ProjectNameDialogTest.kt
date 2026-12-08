package com.pulenge.plotcanvas.home

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ProjectNameDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun openingDialogFocusesProjectNameAndCancelDoesNotConfirm() {
        var confirmed = 0
        composeRule.setContent {
            val dismisses = remember { mutableIntStateOf(0) }
            PlotCanvasDemoTheme {
                NameDialog(
                    title = "新建项目",
                    initial = "",
                    onDismiss = { dismisses.intValue++ },
                    onConfirm = { confirmed++ },
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ProjectNameFieldTestTag).assertIsFocused()
        composeRule.onNodeWithText("取消").performClick()

        composeRule.runOnIdle {
            assertEquals(0, confirmed)
        }
    }
}
