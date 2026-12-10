package org.oncraft.streaming.ocpk

import org.oncraft.asset.pipeline.AssetPackReader
import org.oncraft.streaming.CellCoord
import org.oncraft.streaming.CellHandle
import org.oncraft.streaming.CellSource
import org.oncraft.streaming.CellSourceResult
import org.oncraft.streaming.LoadRequestId
import org.oncraft.streaming.ResidentCell
import java.io.Closeable
import java.nio.file.Path

/** Caller-driven budget for [OcpkCellSource.pollResults]. */
data class OcpkCellSourceConfig(
    /** Maximum payload reads performed by one `pollResults()` call. */
    val loadBudget: Int = 8,
) {
    init {
        require(loadBudget >= 1) { "loadBudget must be at least 1: $loadBudget" }
    }

    /** Alias spelling used by the `CellSource` contract wording. */
    val loadBudgetPerPoll: Int
        get() = loadBudget
}

/** A successfully decoded cell payload and the exact bytes it was decoded from. */
data class LoadedCell(
    val coord: CellCoord,
    val lod: Int,
    val payload: CellPayload,
    val payloadBytes: ByteArray,
)

/** Stable diagnostics for [OcpkCellSource]. */
data class OcpkCellSourceStats(
    val requested: Long = 0L,
    val completed: Long = 0L,
    val failed: Long = 0L,
    val cancelled: Long = 0L,
    val unloaded: Long = 0L,
    val ignoredUnloads: Long = 0L,
    val pending: Int = 0,
    val handles: Int = 0,
) {
    fun toText(): String = buildString {
        append("requested=").append(requested)
        append(" completed=").append(completed)
        append(" failed=").append(failed)
        append(" cancelled=").append(cancelled)
        append(" unloaded=").append(unloaded)
        append(" ignoredUnloads=").append(ignoredUnloads)
        append(" pending=").append(pending)
        append(" handles=").append(handles)
    }
}

/**
 * [CellSource] adapter that serves `CellPayload` v1 entries from an OCPK v1 pack.
 *
 * The source is entirely caller-driven and single-threaded: [requestLoad] only records a request,
 * [pollResults] reads at most `loadBudget` entries from the pack, and [cancel]/[unload] release
 * bookkeeping immediately. No worker thread, clock, RNG or filesystem polling is involved.
 *
 * Request ids and handle ids are monotonically increasing from `1`. A handle maps to the parsed
 * [CellPayload] and its exact payload bytes. A missing entry, an unreadable/malformed payload or a
 * payload whose coordinates/LOD disagree with the request produces [CellSourceResult.Failed] with
 * a short reason; it never throws out of [pollResults].
 *
 * After [cancel] the request is removed from the pending queue. The result path also re-checks the
 * active request map, so a stale/late result for a cancelled id would be ignored rather than
 * creating a handle. Closing the source closes the underlying reader when the source opened it and
 * drops pending requests plus decoded handles, so a closed-but-referenced source does not pin cell
 * payloads in memory.
 */
