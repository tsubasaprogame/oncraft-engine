package org.oncraft.streaming

/** Caller-owned token identifying one in-flight load request. */
@JvmInline
value class LoadRequestId(val value: Long) : Comparable<LoadRequestId> {
    override fun compareTo(other: LoadRequestId): Int = value.compareTo(other.value)

    override fun toString(): String = "LoadRequestId($value)"
}

/**
 * Opaque adapter handle for a loaded cell.
 *
 * The streamer never interprets [value]; it only stores it in [ResidentCell] and returns it to the
 * adapter when the cell is unloaded. A file/GPU/OCPK adapter can use it as an index into its own
 * resource table or as a pack entry id.
 */
@JvmInline
value class CellHandle(val value: Long) {
    override fun toString(): String = "CellHandle($value)"
}

/** One result produced by [CellSource.pollResults]. */
sealed class CellSourceResult {
    abstract val requestId: LoadRequestId

    /** The cell was loaded successfully; [handle] is opaque to the streamer. */
    data class Completed(
        override val requestId: LoadRequestId,
        val handle: CellHandle,
    ) : CellSourceResult()

    /** The cell failed to load. [reason] is diagnostic and may be empty. */
    data class Failed(
        override val requestId: LoadRequestId,
        val reason: String = "",
    ) : CellSourceResult()
}

/** An immutable resident cell as exposed to callers and adapters. */
data class ResidentCell(
    val coord: CellCoord,
    val lod: Int,
    val handle: CellHandle,
    val pinned: Boolean,
) : Comparable<ResidentCell> {
    override fun compareTo(other: ResidentCell): Int = coord.compareTo(other.coord)
}

/** An immutable in-flight load request as exposed to diagnostics. */
data class LoadingCell(
    val coord: CellCoord,
    val lod: Int,
    val requestId: LoadRequestId,
    /** Number of retries already performed; `0` for the initial attempt. */
    val attempt: Int,
    /** Simulation tick at which this attempt was issued. */
    val requestedTick: Long,
)

/**
 * Adapter boundary between the deterministic coordinator and real content.
 *
 * The caller owns threads, files, GPU uploads, pack readers and networking. [WorldStreamer] calls
 * [requestLoad] synchronously to obtain a [LoadRequestId], polls [pollResults] once per
 * [WorldStreamer.update], and calls [cancel]/[unload] when the deterministic policy decides to
 * drop a request or a resident cell. Implementations must never call back into the streamer from
 * another thread.
 *
 * Contract:
 * * [requestLoad] must return a token that is unique among currently active requests.
 * * [pollResults] returns completed/failed requests in any order; the streamer sorts them by cell
 *   before applying them, so adapter order does not affect engine state.
 * * After [cancel] an implementation should not report a result for that request. A late result
 *   for an unknown request is ignored by the streamer; the adapter remains responsible for
 *   releasing any resource it created.
 * * [unload] must release the resource behind [ResidentCell.handle].
 */
interface CellSource {
    fun requestLoad(coord: CellCoord, lod: Int): LoadRequestId

    fun pollResults(): List<CellSourceResult>

    fun cancel(requestId: LoadRequestId)

    fun unload(cell: ResidentCell)
}
