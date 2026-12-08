package com.pulenge.plotcanvas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CachedNodeTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun chineseBodyMatchesMaterialTextWidthHeightWrappingAndBaselines() {
        val text = "剧情在此推进，包含中文换行以及 English words。\n第二段内容继续。".repeat(4)
        composeRule.setContent {
            PlotCanvasDemoTheme {
                Box(Modifier.width(180.dp)) {
                    Text(
                        text, style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.testTag("native"),
                    )
                    CachedNodeText(
                        text, Color.Black, MaterialTheme.typography.bodyLarge,
                        remember { NodeTextLayoutCache() }, Modifier.testTag("cached"),
                    )
                }
            }
        }

        val native = layout("native")
        val cached = layout("cached")
        assertEquals(native.size, cached.size)
        assertEquals(native.lineCount, cached.lineCount)
        assertEquals(native.firstBaseline, cached.firstBaseline, 0.01f)
        assertEquals(native.lastBaseline, cached.lastBaseline, 0.01f)
        for (line in 0 until native.lineCount) {
            assertEquals(native.getLineStart(line), cached.getLineStart(line))
            assertEquals(native.getLineEnd(line), cached.getLineEnd(line))
        }
        composeRule.onNodeWithTag("cached").assertTextEquals(text)
    }

    @Test
    fun shortBodyKeepsIntrinsicWidthAndReusesLayoutAfterLeavingComposition() {
        lateinit var showing: MutableState<Boolean>
        lateinit var color: MutableState<Color>
        composeRule.setContent {
            PlotCanvasDemoTheme {
                val cache = remember { NodeTextLayoutCache() }
                showing = remember { mutableStateOf(true) }
                color = remember { mutableStateOf(Color.Black) }
                Box(Modifier.width(240.dp)) {
                    if (showing.value) {
                        CachedNodeText(
                            "短文", color.value, MaterialTheme.typography.bodyLarge,
                            cache, Modifier.testTag("cached"),
                        )
                    }
                }
            }
        }
        val first = layout("cached")
        assertTrue(first.size.width < first.layoutInput.constraints.maxWidth)

        composeRule.runOnIdle { showing.value = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { showing.value = true }
        assertSame(first, layout("cached"))

        composeRule.runOnIdle { color.value = Color.Red }
        assertSame(first, layout("cached"))
    }

    @Test
    fun widthAndSystemFontScaleInvalidateCachedLayout() {
        lateinit var width: MutableState<Int>
        lateinit var fontScale: MutableState<Float>
        composeRule.setContent {
            PlotCanvasDemoTheme {
                width = remember { mutableStateOf(180) }
                fontScale = remember { mutableStateOf(1f) }
                val density = LocalDensity.current.density
                val cache = remember { NodeTextLayoutCache() }
                CompositionLocalProvider(LocalDensity provides Density(density, fontScale.value)) {
                    Box(Modifier.width(width.value.dp)) {
                        CachedNodeText(
                            "中文正文需要准确宽度和字号".repeat(10), Color.Black,
                            MaterialTheme.typography.bodyLarge, cache, Modifier.testTag("cached"),
                        )
                    }
                }
            }
        }
        val initial = layout("cached")
        composeRule.runOnIdle { width.value = 140 }
        val narrower = layout("cached")
        assertNotSame(initial, narrower)
        assertTrue(narrower.lineCount > initial.lineCount)

        composeRule.runOnIdle { fontScale.value = 1.25f }
        val larger = layout("cached")
        assertNotSame(narrower, larger)
        assertTrue(larger.firstBaseline > narrower.firstBaseline)
    }

    @Test
    fun cacheIncludesLayoutEnvironmentButNotDrawColor() {
        lateinit var verify: () -> Unit
        composeRule.setContent {
            PlotCanvasDemoTheme {
                val cache = remember { NodeTextLayoutCache() }
                val measurer = rememberTextMeasurer(cacheSize = 0)
                val density = LocalDensity.current
                val direction = LocalLayoutDirection.current
                val resolver = LocalFontFamilyResolver.current
                val context = LocalContext.current
                val style = MaterialTheme.typography.bodyLarge
                verify = {
                    fun measure(
                        text: String = "正文布局",
                        textStyle: TextStyle = style,
                        constraints: Constraints = Constraints(maxWidth = 300, maxHeight = 600),
                        textDensity: Density = density,
                        textDirection: LayoutDirection = direction,
                        useNewResolver: Boolean = false,
                    ) = cache.measure(
                        text, textStyle, constraints, textDensity, textDirection,
                        if (useNewResolver) createFontFamilyResolver(context) else resolver,
                        measurer,
                    )

                    val original = measure()
                    assertSame(original, measure())
                    assertSame(original, measure(textStyle = style.copy(color = Color.Red)))
                    assertNotSame(original, measure(text = "修改正文"))
                    assertNotSame(original, measure(textStyle = style.copy(fontSize = 18.sp)))
                    assertNotSame(original, measure(
                        constraints = Constraints(maxWidth = 301, maxHeight = 600),
                    ))
                    assertNotSame(original, measure(
                        constraints = Constraints(maxWidth = 300, maxHeight = 601),
                    ))
                    assertNotSame(original, measure(
                        textDensity = Density(density.density * 1.1f, density.fontScale),
                    ))
                    assertNotSame(original, measure(
                        textDensity = Density(density.density, density.fontScale * 1.1f),
                    ))
                    assertNotSame(original, measure(
                        textDirection = if (direction == LayoutDirection.Ltr) {
                            LayoutDirection.Rtl
                        } else {
                            LayoutDirection.Ltr
                        },
                    ))
                    assertNotSame(original, measure(useNewResolver = true))
                }
            }
        }
        composeRule.runOnIdle { verify() }
    }

    @Test
    fun translationSemanticsAreTransientAndOriginalTextRemainsAccessible() {
        composeRule.setContent {
            PlotCanvasDemoTheme {
                CachedNodeText(
                    "原始正文", Color.Black, MaterialTheme.typography.bodyLarge,
                    remember { NodeTextLayoutCache() }, Modifier.testTag("cached"),
                )
            }
        }
        val node = composeRule.onNodeWithTag("cached")
        node.performSemanticsAction(SemanticsActions.SetTextSubstitution) {
            assertTrue(it(AnnotatedString("Translated body")))
        }
        node.performSemanticsAction(SemanticsActions.ShowTextSubstitution) {
            assertTrue(it(true))
        }
        node.assertTextEquals("原始正文")
        assertEquals("Translated body", layout("cached").layoutInput.text.text)
        assertTrue(node.fetchSemanticsNode().config[SemanticsProperties.IsShowingTextSubstitution])

        node.performSemanticsAction(SemanticsActions.ClearTextSubstitution) { assertTrue(it()) }
        assertEquals("原始正文", layout("cached").layoutInput.text.text)
        node.assertTextEquals("原始正文")
    }

    @Test
    fun oversizedBodyIsCompleteButNotRetained() {
        val text = "完整正文\n".repeat(900)
        val cache = NodeTextLayoutCache()
        composeRule.setContent {
            PlotCanvasDemoTheme {
                Box(Modifier.width(180.dp)) {
                    CachedNodeText(
                        text, Color.Black, MaterialTheme.typography.bodyLarge,
                        cache, Modifier.testTag("cached"),
                    )
                }
            }
        }

        val result = layout("cached")
        assertEquals(text, result.layoutInput.text.text)
        assertEquals(Int.MAX_VALUE, result.layoutInput.maxLines)
        assertTrue(result.lineCount >= 900)
        composeRule.onNodeWithTag("cached").assertTextEquals(text)
        composeRule.runOnIdle { assertEquals(0, cache.size) }
    }

    private fun layout(tag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            assertTrue(it(results))
        }
        return results.single()
    }
}
