package com.pulenge.plotcanvas.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CanvasAppearanceTest {
    @Test
    fun paperPresetsHaveFixedStorageKeysAndArgbValues() {
        assertEquals(
            mapOf(
                CanvasPaperPreset.White to 0xFFFFFFFF.toInt(),
                CanvasPaperPreset.WarmWhite to 0xFFE6DEC9.toInt(),
                CanvasPaperPreset.PaleGreen to 0xFFD3E4D1.toInt(),
                CanvasPaperPreset.LightGray to 0xFFF3F4F6.toInt(),
            ),
            CanvasPaperPreset.entries.associateWith { it.argb },
        )
        CanvasPaperPreset.entries.forEach { preset ->
            assertEquals(preset, CanvasPaperPreset.fromStorageKey(preset.storageKey))
        }
    }

    @Test
    fun defaultAppearanceIsWhiteWithoutReferences() {
        val appearance = CanvasAppearance()
        assertEquals(CanvasPaperPreset.White, appearance.paperPreset)
        assertFalse(appearance.showGrid)
        assertFalse(appearance.showAxes)
        assertEquals(CanvasAppearance(), CanvasAppearance())
    }
}
