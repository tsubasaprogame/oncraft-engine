package org.oncraft.audio.openal

/** Audio-thread-only LRU mapping of decoded sound IDs to OpenAL buffers. */
class BufferCache(private val maxEntries: Int = 64) {
    private data class Entry(
        val bufferId: Int,
        var references: Int = 0,
    )

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    fun put(soundId: String, bufferId: Int): List<Int> {
        if (entries.containsKey(soundId)) return emptyList()
        entries[soundId] = Entry(bufferId)

        val evicted = mutableListOf<Int>()
        while (entries.size > maxEntries) {
            val oldestUnused = entries.entries.firstOrNull { (id, entry) ->
                id != soundId && entry.references == 0
            } ?: break
            entries.remove(oldestUnused.key)
            evicted += oldestUnused.value.bufferId
        }
        return evicted
    }

    fun bufferId(soundId: String): Int? = entries[soundId]?.bufferId

    fun retain(soundId: String) {
        entries[soundId]?.let { it.references++ }
    }

    fun release(soundId: String) {
        entries[soundId]?.let {
            if (it.references > 0) it.references--
        }
    }

    fun clearUnused(): List<Int> {
        val unused = entries.filterValues { it.references == 0 }
        unused.keys.forEach(entries::remove)
        return unused.values.map(Entry::bufferId)
    }

    fun clear(): List<Int> {
        val buffers = entries.values.map(Entry::bufferId)
        entries.clear()
        return buffers
    }
}
