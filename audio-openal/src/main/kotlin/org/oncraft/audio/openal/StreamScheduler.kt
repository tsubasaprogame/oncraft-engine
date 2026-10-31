package org.oncraft.audio.openal

data class Scheduled<T>(
    val handleId: Long,
    val generation: Long,
    val value: T,
)

class StreamScheduler<T> {
    private data class Entry<T>(
        val generation: Long,
        val value: T,
        var paused: Boolean = false,
    )

    private val entries = LinkedHashMap<Long, Entry<T>>()
    private var cursor: Long? = null

    fun add(handleId: Long, generation: Long, value: T) {
        entries[handleId] = Entry(generation, value)
        if (cursor == null) cursor = handleId
    }

    fun pause(handleId: Long) {
        entries[handleId]?.paused = true
    }

    fun resume(handleId: Long) {
        entries[handleId]?.paused = false
    }

    fun remove(handleId: Long, generation: Long): T? {
        val entry = entries[handleId] ?: return null
        if (entry.generation != generation) return null
        entries.remove(handleId)
        if (cursor == handleId) cursor = null
        return entry.value
    }

    fun isCurrent(handleId: Long, generation: Long): Boolean =
        entries[handleId]?.generation == generation

    fun nextActive(): Scheduled<T>? {
        if (entries.isEmpty()) return null
        val ids = entries.keys.toList()
        val cursorIndex = cursor?.let(ids::indexOf)?.takeIf { it >= 0 } ?: 0
        repeat(ids.size) { offset ->
            val index = (cursorIndex + offset) % ids.size
            val handleId = ids[index]
            val entry = entries.getValue(handleId)
            if (!entry.paused) {
                cursor = ids[(index + 1) % ids.size]
                return Scheduled(handleId, entry.generation, entry.value)
            }
        }
        return null
    }
}
