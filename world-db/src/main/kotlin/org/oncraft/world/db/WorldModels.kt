package org.oncraft.world.db

/**
 * Identity and descriptive metadata of one persistent pocket world.
 *
 * [createdTick] is a caller-owned simulation tick. This layer never synthesises a timestamp or
 * clock value. [metadataJson] is opaque caller-owned JSON; it is stored as text and is not parsed
 * here, so the caller chooses the schema and validation rules.
 */
data class PocketWorldMeta(
    val id: String,
    val name: String,
    val seed: Long,
    val createdTick: Long,
    val metadataJson: String = "{}",
)

/**
 * One streamed cell payload.
 *
 * The key is `(worldId, cellX, cellZ, lod)`, matching the 2D cell convention of
 * `:world-streaming` plus a non-negative LOD. Multiple LOD variants of the same coordinate may
 * coexist. [payload] is opaque binary data (for example encoded `CellPayload` JSON or a cooked
 * chunk); this layer does not decode it.
 */
class CellRecord(
    val worldId: String,
    val cellX: Long,
    val cellZ: Long,
    val lod: Int,
    payload: ByteArray,
    val updatedTick: Long,
) {
    /** Defensive copy: mutating the caller's array after `putCell` cannot change stored data. */
    val payload: ByteArray = payload.copyOf()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CellRecord) return false
        return worldId == other.worldId &&
            cellX == other.cellX &&
            cellZ == other.cellZ &&
            lod == other.lod &&
            updatedTick == other.updatedTick &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = worldId.hashCode()
        result = 31 * result + cellX.hashCode()
        result = 31 * result + cellZ.hashCode()
        result = 31 * result + lod
        result = 31 * result + updatedTick.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }

    override fun toString(): String =
        "CellRecord(worldId=$worldId, cellX=$cellX, cellZ=$cellZ, lod=$lod, " +
            "payload=${payload.size}B, updatedTick=$updatedTick)"
}

/**
 * One ECS entity snapshot entry.
 *
 * [componentsJson] is caller-owned serialized component data (for example an `:ecs-save` entity
 * payload). The exact index and generation are preserved so a later restore can keep literal
 * entity references. Ordering is `(entityIndex, generation)`.
 */
data class EntityRecord(
    val worldId: String,
    val entityIndex: Int,
    val generation: Int,
    val componentsJson: String,
)

/**
 * One versioned ECS snapshot payload at a caller-owned simulation tick.
 *
 * The key is `(worldId, tick)`; [format] identifies the payload contract (for example
 * `oncraft.ecs`) and [payload] is caller-owned text, normally the canonical versioned JSON produced
 * by `:ecs-save`. The world persistence layer never parses or rewrites [payload].
 *
 * Multiple snapshots for the same world coexist and are ordered by [tick]. Saving the same tick
 * again replaces the previous payload through [WorldDatabase.putSnapshot].
 */
data class WorldSnapshotRecord(
    val worldId: String,
    val tick: Long,
    val format: String,
    val payload: String,
)

/**
 * One entry in the caller-owned deterministic command log.
 *
 * Ordering is `(tick, sequence)`. [tick] and [sequence] are supplied by the caller; this layer does
 * not auto-increment sequence values or attach wall-clock times. [payload] is opaque binary data.
 */
class CommandRecord(
    val worldId: String,
    val tick: Long,
    val sequence: Long,
    payload: ByteArray,
) {
    /** Defensive copy: mutating the caller's array after `appendCommand` cannot change stored data. */
    val payload: ByteArray = payload.copyOf()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CommandRecord) return false
        return worldId == other.worldId &&
            tick == other.tick &&
            sequence == other.sequence &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = worldId.hashCode()
        result = 31 * result + tick.hashCode()
        result = 31 * result + sequence.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }

    override fun toString(): String =
        "CommandRecord(worldId=$worldId, tick=$tick, sequence=$sequence, payload=${payload.size}B)"
}
