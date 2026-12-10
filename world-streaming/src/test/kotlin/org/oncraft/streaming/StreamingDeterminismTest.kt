package org.oncraft.streaming

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamingDeterminismTest {

    @Test
    fun `identical call sequences produce identical state events and stats`() {
        val first = runScript()
        val second = runScript()

        assertEquals(first.resident, second.resident)
        assertEquals(first.events, second.events)
        assertEquals(first.stats, second.stats)
        assertEquals(first.stats.toText(), second.stats.toText())
    }

    @Test
    fun `events are strictly sequenced and drain is fifo`() {
        val run = runScript()

        assertEquals(
            (1L..run.events.size.toLong()).toList(),
            run.events.map { it.sequence },
        )
        assertTrue(run.events.first() is StreamingEvent.LoadRequested)
    }

    @Test
    fun `diagnostics lists are sorted deterministically`() {
        val run = runScript()

        assertEquals(run.resident.sortedBy { it.coord }, run.resident)
        assertEquals(run.loading.sortedBy { it.coord }, run.loading)
    }

    @Test
    fun `stats text is stable and contains budgets`() {
        val text = runScript().stats.toText()

        assertTrue(text.contains("resident="))
        assertTrue(text.contains("visible="))
        assertTrue(text.contains("loading="))
        assertTrue(text.contains("loadsLastTick="))
        assertTrue(text.contains("unloadsLastTick="))
        assertTrue(text.contains("maxResident="))
    }

    private fun runScript(): Run {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            StreamingConfig(
                cellSizeMeters = 10.0,
                loadRadiusCells = 2,
                retainRadiusCells = 4,
                maxLoadsPerTick = 8,
                maxUnloadsPerTick = 8,
                maxResidentCells = 128,
                lodDistanceBands = listOf(0, 1, 2),
                hysteresisCells = 1,
                predictionTicks = 2,
                retryLimit = 1,
            ),
            source,
        )

        streamer.update(Vec2.ZERO, Vec2(10.0, 0.0), tick = 1)
        source.completeAll()
        streamer.update(Vec2.ZERO, Vec2(10.0, 0.0), tick = 2)

        streamer.pin(CellCoord(0, 0))
        streamer.update(Vec2(10.0, 0.0), Vec2(10.0, 0.0), tick = 3)

        source.failAll("offline")
        streamer.update(Vec2(10.0, 0.0), Vec2(10.0, 0.0), tick = 4)

        source.completeAll()
        streamer.update(Vec2(10.0, 0.0), Vec2(10.0, 0.0), tick = 5)

        streamer.update(Vec2(500.0, 0.0), Vec2.ZERO, tick = 6)
        source.completeAll()
        streamer.update(Vec2(500.0, 0.0), Vec2.ZERO, tick = 7)

        streamer.unpin(CellCoord(0, 0))
        streamer.update(Vec2(500.0, 0.0), Vec2.ZERO, tick = 8)

        return Run(
            resident = streamer.residentCells(),
            loading = streamer.loadingCells(),
            events = streamer.drainEvents(),
            stats = streamer.stats(),
        )
    }

    private data class Run(
        val resident: List<ResidentCell>,
        val loading: List<LoadingCell>,
        val events: List<StreamingEvent>,
        val stats: StreamingStats,
    )
}
