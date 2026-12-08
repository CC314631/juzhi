package com.pulenge.plotcanvas.ui

import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.nodeWorldRect

/**
 * Rendering-only detail level. It never changes node or edge data and is intentionally absent from
 * persistence, exchange, thumbnails, and edit history.
 */
internal enum class CanvasSemanticZoom {
    Readable,
    Preview,
    Overview,
}

internal fun initialCanvasSemanticZoom(scale: Double): CanvasSemanticZoom = when {
    !scale.isFinite() -> CanvasSemanticZoom.Readable
    scale >= READABLE_SCALE -> CanvasSemanticZoom.Readable
    scale >= OVERVIEW_SCALE -> CanvasSemanticZoom.Preview
    else -> CanvasSemanticZoom.Overview
}

/**
 * Xiaomi device measurements established 1x as readable, 0.5x as preview territory, and 0.25x as
 * overview territory. Separate enter/exit thresholds provide hysteresis during continuous pinch.
 */
internal fun resolveCanvasSemanticZoom(
    scale: Double,
    current: CanvasSemanticZoom,
): CanvasSemanticZoom {
    if (!scale.isFinite()) return current
    return when (current) {
        CanvasSemanticZoom.Readable -> when {
            scale < OVERVIEW_ENTER_SCALE -> CanvasSemanticZoom.Overview
            scale < READABLE_EXIT_SCALE -> CanvasSemanticZoom.Preview
            else -> CanvasSemanticZoom.Readable
        }
        CanvasSemanticZoom.Preview -> when {
            scale >= READABLE_ENTER_SCALE -> CanvasSemanticZoom.Readable
            scale < OVERVIEW_ENTER_SCALE -> CanvasSemanticZoom.Overview
            else -> CanvasSemanticZoom.Preview
        }
        CanvasSemanticZoom.Overview -> when {
            scale >= READABLE_ENTER_SCALE -> CanvasSemanticZoom.Readable
            scale >= OVERVIEW_EXIT_SCALE -> CanvasSemanticZoom.Preview
            else -> CanvasSemanticZoom.Overview
        }
    }
}

internal fun nodeSemanticZoom(
    canvasZoom: CanvasSemanticZoom,
    isSelected: Boolean,
    isEditing: Boolean,
): CanvasSemanticZoom = if (isSelected || isEditing) {
    CanvasSemanticZoom.Readable
} else {
    canvasZoom
}

internal fun semanticNodeBounds(
    nodes: List<PlotNode>,
    fullBoundsWorld: Map<PlotNodeId, WorldRect>,
    canvasZoom: CanvasSemanticZoom,
    selectedNodeId: PlotNodeId?,
    editingNodeId: PlotNodeId?,
    previewHeightWorld: Double,
    overviewHeightWorld: Double,
): Map<PlotNodeId, WorldRect> {
    require(previewHeightWorld.isFinite() && previewHeightWorld > 0.0)
    require(overviewHeightWorld.isFinite() && overviewHeightWorld > 0.0)
    val result = LinkedHashMap<PlotNodeId, WorldRect>(nodes.size)
    nodes.forEach { node ->
        val detail = nodeSemanticZoom(
            canvasZoom = canvasZoom,
            isSelected = node.id == selectedNodeId,
            isEditing = node.id == editingNodeId,
        )
        val bounds = when (detail) {
            CanvasSemanticZoom.Readable -> fullBoundsWorld[node.id]
            CanvasSemanticZoom.Preview -> nodeWorldRect(node, previewHeightWorld)
            CanvasSemanticZoom.Overview -> nodeWorldRect(node, overviewHeightWorld)
        }
        if (bounds != null) result[node.id] = bounds
    }
    return result
}

internal fun nodeTextPreview(
    text: String,
    maximumCharacters: Int = DEFAULT_PREVIEW_CHARACTERS,
): String {
    require(maximumCharacters > 0)
    val firstContentLine = text.lineSequence()
        .map(String::trim)
        .firstOrNull(String::isNotEmpty)
        .orEmpty()
    if (firstContentLine.length <= maximumCharacters) return firstContentLine
    return firstContentLine.take(maximumCharacters).trimEnd() + "…"
}

internal const val READABLE_SCALE = 0.75
internal const val OVERVIEW_SCALE = 0.40
internal const val READABLE_EXIT_SCALE = 0.70
internal const val READABLE_ENTER_SCALE = 0.80
internal const val OVERVIEW_ENTER_SCALE = 0.35
internal const val OVERVIEW_EXIT_SCALE = 0.45
private const val DEFAULT_PREVIEW_CHARACTERS = 28
