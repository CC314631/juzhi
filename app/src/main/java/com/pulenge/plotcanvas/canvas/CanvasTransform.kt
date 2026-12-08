package com.pulenge.plotcanvas.canvas

data class CanvasPoint(
    val x: Double,
    val y: Double,
) {
    val isFinite: Boolean
        get() = x.isFinite() && y.isFinite()

    operator fun plus(other: CanvasPoint): CanvasPoint =
        CanvasPoint(x = x + other.x, y = y + other.y)

    companion object {
        val Zero = CanvasPoint(x = 0.0, y = 0.0)
    }
}

/**
 * Maps stable world coordinates into Canvas-local screen pixels.
 *
 * The transform is `screen = world * scale + offset`. At scale 1.0, one world
 * unit is one screen pixel. Offset and gesture coordinates are screen pixels.
 */
data class CanvasTransform(
    val offset: CanvasPoint = CanvasPoint.Zero,
    val scale: Double = DEFAULT_SCALE,
) {
    init {
        require(offset.isFinite) { "Offset must be finite." }
        require(scale.isFinite() && scale in MIN_SCALE..MAX_SCALE) {
            "Scale must be finite and within $MIN_SCALE..$MAX_SCALE."
        }
    }

    fun worldToScreen(world: CanvasPoint): CanvasPoint = CanvasPoint(
        x = world.x * scale + offset.x,
        y = world.y * scale + offset.y,
    )

    fun screenToWorld(screen: CanvasPoint): CanvasPoint = CanvasPoint(
        x = (screen.x - offset.x) / scale,
        y = (screen.y - offset.y) / scale,
    )

    fun panBy(delta: CanvasPoint): CanvasTransform {
        if (!delta.isFinite) return this

        val newOffset = offset + delta
        return if (newOffset.isFinite) copy(offset = newOffset) else this
    }

    fun zoomAround(
        screenFocus: CanvasPoint,
        zoomFactor: Double,
    ): CanvasTransform = applyGesture(
        screenFocus = screenFocus,
        pan = CanvasPoint.Zero,
        zoomFactor = zoomFactor,
    )

    /**
     * Applies one gesture sample atomically.
     *
     * [screenFocus] is the centroid before this sample and [pan] moves that
     * centroid to its current screen position. Therefore the world point under
     * [screenFocus] is mapped to `screenFocus + pan` exactly once.
     */
    fun applyGesture(
        screenFocus: CanvasPoint,
        pan: CanvasPoint,
        zoomFactor: Double,
    ): CanvasTransform {
        if (!screenFocus.isFinite || !pan.isFinite) return this
        if (!zoomFactor.isFinite() || zoomFactor <= 0.0) return this

        val worldAtFocus = screenToWorld(screenFocus)
        val newScale = (scale * zoomFactor).coerceIn(MIN_SCALE, MAX_SCALE)
        val newOffset = CanvasPoint(
            x = screenFocus.x + pan.x - worldAtFocus.x * newScale,
            y = screenFocus.y + pan.y - worldAtFocus.y * newScale,
        )

        return if (newOffset.isFinite) {
            CanvasTransform(offset = newOffset, scale = newScale)
        } else {
            this
        }
    }

    companion object {
        const val DEFAULT_SCALE = 1.0
        const val MIN_SCALE = 0.25
        const val MAX_SCALE = 4.0
    }
}
