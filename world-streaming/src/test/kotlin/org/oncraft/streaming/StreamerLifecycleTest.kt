package org.oncraft.streaming

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamerLifecycleTest {

    @Test
    fun `failure retries up to the limit with stable attempts`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 0, retain = 0, maxLoads = 1, maxUnloads = 1, retryLimit = 2),
            source,
        )
        val centre = CellCoord(0, 0)

        streamer.update(Vec2.ZERO, tick = 1)
        assertEquals(0, source.lastRequestFor(centre)?.lod)
        streamer.drainEvents()

        source.fail(centre)
        streamer.update(Vec2.ZERO, tick = 2)
        var events = streamer.drainEvents()
        assertEquals(
            listOf(
                StreamingEvent.LoadFailed::class,
                StreamingEvent.RetryScheduled::class,
                StreamingEvent.LoadRequested::class,
            ),
            events.map { it::class },
        )
        assertEquals(1, (events[2] as StreamingEvent.LoadRequested).attempt)
        assertEquals(1, (events[1] as StreamingEvent.RetryScheduled).nextAttempt)

        source.fail(centre)
        streamer.update(Vec2.ZERO, tick = 3)
        events = streamer.drainEvents()
        assertEquals(2, (events[2] as StreamingEvent.LoadRequested).attempt)
        assertTrue((events[0] as StreamingEvent.LoadFailed).willRetry)

        source.fail(centre)
        streamer.update(Vec2.ZERO, tick = 4)
        events = streamer.drainEvents()
        assertEquals(listOf(StreamingEvent.LoadFailed::class), events.map { it::class })
        assertTrue(!(events[0] as StreamingEvent.LoadFailed).willRetry)
        assertEquals(0, streamer.stats().loading)
        assertEquals(3L, streamer.stats().failed)
        assertEquals(2L, streamer.stats().retried)

        // Terminal failure is not re-requested automatically.
        streamer.update(Vec2.ZERO, tick = 5)
        assertTrue(streamer.drainEvents().isEmpty())
        assertEquals(3, source.requested.size)

        // Explicit retry clears the terminal failure.
        assertTrue(streamer.retry(centre))
        streamer.update(Vec2.ZERO, tick = 6)
        assertEquals(4, source.requested.size)
        assertEquals(0, (streamer.drainEvents().single() as StreamingEvent.LoadRequested).attempt)
    }

    @Test
    fun `stale requests are cancelled when the camera leaves the retain radius`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 2, retain = 2, maxLoads = 100, maxUnloads = 100),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        assertEquals(25, streamer.stats().loading)
        val stale = source.requestFor(CellCoord(0, 0))!!

        streamer.update(Vec2(10.0, 0.0), tick = 2)

        assertEquals(25L, streamer.stats().cancelled)
        assertEquals(25, streamer.stats().loading)
        assertTrue(
            streamer.loadingCells().all {
                it.coord.chebyshevDistance(CellCoord(10, 0)) <= 2L
            },
        )
        assertTrue(streamer.loadingCells().none { it.requestId == stale.id })

        val cancelledEvents = streamer.drainEvents()
            .filterIsInstance<StreamingEvent.LoadCancelled>()
        assertEquals(25, cancelledEvents.size)
        assertTrue(cancelledEvents.all { it.reason == CancelReason.OUT_OF_RANGE })

        // A late result for a cancelled request is ignored and does not leak a resident.
        source.forceResult(CellSourceResult.Completed(stale.id, CellHandle(999)))
        streamer.update(Vec2(10.0, 0.0), tick = 3)
        assertEquals(0L, streamer.stats().completed)
        assertTrue(streamer.residentCell(CellCoord(0, 0)) == null)
    }

    @Test
    fun `lod upgrade unloads and reloads the resident cell`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 2, retain = 4, maxLoads = 100, maxUnloads = 100),
            source,
        )
        val cell = CellCoord(1, 0)

        streamer.update(Vec2.ZERO, tick = 1)
        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)
        assertEquals(1, streamer.residentCell(cell)?.lod)
        streamer.drainEvents()

        streamer.update(Vec2(1.0, 0.0), tick = 3)
        var events = streamer.drainEvents()
        assertTrue(events.any { it is StreamingEvent.LodChanged && it.coord == cell && it.from == 1 && it.to == 0 })
        assertTrue(
            events.any {
                it is StreamingEvent.Unloaded &&
                    it.coord == cell &&
                    it.reason == UnloadReason.LOD_CHANGED
            },
        )
        assertTrue(
            events.any {
                it is StreamingEvent.LoadRequested && it.coord == cell && it.lod == 0
            },
        )

        source.completeAll()
        streamer.update(Vec2(1.0, 0.0), tick = 4)
        assertEquals(0, streamer.residentCell(cell)?.lod)
        streamer.drainEvents()

        // One cell back: LOD 0 is held by hysteresis.
        streamer.update(Vec2.ZERO, tick = 5)
        events = streamer.drainEvents()
        assertTrue(events.none { it is StreamingEvent.LodChanged && it.coord == cell })
        assertEquals(0, streamer.residentCell(cell)?.lod)

        // Two cells back: LOD 0 finally downgrades to the coarse band.
        streamer.update(Vec2(-1.0, 0.0), tick = 6)
        events = streamer.drainEvents()
        assertTrue(
            events.any { it is StreamingEvent.LodChanged && it.coord == cell && it.to == 2 },
        )
    }

    @Test
    fun `loading request is cancelled and reissued when the target lod changes`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 1, retain = 3, maxLoads = 100, maxUnloads = 100),
            source,
        )
        val cell = CellCoord(1, 0)

        streamer.update(Vec2.ZERO, tick = 1)
        assertEquals(1, source.lastRequestFor(cell)?.lod)
        streamer.drainEvents()

        streamer.update(Vec2(1.0, 0.0), tick = 2)
        val events = streamer.drainEvents()

        assertTrue(
            events.any {
                it is StreamingEvent.LoadCancelled &&
                    it.coord == cell &&
                    it.reason == CancelReason.LOD_CHANGED
            },
        )
        assertEquals(0, source.lastRequestFor(cell)?.lod)
        // Requests inside the retain radius are allowed to finish; the reissued cell must still
        // be present exactly once and the loading set must match the adapter's active requests.
        assertEquals(source.pendingCoords().size, streamer.stats().loading)
        assertEquals(streamer.loadingCells().map { it.coord }.toSet().size, streamer.stats().loading)
        assertTrue(
            streamer.loadingCells().all {
                it.coord.chebyshevDistance(CellCoord(1, 0)) <= 3L
            },
        )
    }

    @Test
    fun `lod changes stay resident when the load budget cannot replace them`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            StreamingConfig(
                cellSizeMeters = 1.0,
                loadRadiusCells = 2,
                retainRadiusCells = 4,
                maxLoadsPerTick = 1,
                maxUnloadsPerTick = 100,
                maxResidentCells = 100,
                lodDistanceBands = listOf(0, 1, 2),
                hysteresisCells = 0,
                predictionTicks = 0,
                retryLimit = 2,
            ),
            source,
        )

        // One load per tick: drive the initial ring to completion before changing the camera.
        var tick = 1L
        streamer.update(Vec2.ZERO, tick = tick++)
        repeat(25) {
            source.completeAll()
            streamer.update(Vec2.ZERO, tick = tick++)
        }
        assertEquals(25, streamer.stats().resident)
        streamer.drainEvents()

        streamer.update(Vec2(1.0, 0.0), tick = tick)
        val events = streamer.drainEvents()

        // Exactly one LOD reload fits the one-load budget. The remaining changed residents must
        // stay in place instead of being unloaded and dropped for the rest of the tick.
        assertEquals(1, events.count { it is StreamingEvent.LodChanged })
        assertEquals(1, events.count { it is StreamingEvent.LoadRequested })
        assertEquals(25, streamer.stats().resident + streamer.stats().loading)
        assertEquals(1, streamer.stats().loadsLastTick)
        assertEquals(1, streamer.stats().unloadsLastTick)
    }

    @Test
    fun `event drain is fifo and clearing does not rewind sequence`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(config(load = 0, retain = 0), source)

        streamer.update(Vec2.ZERO, tick = 1)
        source.complete(CellCoord(0, 0))
        streamer.update(Vec2.ZERO, tick = 2)

        val first = streamer.drainEvents()
        assertEquals((1L..first.size.toLong()).toList(), first.map { it.sequence })
        assertTrue(streamer.drainEvents().isEmpty())

        streamer.update(Vec2(1.0, 0.0), tick = 3)
        val later = streamer.drainEvents()
        assertEquals(first.last().sequence + 1L, later.first().sequence)
    }

    private fun config(
        load: Int,
        retain: Int,
        maxLoads: Int = 100,
        maxUnloads: Int = 100,
        maxResident: Int = 100,
        retryLimit: Int = 2,
    ): StreamingConfig = StreamingConfig(
        cellSizeMeters = 1.0,
        loadRadiusCells = load,
        retainRadiusCells = retain,
        maxLoadsPerTick = maxLoads,
        maxUnloadsPerTick = maxUnloads,
        maxResidentCells = maxResident,
        lodDistanceBands = if (load <= 2) listOf(0, 1, 2) else (0..load).toList(),
        hysteresisCells = 1,
        predictionTicks = 0,
        retryLimit = retryLimit,
    )
}
