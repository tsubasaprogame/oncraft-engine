package org.oncraft.world.pocket

/**
 * Stable identity of one pocket world.
 *
 * The id is caller-owned: this layer does not generate, normalise or hash it. It must be non-blank
 * and is used verbatim as the `pocket_worlds.id` primary key.
 */
@JvmInline
value class PocketWorldId(val value: String) {

    init {
        require(value.isNotBlank()) { "Pocket world id must not be blank" }
    }

    override fun toString(): String = value
}

/**
 * Descriptive metadata of one pocket world.
 *
 * [createdTick] and [seed] are caller-owned simulation values. [metadata] is an opaque key/value
 * bag serialized as canonical JSON with sorted keys; it is never interpreted by the repository.
 */
data class PocketWorldMeta(
    val id: PocketWorldId,
    val name: String,
    val seed: Long,
    val createdTick: Long,
    val metadata: Map<String, String> = emptyMap(),
) {

    init {
        require(name.isNotBlank()) { "Pocket world name must not be blank" }
        require(createdTick >= 0) { "createdTick must be non-negative: $createdTick" }
    }
}

/**
 * Reference to one stored versioned snapshot.
 *
 * [format] identifies the payload contract and [payload] is the exact stored text. The reference is
 * a detached value: it can be compared, logged and passed around without reopening the database.
 */
data class PocketWorldSnapshotRef(
    val worldId: PocketWorldId,
    val tick: Long,
    val format: String,
    val payload: String,
) {

    init {
        require(tick >= 0) { "Snapshot tick must be non-negative: $tick" }
        require(format.isNotBlank()) { "Snapshot format must not be blank" }
        require(payload.isNotBlank()) { "Snapshot payload must not be blank" }
    }

    /** Size of the stored UTF-8 payload in bytes. */
    val payloadSize: Int get() = payload.toByteArray(Charsets.UTF_8).size
}

/**
 * Read-only logical summary of one pocket world.
 *
 * [snapshotTicks] is ascending and duplicates cannot occur. [cellCount] and [commandCount] are row
 * counts, not byte sizes. [toText] is stable and suitable for logs, smoke tests and checksums.
 */
data class PocketWorldInfo(
    val id: PocketWorldId,
    val name: String,
    val seed: Long,
    val createdTick: Long,
    val snapshotTicks: List<Long>,
    val cellCount: Int,
    val commandCount: Int,
) {

    fun toText(): String = buildString {
        append("world=").append(id.value).append('\n')
        append("name=").append(name).append('\n')
        append("seed=").append(seed).append('\n')
        append("createdTick=").append(createdTick).append('\n')
        append("snapshots=").append(snapshotTicks.joinToString(",")).append('\n')
        append("cells=").append(cellCount).append('\n')
        append("commands=").append(commandCount)
    }
}
