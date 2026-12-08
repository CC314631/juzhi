package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint

@JvmInline
value class PlotNodeId(val sessionValue: Long) {
    init {
        require(sessionValue > 0L) { "Session node IDs must be positive." }
    }
}

data class PlotNode(
    val id: PlotNodeId,
    val topLeftWorld: CanvasPoint,
    val text: String = "",
    val widthWorld: Double,
) {
    init {
        require(topLeftWorld.isFinite) { "Node position must be finite." }
        require(widthWorld.isFinite() && widthWorld > 0.0) {
            "Node width must be finite and positive."
        }
    }
}
