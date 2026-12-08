package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint

@JvmInline
value class PlotEdgeId(val sessionValue: Long) {
    init {
        require(sessionValue > 0L) { "Session edge IDs must be positive." }
    }
}

data class PlotEdge(
    val id: PlotEdgeId,
    val sourceNodeId: PlotNodeId,
    val targetNodeId: PlotNodeId,
    val controlPoint: EdgeControlPoint? = null,
    val color: PlotEdgeColor = PlotEdgeColor.DefaultGray,
    val relationshipText: String = "",
    val detailNote: String = "",
    val noteAnchor: EdgeNoteAnchor? = null,
) {
    init {
        require(sourceNodeId != targetNodeId) { "Plot edges cannot be self-loops." }
        require(relationshipText == normalizeRelationshipText(relationshipText)) {
            "Relationship text must be stored in normalized single-line form."
        }
        require(detailNote.isEmpty() || detailNote.isNotBlank()) {
            "Blank detail notes must be stored as an empty string."
        }
        require((detailNote.isEmpty()) == (noteAnchor == null)) {
            "A detail note and its anchor must either both exist or both be absent."
        }
    }
}

data class EdgeControlPoint(val positionWorld: CanvasPoint) {
    init {
        require(positionWorld.isFinite) { "Edge control points must use finite world coordinates." }
    }
}

data class EdgeNoteAnchor(val progress: Double) {
    init {
        require(progress.isFinite() && progress in MIN_EDGE_NOTE_PROGRESS..MAX_EDGE_NOTE_PROGRESS) {
            "Edge note progress must be finite and within the supported path range."
        }
    }
}

fun normalizeRelationshipText(value: String): String {
    if (value.isEmpty()) return value
    val normalized = buildString(value.length) {
        var inLineBreak = false
        value.forEach { character ->
            if (character == '\r' || character == '\n') {
                if (!inLineBreak) append(' ')
                inLineBreak = true
            } else {
                append(character)
                inLineBreak = false
            }
        }
    }
    return normalized.trim()
}

fun normalizeDetailNote(value: String): String = if (value.isBlank()) "" else value

fun coerceEdgeNoteProgress(progress: Double): Double? = progress
    .takeIf(Double::isFinite)
    ?.coerceIn(MIN_EDGE_NOTE_PROGRESS, MAX_EDGE_NOTE_PROGRESS)

enum class PlotEdgeColor {
    DefaultGray,
    Red,
    Orange,
    Green,
    Blue,
    Purple,
}

const val MIN_EDGE_NOTE_PROGRESS = 0.08
const val MAX_EDGE_NOTE_PROGRESS = 0.92
const val DEFAULT_EDGE_NOTE_PROGRESS = 0.68