class OcpkCellSource private constructor(
    private val reader: AssetPackReader,
    val config: OcpkCellSourceConfig,
    private val ownsReader: Boolean,
) : CellSource, Closeable {

    private data class PendingRequest(
        val id: LoadRequestId,
        val coord: CellCoord,
        val lod: Int,
    )

    private val pending = ArrayDeque<PendingRequest>()
    private val active = LinkedHashMap<LoadRequestId, PendingRequest>()
    private val handles = LinkedHashMap<CellHandle, LoadedCell>()

    private var nextRequestId = 1L
    private var nextHandleId = 1L
    private var closed = false

    private var requestedCount = 0L
    private var completedCount = 0L
    private var failedCount = 0L
    private var cancelledCount = 0L
    private var unloadedCount = 0L
    private var ignoredUnloadCount = 0L

    /** Uses a caller-owned reader; closing this source leaves the reader open. */
    constructor(
        reader: AssetPackReader,
        config: OcpkCellSourceConfig = OcpkCellSourceConfig(),
    ) : this(reader, config, ownsReader = false)

    /** Opens [path] and owns the underlying reader. */
    constructor(
        path: Path,
        config: OcpkCellSourceConfig = OcpkCellSourceConfig(),
    ) : this(AssetPackReader.open(path), config, ownsReader = true)

    override fun requestLoad(coord: CellCoord, lod: Int): LoadRequestId {
        ensureOpen()
        require(lod >= 0) { "cell LOD must be non-negative: $lod" }
        val request = PendingRequest(LoadRequestId(nextRequestId), coord, lod)
        nextRequestId += 1L
        pending.addLast(request)
        active[request.id] = request
        requestedCount += 1L
        return request.id
    }

    override fun pollResults(): List<CellSourceResult> =
        pollResults(config.loadBudgetPerPoll)

    /**
     * Reads at most [loadBudget] pending requests. Cancelled queue entries are dropped without
     * reading anything or consuming the budget. Returning fewer than [loadBudget] results means the
     * pending queue is empty.
     */
    fun pollResults(loadBudget: Int): List<CellSourceResult> {
        ensureOpen()
        require(loadBudget >= 0) { "loadBudget must be non-negative: $loadBudget" }
        if (loadBudget == 0 || pending.isEmpty()) return emptyList()

        val results = ArrayList<CellSourceResult>(minOf(loadBudget, pending.size))
        var reads = 0
        while (reads < loadBudget && pending.isNotEmpty()) {
            val request = pending.removeFirst()
            if (active[request.id] !== request) continue
            active.remove(request.id)
            reads += 1

            val id = CellEntryId.format(request.coord, request.lod)
            val entry = reader.entry(id)
            if (entry == null) {
                failedCount += 1L
                results += CellSourceResult.Failed(request.id, "missing cell entry '$id'")
                continue
            }

            val bytes = try {
                reader.payload(entry)
            } catch (error: Exception) {
                // AssetPackException covers pack/format failures; a closed channel or other I/O
                // fault surfaces as a different RuntimeException/IOException. The adapter contract
                // says pollResults never throws, so every read failure becomes a diagnostic result.
                failedCount += 1L
                results += CellSourceResult.Failed(
                    request.id,
                    "unreadable cell payload '$id': ${safeMessage(error)}",
                )
                continue
            }

            val payload = try {
                CellPayloadJson.fromBytes(bytes)
            } catch (error: CellPackFormatException) {
                failedCount += 1L
                results += CellSourceResult.Failed(
                    request.id,
                    "malformed cell payload '$id': ${safeMessage(error)}",
                )
                continue
            }

            try {
                payload.requireMatches(request.coord, request.lod)
            } catch (error: CellPackFormatException) {
                failedCount += 1L
                results += CellSourceResult.Failed(
                    request.id,
                    "cell payload '$id' does not match the request: ${safeMessage(error)}",
                )
                continue
            }

            val handle = CellHandle(nextHandleId)
            nextHandleId += 1L
            handles[handle] = LoadedCell(
                coord = request.coord,
                lod = request.lod,
                payload = payload,
                payloadBytes = bytes,
            )
            completedCount += 1L
            results += CellSourceResult.Completed(request.id, handle)
        }
        return results
    }

    override fun cancel(requestId: LoadRequestId) {
        ensureOpen()
        val request = active.remove(requestId) ?: return
        pending.remove(request)
        cancelledCount += 1L
    }

    override fun unload(cell: ResidentCell) {
        if (handles.remove(cell.handle) != null) {
            unloadedCount += 1L
        } else {
            ignoredUnloadCount += 1L
        }
    }

    /** Parsed payload and bytes behind [handle], or `null` after unload. */
    fun cell(handle: CellHandle): LoadedCell? = handles[handle]

    /** Resident handles in ascending handle order. */
    fun loadedHandles(): List<CellHandle> = handles.keys.toList()

    /** Resident cells in `(coord, lod)` order for diagnostics. */
    fun loadedCells(): List<LoadedCell> =
        handles.values.sortedWith(compareBy<LoadedCell> { it.coord }.thenBy { it.lod })

    fun stats(): OcpkCellSourceStats = OcpkCellSourceStats(
        requested = requestedCount,
        completed = completedCount,
        failed = failedCount,
        cancelled = cancelledCount,
        unloaded = unloadedCount,
        ignoredUnloads = ignoredUnloadCount,
        pending = pending.size,
        handles = handles.size,
    )

    override fun close() {
        if (closed) return
        closed = true
        // Drop bookkeeping and decoded payloads even when the reader is caller-owned, so a closed
        // source does not keep every loaded cell reachable.
        pending.clear()
        active.clear()
        handles.clear()
        if (ownsReader) reader.close()
    }

    private fun ensureOpen() {
        check(!closed) { "OcpkCellSource is closed" }
    }

    private fun safeMessage(error: Throwable): String =
        error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName.orEmpty()

    companion object {
        /** Opens [path] and owns the returned reader. */
        fun open(
            path: Path,
            config: OcpkCellSourceConfig = OcpkCellSourceConfig(),
        ): OcpkCellSource = OcpkCellSource(AssetPackReader.open(path), config, ownsReader = true)

        /** Parses a pack from memory and owns the returned reader. */
        fun fromBytes(
            bytes: ByteArray,
            config: OcpkCellSourceConfig = OcpkCellSourceConfig(),
        ): OcpkCellSource = OcpkCellSource(
            AssetPackReader.fromBytes(bytes),
            config,
            ownsReader = true,
        )
    }
}
