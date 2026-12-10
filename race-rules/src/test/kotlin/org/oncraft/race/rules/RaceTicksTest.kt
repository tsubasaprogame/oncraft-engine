package org.oncraft.race.rules

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class RaceTicksTest {

    @Test
    fun `lap ticks convert to seconds at the fixed 60 Hz race rate`() {
        assertEquals(1.0, RaceTicks.toSeconds(60L), 1e-9)
        assertEquals(0.5, RaceTicks.toSeconds(30L), 1e-9)
        assertEquals("-", RaceTicks.formatSeconds(null))
        assertEquals("1.500", RaceTicks.formatSeconds(90L))
    }
}
