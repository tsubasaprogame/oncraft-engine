package org.oncraft.net.prediction

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PredictionConfigTest {

    @Test
    fun `defaults are valid`() {
        val config = PredictionConfig()
        assertEquals(120, config.historyTicks)
        assertEquals(120, config.maxReplayTicks)
        assertEquals(0.0, config.correctionSmoothing)
    }

    @Test
    fun `history bounds are validated`() {
        assertFailsWith<IllegalArgumentException> { PredictionConfig(historyTicks = 0) }
        assertFailsWith<IllegalArgumentException> {
            PredictionConfig(historyTicks = PredictionConfig.MAX_HISTORY_TICKS + 1)
        }
        assertFailsWith<IllegalArgumentException> { PredictionConfig(maxReplayTicks = -1) }
        assertFailsWith<IllegalArgumentException> {
            PredictionConfig(maxReplayTicks = PredictionConfig.MAX_REPLAY_TICKS + 1)
        }
    }

    @Test
    fun `smoothing is a finite ratio below one`() {
        assertFailsWith<IllegalArgumentException> { PredictionConfig(correctionSmoothing = -0.1) }
        assertFailsWith<IllegalArgumentException> { PredictionConfig(correctionSmoothing = 1.0) }
        assertFailsWith<IllegalArgumentException> {
            PredictionConfig(correctionSmoothing = Double.NaN)
        }
        assertFailsWith<IllegalArgumentException> {
            PredictionConfig(correctionSmoothing = Double.POSITIVE_INFINITY)
        }
        assertEquals(0.5, PredictionConfig(correctionSmoothing = 0.5).correctionSmoothing)
    }

    @Test
    fun `zero replay is allowed and means resync only`() {
        assertEquals(0, PredictionConfig(maxReplayTicks = 0).maxReplayTicks)
    }

    @Test
    fun `engine validates player id and step`() {
        assertFailsWith<IllegalArgumentException> { PredictionEngine("bad id") }
        assertFailsWith<IllegalArgumentException> { PredictionEngine("player-1", stepSeconds = 0.0) }
        assertFailsWith<IllegalArgumentException> {
            PredictionEngine("player-1", stepSeconds = Double.NaN)
        }
    }
}
