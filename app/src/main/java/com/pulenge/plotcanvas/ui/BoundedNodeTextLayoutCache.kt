package com.pulenge.plotcanvas.ui

/** UI-thread-only, discardable LRU. Costs describe retained text/layouts, not bitmap allocation. */
internal class BoundedNodeTextLayoutCache<K, V>(
    private val maxEntries: Int,
    private val maxTotalCharacters: Int,
    private val maxEntryCharacters: Int,
    private val maxTotalLayoutPixels: Long,
    private val maxEntryLayoutPixels: Long,
) {
    private data class Entry<V>(val value: V, val characters: Int, val layoutPixels: Long)

    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)
    val size: Int get() = entries.size
    var totalCharacters: Int = 0
        private set
    var totalLayoutPixels: Long = 0L
        private set

    init {
        require(maxEntries > 0)
        require(maxTotalCharacters > 0 && maxEntryCharacters > 0)
        require(maxTotalLayoutPixels > 0L && maxEntryLayoutPixels > 0L)
    }

    fun get(key: K, isValid: (V) -> Boolean = { true }): V? {
        val entry = entries[key] ?: return null
        if (isValid(entry.value)) return entry.value
        remove(key)
        return null
    }

    fun put(key: K, value: V, characters: Int, layoutPixels: Long) {
        remove(key)
        if (
            characters < 0 || characters > maxEntryCharacters ||
            characters > maxTotalCharacters || layoutPixels < 0L ||
            layoutPixels > maxEntryLayoutPixels || layoutPixels > maxTotalLayoutPixels
        ) return

        // Subtract before adding so even unusually large configured limits cannot overflow.
        while (
            entries.isNotEmpty() && (
                entries.size >= maxEntries ||
                    totalCharacters > maxTotalCharacters - characters ||
                    totalLayoutPixels > maxTotalLayoutPixels - layoutPixels
                )
        ) {
            remove(entries.keys.first())
        }
        entries[key] = Entry(value, characters, layoutPixels)
        totalCharacters += characters
        totalLayoutPixels += layoutPixels
    }

    private fun remove(key: K) {
        val entry = entries.remove(key) ?: return
        totalCharacters -= entry.characters
        totalLayoutPixels -= entry.layoutPixels
    }
}
