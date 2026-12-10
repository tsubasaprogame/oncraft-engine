package org.oncraft.streaming

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamerLoadTest {

    @Test
    fun `load region is the square disk around the camera cell`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(baseConfig(load = 2), source)

        streamer.update(Vec2.ZERO, tick = 1)

        assertEquals(CellCoord(0, 0).disk(2).toSet(), source.requested.map { it.coord }.toSet())
        assertEquals(25, source.requested.size)
        assertEquals(25, streamer.stats().loading)
        assertEquals(25, streamer.stats().loadsLastTick)
    }

    @Test
    fun `loads are nearest first then lod then coordinate`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            baseConfig(load = 2, maxLoads = 5, maxResident = 100),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)

        assertEquals(
            listOf(
                CellCoord(0, 0),
                CellCoord(-1, -1),
                CellCoord(-1, 0),
                CellCoord(-1, 1),
                CellCoord(0, -1),
            ),
            source.requested.map { it.coord },
        )
    }

    @Test
    fun `load budget is enforced on every tick`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            baseConfig(load = 2, maxLoads = 3, maxResident = 100),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        assertEquals(3, source.requested.size)
        assertEquals(3, streamer.stats().loadsLastTick)

        streamer.update(Vec2.ZERO, tick = 2)
        assertEquals(6, source.requested.size)
        assertEquals(3, streamer.stats().loadsLastTick)

        streamer.update(Vec2.ZERO, tick = 3)
        assertEquals(9, source.requested.size)
        assertEquals(9, source.requested.map { it.coord }.toSet().size)
    }

    @Test
    fun `lod follows distance bands after completion`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            baseConfig(load = 2, maxLoads = 100, maxResident = 100),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)

        assertEquals(0, streamer.residentCell(CellCoord(0, 0))?.lod)
        assertEquals(1, streamer.residentCell(CellCoord(1, 0))?.lod)
        assertEquals(1, streamer.residentCell(CellCoord(-1, 1))?.lod)
        assertEquals(2, streamer.residentCell(CellCoord(2, 0))?.lod)
        assertEquals(2, streamer.residentCell(CellCoord(-2, -2))?.lod)
    }

    @Test
    fun `completion moves a cell from loading to resident`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(baseConfig(load = 0, retain = 0), source)

        streamer.update(Vec2.ZERO, tick = 1)
        assertEquals(listOf(CellCoord(0, 0)), source.pendingCoords())
        assertTrue(source.complete(CellCoord(0, 0)))

        streamer.update(Vec2.ZERO, tick = 2)

        assertEquals(listOf(CellCoord(0, 0)), streamer.residentCells().map { it.coord })
        assertEquals(0, streamer.stats().loading)
        assertEquals(1L, streamer.stats().completed)
        assertTrue(streamer.drainEvents().any { it is StreamingEvent.LoadCompleted })
    }

    @Test
    fun `visible cells are resident cells inside the load ring`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            baseConfig(load = 1, retain = 3, maxLoads = 100, maxResident = 100),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)

        assertEquals(
            CellCoord(0, 0).disk(1).toSet(),
            streamer.visibleCells().map { it.coord }.toSet(),
        )

        // A pinned cell outside the load ring remains resident but is not "visible".
        streamer.pin(CellCoord(2, 0))
        streamer.update(Vec2.ZERO, tick = 3)
        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 4)

        assertTrue(streamer.residentCell(CellCoord(2, 0)) != null)
        assertTrue(CellCoord(2, 0) !in streamer.visibleCells().map { it.coord })
    }

    @Test
    fun `max resident counts loading and resident cells`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            baseConfig(load = 2, maxLoads = 100, maxResident = 4),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        assertEquals(4, source.requested.size)
        assertEquals(4, streamer.stats().loading)

        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)
        assertEquals(4, streamer.stats().resident)
        assertEquals(4, source.requested.size)

        streamer.update(Vec2.ZERO, tick = 3)
        assertEquals(4, source.requested.size)
    }

    @Test
    fun `queries are sorted by coordinate`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(
            baseConfig(load = 2, maxLoads = 100, maxResident = 100),
            source,
        )

        streamer.update(Vec2.ZERO, tick = 1)
        source.completeAll()
        streamer.update(Vec2.ZERO, tick = 2)

        val resident = streamer.residentCells()
        assertEquals(resident.sortedBy { it.coord }, resident)
        assertTrue(streamer.loadingCells().isEmpty())
    }

    private fun baseConfig(
        load: Int,
        retain: Int = load + 2,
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
        lodDistanceBands = when {
            load <= 2 -> listOf(0, 1, 2)
            else -> (0..load).toList()
        },
        hysteresisCells = 1,
        predictionTicks = 0,
        retryLimit = 2,
    )
}
