package org.oncraft.streaming

/**
 * Deterministic in-memory [CellSource] used by tests.
 *
 * Requests are numbered sequentially, results are queued explicitly and no thread is created.
 */
class FakeCellSource : CellSource {
    data class Request(val id: LoadRequestId, val coord: CellCoord, val lod: Int)

    private var nextRequest = 1L
    private var nextHandle = 1L
    private val active = LinkedHashMap<LoadRequestId, Request>()
    private val results = ArrayList<CellSourceResult>()

    val requested = ArrayList<Request>()
    val cancelled = ArrayList<LoadRequestId>()
    val unloaded = ArrayList<ResidentCell>()

    override fun requestLoad(coord: CellCoord, lod: Int): LoadRequestId {
        val request = Request(LoadRequestId(nextRequest), coord, lod)
        nextRequest += 1L
        active[request.id] = request
        requested += request
        return request.id
    }

    override fun pollResults(): List<CellSourceResult> {
        if (results.isEmpty()) return emptyList()
        val drained = results.toList()
        results.clear()
        return drained
    }

    override fun cancel(requestId: LoadRequestId) {
        cancelled += requestId
        active.remove(requestId)
    }

    override fun unload(cell: ResidentCell) {
        unloaded += cell
    }

    fun complete(coord: CellCoord): Boolean {
        val request = active.values.firstOrNull { it.coord == coord } ?: return false
        active.remove(request.id)
        results += CellSourceResult.Completed(request.id, CellHandle(nextHandle))
        nextHandle += 1L
        return true
    }

    fun fail(coord: CellCoord, reason: String = "boom"): Boolean {
        val request = active.values.firstOrNull { it.coord == coord } ?: return false
        active.remove(request.id)
        results += CellSourceResult.Failed(request.id, reason)
        return true
    }

    fun completeAll() {
        for (request in active.values.toList()) {
            results += CellSourceResult.Completed(request.id, CellHandle(nextHandle))
            nextHandle += 1L
        }
        active.clear()
    }

    fun failAll(reason: String = "boom") {
        for (request in active.values.toList()) {
            results += CellSourceResult.Failed(request.id, reason)
        }
        active.clear()
    }

    /** Injects an arbitrary result, e.g. a late completion after cancellation. */
    fun forceResult(result: CellSourceResult) {
        results += result
    }

    fun pendingCoords(): List<CellCoord> = active.values.map { it.coord }.sorted()

    fun requestFor(coord: CellCoord): Request? =
        active.values.firstOrNull { it.coord == coord }

    fun lastRequestFor(coord: CellCoord): Request? =
        requested.lastOrNull { it.coord == coord }
}
