package org.oncraft.streaming

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StreamingConfigTest {

    @Test
    fun `default configuration is valid`() {
        val config = StreamingConfig()
        assertEquals(0, config.lodForDistance(0))
        assertEquals(1, config.lodForDistance(1))
        assertEquals(2, config.lodForDistance(2))
    }

    @Test
    fun `lod bands map distances to increasing levels`() {
        val config = StreamingConfig(
            loadRadiusCells = 3,
            retainRadiusCells = 5,
            lodDistanceBands = listOf(0, 1, 3),
        )

        assertEquals(0, config.lodForDistance(0))
        assertEquals(1, config.lodForDistance(1))
        assertEquals(2, config.lodForDistance(2))
        assertEquals(2, config.lodForDistance(3))
    }

    @Test
    fun `hysteresis delays downgrades but never upgrades`() {
        val config = StreamingConfig(
            loadRadiusCells = 3,
            retainRadiusCells = 5,
            lodDistanceBands = listOf(0, 1, 3),
            hysteresisCells = 1,
        )

        // New cells use the exact band.
        assertEquals(1, config.resolveLod(1, null))

        // Finer bands apply immediately.
        assertEquals(0, config.resolveLod(0, 2))

        // LOD 0 may linger at distance 1, but not at distance 2.
        assertEquals(0, config.resolveLod(1, 0))
        assertEquals(2, config.resolveLod(2, 0))

        // LOD 1 may linger at distance 2, but not at distance 3.
        assertEquals(1, config.resolveLod(2, 1))
        assertEquals(2, config.resolveLod(3, 1))
    }

    @Test
    fun `zero hysteresis matches the exact bands`() {
        val config = StreamingConfig(
            loadRadiusCells = 2,
            retainRadiusCells = 4,
            lodDistanceBands = listOf(0, 1, 2),
            hysteresisCells = 0,
        )

        assertEquals(1, config.resolveLod(1, 0))
        assertEquals(2, config.resolveLod(2, 1))
    }

    @Test
    fun `invalid radii are rejected`() {
        assertInvalid { StreamingConfig(loadRadiusCells = -1) }
        assertInvalid { StreamingConfig(loadRadiusCells = 3, retainRadiusCells = 2) }
    }

    @Test
    fun `invalid budgets are rejected`() {
        assertInvalid { StreamingConfig(maxLoadsPerTick = -1) }
        assertInvalid { StreamingConfig(maxUnloadsPerTick = -1) }
        assertInvalid { StreamingConfig(maxResidentCells = 0) }
        assertInvalid { StreamingConfig(hysteresisCells = -1) }
        assertInvalid { StreamingConfig(predictionTicks = -1) }
        assertInvalid { StreamingConfig(retryLimit = -1) }
    }

    @Test
    fun `invalid cell size is rejected`() {
        assertInvalid { StreamingConfig(cellSizeMeters = 0.0) }
        assertInvalid { StreamingConfig(cellSizeMeters = -1.0) }
        assertInvalid { StreamingConfig(cellSizeMeters = Double.NaN) }
        assertInvalid { StreamingConfig(cellSizeMeters = Double.POSITIVE_INFINITY) }
    }

    @Test
    fun `invalid lod bands are rejected`() {
        assertInvalid { StreamingConfig(lodDistanceBands = emptyList()) }
        assertInvalid { StreamingConfig(lodDistanceBands = listOf(-1, 0, 1)) }
        assertInvalid { StreamingConfig(lodDistanceBands = listOf(0, 2, 1)) }
        assertInvalid { StreamingConfig(lodDistanceBands = listOf(0, 1, 1)) }
        assertInvalid {
            StreamingConfig(loadRadiusCells = 3, lodDistanceBands = listOf(0, 1, 2))
        }
    }

    @Test
    fun `lod distance must be non-negative`() {
        val config = StreamingConfig()
        assertFailsWith<IllegalArgumentException> { config.lodForDistance(-1) }
        assertFailsWith<IllegalArgumentException> { config.resolveLod(-1, null) }
    }

    private fun assertInvalid(build: () -> StreamingConfig) {
        assertFailsWith<IllegalArgumentException> { build() }
    }
}
