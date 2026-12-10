package org.oncraft.streaming

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamerUnloadTest {

    @Test
    fun `cells beyond the retain radius unload farthest first`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 1, retain = 2, maxUnloads = 100),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)
        assertEquals(9, streamer.stats().resident)

        streamer.update(Vec2(5.0, 0.0), tick = 3)

        assertEquals(
            listOf(
                CellCoord(-1, -1),
                CellCoord(-1, 0),
                CellCoord(-1, 1),
                CellCoord(0, -1),
                CellCoord(0, 0),
                CellCoord(0, 1),
                CellCoord(1, -1),
                CellCoord(1, 0),
                CellCoord(1, 1),
            ),
            source.unloaded.map { it.coord },
        )
        assertEquals(0, streamer.stats().resident)
        assertEquals(9, streamer.stats().loading)
    }

    @Test
    fun `cells inside the retain radius stay resident`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 0, retain = 2, maxUnloads = 100),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)
        assertEquals(CellCoord(0, 0), streamer.residentCells().single().coord)

        streamer.update(Vec2(1.0, 0.0), tick = 3)

        assertTrue(streamer.residentCell(CellCoord(0, 0)) != null)
        assertTrue(source.unloaded.isEmpty())
        assertEquals(listOf(CellCoord(1, 0)), streamer.loadingCells().map { it.coord })
    }

    @Test
    fun `unload budget is enforced per tick`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 1, retain = 1, maxUnloads = 2),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)
        assertEquals(9, streamer.stats().resident)

        streamer.update(Vec2(10.0, 0.0), tick = 3)
        assertEquals(2, source.unloaded.size)
        assertEquals(2, streamer.stats().unloadsLastTick)
        assertEquals(7, streamer.stats().resident)

        streamer.update(Vec2(10.0, 0.0), tick = 4)
        assertEquals(4, source.unloaded.size)
        assertEquals(5, streamer.stats().resident)

        streamer.update(Vec2(10.0, 0.0), tick = 5)
        assertEquals(6, source.unloaded.size)
        assertEquals(3, streamer.stats().resident)
    }

    @Test
    fun `pinned cells are never unloaded`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 1, retain = 1, maxUnloads = 100),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)

        assertTrue(streamer.pin(CellCoord(0, 0)))
        streamer.update(Vec2(10.0, 0.0), tick = 3)

        val pinned = streamer.residentCell(CellCoord(0, 0))
        assertTrue(pinned != null)
        assertTrue(pinned!!.pinned)
        assertTrue(CellCoord(0, 0) !in source.unloaded.map { it.coord })

        assertTrue(streamer.unpin(CellCoord(0, 0)))
        streamer.update(Vec2(10.0, 0.0), tick = 4)

        assertNull(streamer.residentCell(CellCoord(0, 0)))
        assertTrue(CellCoord(0, 0) in source.unloaded.map { it.coord })
    }

    @Test
    fun `pinned cells outside the load ring are loaded at lod zero`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 0, retain = 0, maxLoads = 100, maxUnloads = 100),
            source,
        )

        streamer.pin(CellCoord(4, -3))
        streamer.update(Vec2.ZERO, tick = 1)

        assertEquals(CellCoord(4, -3), source.lastRequestFor(CellCoord(4, -3))?.coord)
        assertEquals(0, source.lastRequestFor(CellCoord(4, -3))?.lod)
        assertTrue(CellCoord(0, 0) in source.requested.map { it.coord })
    }

    @Test
    fun `capacity never exceeds maxResident`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            config(load = 2, retain = 4, maxLoads = 100, maxUnloads = 100, maxResident = 5),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        assertEquals(5, streamer.stats().loading)

        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)
        assertEquals(5, streamer.stats().resident)
        assertEquals(0, streamer.stats().loading)

        streamer.update(Vec2.ZERO, tick = 3)
        assertEquals(5, streamer.stats().resident)
        assertEquals(5, source.requested.size)
    }

    private fun config(
        load: Int,
        retain: Int,
        maxLoads: Int = 100,
        maxUnloads: Int = 100,
        maxResident: Int = 100,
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
        retryLimit = 2,
    )
}
