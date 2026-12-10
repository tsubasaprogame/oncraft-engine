package org.oncraft.streaming

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StreamerPredictionTest {

    @Test
    fun `prediction adds a target ring ahead of the camera`() {
        val staticSource = FakeCellSource()
        val static = WorldStreamer(config(predictionTicks = 0), staticSource)
        static.update(Vec2.ZERO, Vec2(10.0, 0.0), tick = 1)

        val predictedSource = FakeCellSource()
        val predicted = WorldStreamer(config(predictionTicks = 2), predictedSource)
        predicted.update(Vec2.ZERO, Vec2(10.0, 0.0), tick = 1)

        // 10 m/tick * 2 ticks = cell (2, 0) with 10 m cells; disk(2) reaches x = 3.
        assertTrue(CellCoord(3, 0) !in staticSource.requested.map { it.coord })
        assertTrue(CellCoord(3, 0) in predictedSource.requested.map { it.coord })
        assertTrue(CellCoord(2, 0) in predictedSource.requested.map { it.coord })

        // The current camera ring is still present in the union.
        assertTrue(CellCoord(0, 0) in predictedSource.requested.map { it.coord })
        assertTrue(CellCoord(-1, 0) in predictedSource.requested.map { it.coord })
    }

    @Test
    fun `prediction uses velocity per tick and can be disabled`() {
        val source = FakeCellSource()
        val streamer = WorldStreamer(config(predictionTicks = 2), source)
        streamer.update(Vec2.ZERO, Vec2(5.0, 0.0), tick = 1)

        // 5 m/tick * 2 ticks = 10 m = one cell; disk(1) around (1, 0) reaches x = 2.
        assertTrue(CellCoord(2, 0) in source.requested.map { it.coord })
        assertTrue(CellCoord(3, 0) !in source.requested.map { it.coord })

        val still = FakeCellSource()
        val noPrediction = WorldStreamer(config(predictionTicks = 0), still)
        noPrediction.update(Vec2.ZERO, Vec2(5.0, 0.0), tick = 1)
        assertTrue(CellCoord(2, 0) !in still.requested.map { it.coord })
    }

    @Test
    fun `invalid velocity and non monotonic ticks are rejected`() {
        assertFailsWith<IllegalArgumentException> { Vec2(Double.NaN, 0.0) }
        assertFailsWith<IllegalArgumentException> { Vec2(0.0, Double.POSITIVE_INFINITY) }

        val streamer = WorldStreamer(config(predictionTicks = 0), FakeCellSource())
        streamer.update(Vec2.ZERO, tick = 5)
        assertFailsWith<IllegalArgumentException> { streamer.update(Vec2.ZERO, tick = 4) }
        assertFailsWith<IllegalArgumentException> { streamer.update(Vec2.ZERO, tick = -1) }
    }

    @Test
    fun `prediction is deterministic`() {
        fun run(): List<CellCoord> {
            val source = FakeCellSource()
            val streamer = WorldStreamer(config(predictionTicks = 3), source)
            streamer.update(Vec2(2.0, -3.0), Vec2(10.0, 4.0), tick = 1)
            return source.requested.map { it.coord }
        }

        assertEquals(run(), run())
    }

    private fun config(predictionTicks: Int): StreamingConfig = StreamingConfig(
        cellSizeMeters = 10.0,
        loadRadiusCells = 1,
        retainRadiusCells = 3,
        maxLoadsPerTick = 100,
        maxUnloadsPerTick = 100,
        maxResidentCells = 100,
        lodDistanceBands = listOf(0, 1, 2),
        hysteresisCells = 0,
        predictionTicks = predictionTicks,
        retryLimit = 2,
    )
}
