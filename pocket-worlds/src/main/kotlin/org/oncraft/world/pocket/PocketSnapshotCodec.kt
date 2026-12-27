package org.oncraft.world.pocket

/**
 * Codec for one pocket-world snapshot payload.
 *
 * The repository stores [format] alongside the encoded payload and validates it on load.
 * Implementations must be deterministic for the same state.
 */
interface PocketSnapshotCodec<T : Any> {
    /** Stable payload format identifier stored in [WorldSnapshotRecord.format]. */
    val format: String

    /** Encodes [value] into a versioned payload string. */
    fun encode(value: T): String

    /** Decodes [payload] into a state value. */
    fun decode(payload: String): T
}
