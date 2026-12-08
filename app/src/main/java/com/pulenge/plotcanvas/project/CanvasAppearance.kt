package com.pulenge.plotcanvas.project

/** Persisted board appearance. [argb] is the single source for canvas and thumbnail paper. */
enum class CanvasPaperPreset(val storageKey: String, val argb: Int) {
    White("white", 0xFFFFFFFF.toInt()),
    WarmWhite("warm-white", 0xFFE6DEC9.toInt()),
    PaleGreen("pale-green", 0xFFD3E4D1.toInt()),
    LightGray("light-gray", 0xFFF3F4F6.toInt());

    companion object {
        fun fromStorageKey(value: String): CanvasPaperPreset =
            entries.firstOrNull { it.storageKey == value }
                ?: throw IllegalArgumentException("未知画布纸张预设。")
    }
}

data class CanvasAppearance(
    val paperPreset: CanvasPaperPreset = CanvasPaperPreset.White,
    val showGrid: Boolean = false,
    val showAxes: Boolean = false,
)
