package org.oncraft.audio.openal

enum class SourceKind {
    SHORT,
    LOOP,
    STREAM,
    MUSIC,
}

data class SourceLease(
    val key: Long,
    val sourceId: Int,
    val soundId: String,
    val kind: SourceKind,
    val order: Long,
)

sealed interface AcquireResult {
    data class Acquired(val lease: SourceLease, val evicted: SourceLease?) : AcquireResult
    data object Rejected : AcquireResult
}

class SourcePool(
    private val capacity: Int = 32,
    private val perShortIdLimit: Int = 6,
) {
    private val entries = LinkedHashMap<Long, SourceLease>()
    private var nextKey = 1L
    private var nextOrder = 1L

    init {
        require(capacity > 0)
        require(perShortIdLimit > 0)
    }

    fun acquire(soundId: String, kind: SourceKind, sourceId: Int): AcquireResult {
        var evicted: SourceLease? = null
        if (kind == SourceKind.SHORT) {
            val sameId = entries.values.filter { it.kind == SourceKind.SHORT && it.soundId == soundId }
            if (sameId.size >= perShortIdLimit) {
                evicted = sameId.minBy(SourceLease::order)
                entries.remove(evicted.key)
            }
        }
        if (entries.size >= capacity) {
            val oldestShort = entries.values.filter { it.kind == SourceKind.SHORT }.minByOrNull(SourceLease::order)
                ?: return AcquireResult.Rejected
            evicted = oldestShort
            entries.remove(oldestShort.key)
        }

        val lease = SourceLease(nextKey++, sourceId, soundId, kind, nextOrder++)
        entries[lease.key] = lease
        return AcquireResult.Acquired(lease, evicted)
    }

    fun release(key: Long) {
        entries.remove(key)
    }

    fun active(): List<SourceLease> = entries.values.toList()
}
