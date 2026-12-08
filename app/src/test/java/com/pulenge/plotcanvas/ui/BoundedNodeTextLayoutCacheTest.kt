package com.pulenge.plotcanvas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class BoundedNodeTextLayoutCacheTest {
    @Test
    fun recentlyReadEntrySurvivesCountEviction() {
        val cache = cache(maxEntries = 2)
        val first = Any()
        cache.put("first", first, 2, 10L)
        cache.put("second", Any(), 2, 10L)
        assertSame(first, cache.get("first"))

        cache.put("third", Any(), 2, 10L)

        assertSame(first, cache.get("first"))
        assertNull(cache.get("second"))
        assertEquals(2, cache.size)
        assertEquals(4, cache.totalCharacters)
        assertEquals(20L, cache.totalLayoutPixels)
    }

    @Test
    fun totalCharacterAndPixelBudgetsEvictOldEntries() {
        val characters = cache(maxTotalCharacters = 7)
        characters.put("first", Any(), 4, 10L)
        characters.put("second", Any(), 4, 10L)
        assertNull(characters.get("first"))
        assertEquals(4, characters.totalCharacters)

        val pixels = cache(maxTotalLayoutPixels = 15L)
        pixels.put("first", Any(), 1, 10L)
        pixels.put("second", Any(), 1, 10L)
        assertNull(pixels.get("first"))
        assertEquals(10L, pixels.totalLayoutPixels)
    }

    @Test
    fun oversizedEntryIsNotRetainedAndDoesNotEvictOtherEntries() {
        val cache = cache(maxEntryCharacters = 4, maxEntryLayoutPixels = 20L)
        val original = Any()
        cache.put("normal", original, 4, 20L)
        cache.put("long", Any(), 5, 1L)
        cache.put("large", Any(), 1, 21L)
        cache.put("invalid", Any(), -1, -1L)

        assertEquals(1, cache.size)
        assertSame(original, cache.get("normal"))
        assertEquals(4, cache.totalCharacters)
        assertEquals(20L, cache.totalLayoutPixels)
    }

    @Test
    fun invalidResultIsDiscardedBeforeReuse() {
        val cache = cache()
        cache.put("stale-font", Any(), 4, 10L)

        assertNull(cache.get("stale-font") { false })

        assertEquals(0, cache.size)
        assertEquals(0, cache.totalCharacters)
        assertEquals(0L, cache.totalLayoutPixels)
    }

    @Test
    fun replacementUpdatesCostsAndOversizedReplacementDropsOldResult() {
        val cache = cache(maxEntryCharacters = 8)
        val replacement = Any()
        cache.put("body", Any(), 4, 10L)
        cache.put("body", replacement, 6, 20L)
        assertSame(replacement, cache.get("body"))
        assertEquals(6, cache.totalCharacters)
        assertEquals(20L, cache.totalLayoutPixels)

        cache.put("body", Any(), 9, 1L)
        assertNull(cache.get("body"))
        assertEquals(0, cache.size)
        assertEquals(0, cache.totalCharacters)
        assertEquals(0L, cache.totalLayoutPixels)
    }

    @Test
    fun pixelBudgetArithmeticDoesNotOverflow() {
        val cache = cache(
            maxTotalLayoutPixels = Long.MAX_VALUE,
            maxEntryLayoutPixels = Long.MAX_VALUE,
        )
        cache.put("first", Any(), 1, Long.MAX_VALUE - 1L)
        cache.put("second", Any(), 1, 2L)

        assertNull(cache.get("first"))
        assertEquals(2L, cache.totalLayoutPixels)
    }

    private fun cache(
        maxEntries: Int = 64,
        maxTotalCharacters: Int = 64 * 1024,
        maxEntryCharacters: Int = 4096,
        maxTotalLayoutPixels: Long = 16L * 1024 * 1024,
        maxEntryLayoutPixels: Long = maxTotalLayoutPixels,
    ) = BoundedNodeTextLayoutCache<String, Any>(
        maxEntries, maxTotalCharacters, maxEntryCharacters,
        maxTotalLayoutPixels, maxEntryLayoutPixels,
    )
}
