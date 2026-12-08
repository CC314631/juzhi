package com.pulenge.plotcanvas.ui

internal enum class NodeDragTarget { Node, Canvas }

internal class NodeDragIntent(
    private val startedSelected: Boolean,
    private val touchSlopPx: Float,
) {
    init {
        require(touchSlopPx.isFinite() && touchSlopPx >= 0f)
    }

    var target: NodeDragTarget? = null
        private set

    fun onMovement(distanceFromDownPx: Float): NodeDragTarget? {
        if (target == null && distanceFromDownPx.isFinite() && distanceFromDownPx > touchSlopPx) {
            target = if (startedSelected) NodeDragTarget.Node else NodeDragTarget.Canvas
        }
        return target
    }

    fun onLongPress(): Boolean {
        if (target != null) return false
        target = NodeDragTarget.Node
        return true
    }
}
