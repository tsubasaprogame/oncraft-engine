package org.oncraft.streaming

/** Why an in-flight load request was cancelled. */
enum class CancelReason {
    /** The cell left the retain radius. */
    OUT_OF_RANGE,

    /** The target LOD changed while the request was loading. */
    LOD_CHANGED,
}

/** Why a resident cell was unloaded. */
enum class UnloadReason {
    /** The cell left the retain radius. */
    OUT_OF_RANGE,

    /** The resident budget was exceeded and the cell is not in the load ring. */
    CAPACITY,

    /** The cell was unloaded to reload at a new LOD. */
    LOD_CHANGED,
}

/**
 * Diagnostic event emitted by [WorldStreamer].
 *
 * [sequence] is strictly increasing per streamer starting at `1`; [tick] is the caller's
 * simulation tick, never a wall-clock value. Events are queued until [WorldStreamer.drainEvents].
 */
sealed class StreamingEvent {
    abstract val sequence: Long
    abstract val tick: Long

    data class LoadRequested(
        override val sequence: Long,
        override val tick: Long,
        val coord: CellCoord,
        val lod: Int,
        /** `0` for the first attempt, `1..` for retries. */
        val attempt: Int,
    ) : StreamingEvent()

    data class LoadCompleted(
        override val sequence: Long,
        override val tick: Long,
        val coord: CellCoord,
        val lod: Int,
    ) : StreamingEvent()

    data class LoadFailed(
        override val sequence: Long,
        override val tick: Long,
        val coord: CellCoord,
        val lod: Int,
        val attempt: Int,
        val reason: String,
        /** True when a [RetryScheduled] event follows. */
        val willRetry: Boolean,
    ) : StreamingEvent()

    data class RetryScheduled(
        override val sequence: Long,
        override val tick: Long,
        val coord: CellCoord,
        val lod: Int,
        /** Attempt number that the next [LoadRequested] will carry. */
        val nextAttempt: Int,
    ) : StreamingEvent()

    data class LoadCancelled(
        override val sequence: Long,
        override val tick: Long,
        val coord: CellCoord,
        val lod: Int,
        val reason: CancelReason,
    ) : StreamingEvent()

    data class Unloaded(
        override val sequence: Long,
        override val tick: Long,
        val coord: CellCoord,
        val lod: Int,
        val reason: UnloadReason,
    ) : StreamingEvent()

    data class LodChanged(
        override val sequence: Long,
        override val tick: Long,
        val coord: CellCoord,
        val from: Int,
        val to: Int,
    ) : StreamingEvent()

    data class Pinned(
        override val sequence: Long,
        override val tick: Long,
        val coord: CellCoord,
    ) : StreamingEvent()

    data class Unpinned(
        override val sequence: Long,
        override val tick: Long,
        val coord: CellCoord,
    ) : StreamingEvent()
}
