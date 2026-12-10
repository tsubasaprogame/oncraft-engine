package org.oncraft.streaming

import java.util.TreeMap
import java.util.TreeSet

/**
 * Deterministic, content-agnostic coordinator for a streaming world.
 *
 * The streamer decides *which* cells should be resident and *when* to request or drop them. It does
 * not know what a cell contains. Files, packs (OCPK), terrain meshes, GPU uploads and networking
 * live behind [CellSource]; the caller owns threads and I/O.
 *
 * ### Model
 *
 * Each tick the streamer converts [cameraPosition] to a [CellCoord]. With
 * [StreamingConfig.predictionTicks] it also computes a predicted cell from
 * `cameraPosition + velocity * predictionTicks`. The desired load region is the union of the two
 * square rings of [StreamingConfig.loadRadiusCells] cells; the retain region is the union of the
 * two [StreamingConfig.retainRadiusCells] rings. This keeps the current area resident while
 * prefetching ahead.
 *
 * The LOD target is based on the distance to the *actual* camera cell, so prefetched cells start
 * coarser and are upgraded as the camera approaches. Pinned cells are always desired and are
 * loaded at LOD `0` if they are not resident yet.
 *
 * ### Budgets and ordering
 *
 * At most [StreamingConfig.maxLoadsPerTick] new requests and
 * [StreamingConfig.maxUnloadsPerTick] resident unloads are issued per update. Stale in-flight
 * requests are cancelled before the unload phase and do not consume the resident unload budget.
 * New loads are ordered by:
 *
 * 1. Chebyshev distance to the camera cell ascending (nearest first);
 * 2. target LOD ascending (finer first);
 * 3. [CellCoord] natural order ascending (stable tiebreak).
 *
 * Resident unloads beyond the retain radius are ordered farthest-first, then [CellCoord] ascending.
 * Capacity unloads use the same order. No load is issued beyond
 * [StreamingConfig.maxResidentCells] including in-flight requests.
 *
 * ### LOD changes
 *
 * A resident cell whose target LOD changes is reloaded. The streamer emits [StreamingEvent.LodChanged],
 * unloads the old resident (reason [UnloadReason.LOD_CHANGED]) and queues a new load at the new
 * LOD, subject to the normal unload/load budgets. If a budget is exhausted the change is deferred
 * to a later tick; the old resident stays in place. Pinned residents are not reloaded while
 * pinned, so a pin freezes the resident LOD.
 *
 * ### Failures and retries
 *
 * A failed load is retried up to [StreamingConfig.retryLimit] times with the same deterministic
 * priority. Each failure emits [StreamingEvent.LoadFailed]; retries emit
 * [StreamingEvent.RetryScheduled] and the next [StreamingEvent.LoadRequested] carries the attempt
 * number. After the limit the cell is not retried until it leaves the retain region or
 * [retry] is called explicitly. A load request that leaves the retain region is cancelled and
 * removed from both the loading set and the request map, so no stale request leaks.
 *
 * ### Determinism
 *
 * There is no wall clock, no RNG and no hidden thread. State lives in [TreeMap]/[TreeSet] keyed by
 * [CellCoord] or [LoadRequestId]; source results are sorted by cell before being applied. The same
 * source outputs and the same call sequence always produce identical residents, events and stats.
 * Drive the streamer from one simulation thread.
 */
