package com.pulenge.plotcanvas.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearTextSubstitution
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.isShowingTextSubstitution
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setTextSubstitution
import androidx.compose.ui.semantics.showTextSubstitution
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.textSubstitution
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Shared only by currently composed readable bodies; no graph objects or persistent state. */
internal class NodeTextLayoutCache(
    maxEntries: Int = 64,
    maxTotalCharacters: Int = 64 * 1024,
    maxEntryCharacters: Int = 4096,
    maxTotalLayoutPixels: Long = 16L * 1024 * 1024,
) {
    private val entries = BoundedNodeTextLayoutCache<NodeTextLayoutKey, TextLayoutResult>(
        maxEntries = maxEntries,
        maxTotalCharacters = maxTotalCharacters,
        maxEntryCharacters = maxEntryCharacters,
        maxTotalLayoutPixels = maxTotalLayoutPixels,
        maxEntryLayoutPixels = minOf(maxTotalLayoutPixels, 4L * 1024 * 1024),
    )

    internal val size: Int get() = entries.size

    fun measure(
        text: String,
        style: TextStyle,
        constraints: Constraints,
        density: Density,
        layoutDirection: LayoutDirection,
        fontFamilyResolver: FontFamily.Resolver,
        textMeasurer: TextMeasurer,
    ): TextLayoutResult {
        val layoutStyle = style.copy(color = Color.Unspecified)
        val key = NodeTextLayoutKey(
            text, layoutStyle, constraints, density, density.density, density.fontScale,
            layoutDirection, fontFamilyResolver,
        )
        // Read in the measure phase as well as on cache hits: async font changes must remeasure.
        entries.get(key) { !it.multiParagraph.intrinsics.hasStaleResolvedFonts }?.let { return it }
        return textMeasurer.measure(
            text = text,
            style = layoutStyle,
            constraints = constraints,
            density = density,
            layoutDirection = layoutDirection,
            fontFamilyResolver = fontFamilyResolver,
        ).also { result ->
            result.multiParagraph.intrinsics.hasStaleResolvedFonts
            val paragraph = result.multiParagraph
            val pixels = (ceil(paragraph.width.toDouble()) * ceil(paragraph.height.toDouble()))
                .toLong()
            entries.put(key, result, text.length, pixels)
        }
    }
}

private data class NodeTextLayoutKey(
    val text: String,
    val style: TextStyle,
    val constraints: Constraints,
    val density: Density,
    val densityValue: Float,
    val fontScale: Float,
    val layoutDirection: LayoutDirection,
    val fontFamilyResolver: FontFamily.Resolver,
)

@Composable
internal fun CachedNodeText(
    text: String,
    color: Color,
    style: TextStyle,
    cache: NodeTextLayoutCache,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val fontFamilyResolver = LocalFontFamilyResolver.current
    // A second, count-only measurer cache must not retain layouts outside the weighted budget.
    val textMeasurer = rememberTextMeasurer(cacheSize = 0)
    var measuredLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var substitution by remember(text) { mutableStateOf<String?>(null) }
    var showingSubstitution by remember(text) { mutableStateOf(false) }
    val displayedText = substitution?.takeIf { showingSubstitution } ?: text

    Layout(
        content = {},
        modifier = modifier
            .semantics {
                this.text = AnnotatedString(text)
                substitution?.let {
                    textSubstitution = AnnotatedString(it)
                    isShowingTextSubstitution = showingSubstitution
                }
                getTextLayoutResult { results ->
                    measuredLayout?.let {
                        results.add(it)
                        true
                    } ?: false
                }
                setTextSubstitution {
                    substitution = it.text
                    true
                }
                showTextSubstitution {
                    if (substitution == null) {
                        false
                    } else {
                        showingSubstitution = it
                        true
                    }
                }
                clearTextSubstitution {
                    substitution = null
                    showingSubstitution = false
                    true
                }
            }
            .drawBehind {
                measuredLayout?.let { drawText(textLayoutResult = it, color = color) }
            },
    ) { _, constraints ->
        val result = cache.measure(
            text = displayedText,
            style = style,
            constraints = constraints,
            density = density,
            layoutDirection = layoutDirection,
            fontFamilyResolver = fontFamilyResolver,
            textMeasurer = textMeasurer,
        )
        measuredLayout = result
        layout(
            width = result.size.width,
            height = result.size.height,
            alignmentLines = mapOf(
                FirstBaseline to result.firstBaseline.roundToInt(),
                LastBaseline to result.lastBaseline.roundToInt(),
            ),
        ) {}
    }
}
