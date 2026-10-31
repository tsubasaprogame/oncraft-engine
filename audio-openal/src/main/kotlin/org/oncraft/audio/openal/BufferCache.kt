package org.oncraft.audio.openal

/** Audio-thread-only mapping of decoded sound IDs to OpenAL buffers. */
class BufferCache {
    private data class Entry(
        val bufferId: Int,
        var references: Int = 0,
    )

    private val entries = LinkedHashMap<String, Entry>()

    fun put(soundId: String, bufferId: Int) {
        entries.putIfAbsent(soundId, Entry(bufferId))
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