class WorldStreamer(
    val config: StreamingConfig = StreamingConfig(),
    private val source: CellSource,
) {
    private val residents = TreeMap<CellCoord, MutableResident>()
    private val loading = TreeMap<CellCoord, MutableLoading>()
    private val requests = TreeMap<LoadRequestId, CellCoord>()
    private val pinned = TreeSet<CellCoord>()

    private val retries = TreeMap<CellCoord, MutableRetry>()
    private val terminalFailures = TreeSet<CellCoord>()

    private val eventLog = ArrayList<StreamingEvent>()
    private var sequence: Long = 0L

    private var currentTick: Long = 0L
    private var lastUpdateTick: Long = -1L
    private var lastVisibleRegion: Set<CellCoord> = emptySet()

    private var loadsLastTick: Int = 0
    private var unloadsLastTick: Int = 0

    private var requestedCount: Long = 0L
    private var completedCount: Long = 0L
    private var failedCount: Long = 0L
    private var cancelledCount: Long = 0L
    private var unloadedCount: Long = 0L
    private var retriedCount: Long = 0L

    /**
     * Advances streaming by one caller-driven tick.
     *
     * @param cameraPosition current world-plane position in meters
     * @param velocity world-plane velocity in meters per tick; used only for prediction
     * @param tick non-decreasing simulation tick, used for diagnostics and retry scheduling
     */
    fun update(cameraPosition: Vec2, velocity: Vec2 = Vec2.ZERO, tick: Long) {
        require(tick >= 0L) { "tick must be non-negative: $tick" }
        require(tick >= lastUpdateTick) {
            "tick must be non-decreasing: $tick < $lastUpdateTick"
        }
        lastUpdateTick = tick
        currentTick = tick
        loadsLastTick = 0
        unloadsLastTick = 0

        drainSourceResults()

        val cameraCell = config.cellOf(cameraPosition)
        val predictedCell = if (config.predictionTicks == 0) {
            cameraCell
        } else {
            config.cellOf(cameraPosition + velocity * config.predictionTicks.toDouble())
        }

        val loadRegion = unionDisks(cameraCell, predictedCell, config.loadRadiusCells)
        val retainRegion = unionDisks(cameraCell, predictedCell, config.retainRadiusCells)
        retainRegion.addAll(pinned)

        val desiredRegion = TreeSet<CellCoord>(loadRegion)
        desiredRegion.addAll(pinned)

        lastVisibleRegion = loadRegion

        pruneAuxiliaryState(retainRegion)
        cancelStaleRequests(desiredRegion, retainRegion, cameraCell)
        unloadOutsideRetain(retainRegion, cameraCell)
        unloadForCapacity(loadRegion, cameraCell)
        applyLodChanges(desiredRegion, cameraCell)
        issueLoads(desiredRegion, cameraCell)
    }

    /** Resident cells in [CellCoord] order. */
    fun residentCells(): List<ResidentCell> = residents.values.map { it.toPublic(it.coord in pinned) }

    /** Resident cell for [coord], or `null`. */
    fun residentCell(coord: CellCoord): ResidentCell? =
        residents[coord]?.toPublic(coord in pinned)

    /** In-flight loads in [CellCoord] order. */
    fun loadingCells(): List<LoadingCell> = loading.values.map { it.toPublic() }

    /**
     * Resident cells inside the most recent geometric load ring, in [CellCoord] order.
     *
     * Before the first [update] this is empty. Pinned cells outside the load ring are resident but
     * not "visible" by this definition.
     */
    fun visibleCells(): List<ResidentCell> = residents.values
        .filter { it.coord in lastVisibleRegion }
        .map { it.toPublic(it.coord in pinned) }

    /** All pinned coordinates in natural order. */
    fun pinnedCells(): List<CellCoord> = pinned.toList()

    fun isPinned(coord: CellCoord): Boolean = coord in pinned

    /**
     * Pins a cell against unloading.
     *
     * Pinned cells are always part of the desired set and are loaded at LOD `0` if they are not
     * resident. An already resident pinned cell keeps its current LOD until it is unpinned; pinning
     * never forces a reload. Returns `true` when the pin was new.
     */
    fun pin(coord: CellCoord): Boolean {
        if (!pinned.add(coord)) return false
        record { seq -> StreamingEvent.Pinned(seq, currentTick, coord) }
        return true
    }

    /** Removes a pin. Returns `true` when the cell was pinned. */
    fun unpin(coord: CellCoord): Boolean {
        if (!pinned.remove(coord)) return false
        record { seq -> StreamingEvent.Unpinned(seq, currentTick, coord) }
        return true
    }

    /**
     * Clears a retry or terminal failure for [coord], allowing one fresh attempt.
     * Returns `true` when a retry/failure record existed.
     */
    fun retry(coord: CellCoord): Boolean {
        val hadRetry = retries.remove(coord) != null
        val hadFailure = terminalFailures.remove(coord)
        return hadRetry || hadFailure
    }

    /** Stable diagnostics snapshot. */
    fun stats(): StreamingStats = StreamingStats(
        tick = currentTick,
        resident = residents.size,
        visible = visibleCells().size,
        loading = loading.size,
        pinned = pinned.size,
        requested = requestedCount,
        completed = completedCount,
        failed = failedCount,
        cancelled = cancelledCount,
        unloaded = unloadedCount,
        retried = retriedCount,
        loadsLastTick = loadsLastTick,
        unloadsLastTick = unloadsLastTick,
        maxLoadsPerTick = config.maxLoadsPerTick,
        maxUnloadsPerTick = config.maxUnloadsPerTick,
        maxResidentCells = config.maxResidentCells,
    )

    /** Returns queued events FIFO and clears the queue; [sequence] never rewinds. */
    fun drainEvents(): List<StreamingEvent> {
        if (eventLog.isEmpty()) return emptyList()
        val drained = eventLog.toList()
        eventLog.clear()
        return drained
    }

    // --- update phases -------------------------------------------------------------------

    private fun drainSourceResults() {
        val raw = source.pollResults()
        if (raw.isEmpty()) return

        val resolved = ArrayList<Pair<CellSourceResult, CellCoord>>(raw.size)
        for (result in raw) {
            val coord = requests[result.requestId] ?: continue
            resolved.add(result to coord)
        }
        resolved.sortWith(
            compareBy<Pair<CellSourceResult, CellCoord>> { it.second.x }
                .thenBy { it.second.z }
                .thenBy { it.first.requestId.value },
        )

        for ((result, coord) in resolved) {
            val entry = loading[coord] ?: continue
            if (entry.requestId != result.requestId) continue
            when (result) {
                is CellSourceResult.Completed -> {
                    loading.remove(coord)
                    requests.remove(result.requestId)
                    residents[coord] = MutableResident(coord, entry.lod, result.handle)
                    completedCount += 1L
                    record { seq ->
                        StreamingEvent.LoadCompleted(seq, currentTick, coord, entry.lod)
                    }
                }

                is CellSourceResult.Failed -> {
                    loading.remove(coord)
                    requests.remove(result.requestId)
                    failedCount += 1L
                    val canRetry = entry.attempt < config.retryLimit
                    record { seq ->
                        StreamingEvent.LoadFailed(
                            seq,
                            currentTick,
                            coord,
                            entry.lod,
                            entry.attempt,
                            result.reason,
                            canRetry,
                        )
                    }
                    if (canRetry) {
                        val nextAttempt = entry.attempt + 1
                        retries[coord] = MutableRetry(nextAttempt)
                        retriedCount += 1L
                        record { seq ->
                            StreamingEvent.RetryScheduled(
                                seq,
                                currentTick,
                                coord,
                                entry.lod,
                                nextAttempt,
                            )
                        }
                    } else {
                        terminalFailures.add(coord)
                    }
                }
            }
        }
    }

    private fun pruneAuxiliaryState(retainRegion: Set<CellCoord>) {
        val retryIterator = retries.keys.iterator()
        while (retryIterator.hasNext()) {
            if (retryIterator.next() !in retainRegion) retryIterator.remove()
        }
        terminalFailures.removeAll { it !in retainRegion }
    }

    private fun cancelStaleRequests(
        desiredRegion: Set<CellCoord>,
        retainRegion: Set<CellCoord>,
        cameraCell: CellCoord,
    ) {
        val stale = loading.values.filter { entry ->
            entry.coord !in retainRegion ||
                (entry.coord in desiredRegion &&
                    desiredLod(entry.coord, cameraCell) != entry.lod)
        }.sortedBy { it.coord }

        for (entry in stale) {
            val reason = if (entry.coord !in retainRegion) {
                CancelReason.OUT_OF_RANGE
            } else {
                CancelReason.LOD_CHANGED
            }
            source.cancel(entry.requestId)
            loading.remove(entry.coord)
            requests.remove(entry.requestId)
            cancelledCount += 1L
            record { seq ->
                StreamingEvent.LoadCancelled(seq, currentTick, entry.coord, entry.lod, reason)
            }
        }
    }

    private fun unloadOutsideRetain(retainRegion: Set<CellCoord>, cameraCell: CellCoord) {
        val candidates = residents.keys
            .filter { it !in retainRegion && it !in pinned }
            .sortedWith(farthestFirst(cameraCell))
        for (coord in candidates) {
            if (unloadsLastTick >= config.maxUnloadsPerTick) break
            unloadResident(coord, UnloadReason.OUT_OF_RANGE)
        }
    }

    private fun unloadForCapacity(loadRegion: Set<CellCoord>, cameraCell: CellCoord) {
        if (residents.size <= config.maxResidentCells) return

        // Snapshots the candidate set once; unloading only shrinks it, so recomputing the filter
        // and sort inside the loop would be redundant work.
        val candidates = residents.keys
            .filter { it !in loadRegion && it !in pinned }
            .sortedWith(farthestFirst(cameraCell))
        for (coord in candidates) {
            if (residents.size <= config.maxResidentCells) break
            if (unloadsLastTick >= config.maxUnloadsPerTick) break
            if (!unloadResident(coord, UnloadReason.CAPACITY)) break
        }
    }

    private fun applyLodChanges(desiredRegion: Set<CellCoord>, cameraCell: CellCoord) {
        val changes = ArrayList<LodChange>()
        // `residents` is a TreeMap keyed by CellCoord, so changes are already in natural order.
        for ((coord, resident) in residents) {
            if (coord in pinned) continue
            if (coord !in desiredRegion) continue
            val distance = coord.chebyshevDistance(cameraCell)
            val target = config.resolveLod(distance, resident.lod)
            if (target != resident.lod) {
                changes.add(LodChange(coord, resident.lod, target))
            }
        }

        for (change in changes) {
            if (unloadsLastTick >= config.maxUnloadsPerTick) break
            // A reload consumes both an unload and a load slot. Without a load slot the old
            // resident must stay in place, otherwise the cell silently disappears until a later
            // tick can request it again.
            if (loadsLastTick >= config.maxLoadsPerTick) break
            val resident = residents[change.coord] ?: continue
            if (resident.lod != change.from) continue
            record { seq ->
                StreamingEvent.LodChanged(
                    seq,
                    currentTick,
                    change.coord,
                    change.from,
                    change.to,
                )
            }
            if (!unloadResident(change.coord, UnloadReason.LOD_CHANGED)) continue
            issueLoad(change.coord, change.to, retries.remove(change.coord)?.attempt ?: 0)
        }
    }

    private fun issueLoads(desiredRegion: Set<CellCoord>, cameraCell: CellCoord) {
        val capacity = config.maxResidentCells - residents.size - loading.size
        val budget = minOf(config.maxLoadsPerTick - loadsLastTick, capacity)
        if (budget <= 0) return

        val candidates = ArrayList<LoadCandidate>()
        for (coord in desiredRegion) {
            if (coord in residents || coord in loading || coord in terminalFailures) continue
            val attempt = retries[coord]?.attempt ?: 0
            candidates.add(LoadCandidate(coord, desiredLod(coord, cameraCell), attempt))
        }
        candidates.sortWith(
            compareBy<LoadCandidate> { it.coord.chebyshevDistance(cameraCell) }
                .thenBy { it.lod }
                .thenBy { it.coord },
        )

        var issued = 0
        for (candidate in candidates) {
            if (issued >= budget) break
            issueLoad(candidate.coord, candidate.lod, candidate.attempt)
            issued += 1
        }
    }

    /** Issues one load request, updates the request/loading maps and records the event. */
    private fun issueLoad(coord: CellCoord, lod: Int, attempt: Int) {
        val requestId = source.requestLoad(coord, lod)
        require(!requests.containsKey(requestId)) {
            "CellSource returned a duplicate active LoadRequestId: $requestId"
        }
        requests[requestId] = coord
        loading[coord] = MutableLoading(
            coord = coord,
            lod = lod,
            requestId = requestId,
            attempt = attempt,
            requestedTick = currentTick,
        )
        retries.remove(coord)
        requestedCount += 1L
        loadsLastTick += 1
        record { seq ->
            StreamingEvent.LoadRequested(seq, currentTick, coord, lod, attempt)
        }
    }

    // --- helpers -------------------------------------------------------------------------

    private fun desiredLod(coord: CellCoord, cameraCell: CellCoord): Int {
        if (coord in pinned) return 0
        return config.lodForDistance(coord.chebyshevDistance(cameraCell))
    }

    private fun unloadResident(coord: CellCoord, reason: UnloadReason): Boolean {
        if (unloadsLastTick >= config.maxUnloadsPerTick) return false
        val resident = residents[coord] ?: return false
        if (coord in pinned) return false
        source.unload(resident.toPublic(pinned = false))
        residents.remove(coord)
        unloadsLastTick += 1
        unloadedCount += 1L
        record { seq ->
            StreamingEvent.Unloaded(seq, currentTick, coord, resident.lod, reason)
        }
        return true
    }

    private fun unionDisks(a: CellCoord, b: CellCoord, radius: Int): TreeSet<CellCoord> {
        val region = TreeSet<CellCoord>()
        region.addAll(a.disk(radius))
        if (b != a) region.addAll(b.disk(radius))
        return region
    }

    private fun farthestFirst(cameraCell: CellCoord): Comparator<CellCoord> =
        compareByDescending<CellCoord> { it.chebyshevDistance(cameraCell) }
            .thenBy { it }

    private fun record(build: (Long) -> StreamingEvent) {
        sequence += 1L
        eventLog.add(build(sequence))
    }

    private data class MutableResident(
        val coord: CellCoord,
        val lod: Int,
        val handle: CellHandle,
    ) {
        fun toPublic(pinned: Boolean): ResidentCell = ResidentCell(coord, lod, handle, pinned)
    }

    private data class MutableLoading(
        val coord: CellCoord,
        val lod: Int,
        val requestId: LoadRequestId,
        val attempt: Int,
        val requestedTick: Long,
    ) {
        fun toPublic(): LoadingCell = LoadingCell(coord, lod, requestId, attempt, requestedTick)
    }

    private data class MutableRetry(val attempt: Int)

    private data class LoadCandidate(val coord: CellCoord, val lod: Int, val attempt: Int)

    private data class LodChange(val coord: CellCoord, val from: Int, val to: Int)
}
