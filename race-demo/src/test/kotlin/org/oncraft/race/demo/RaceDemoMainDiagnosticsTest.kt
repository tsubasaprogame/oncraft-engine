package org.oncraft.race.demo

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RaceDemoMainDiagnosticsTest {

    @Test
    fun `diagnostic logs every LOG_EVERY_TICKS during normal running`() {
        assertFalse(shouldLogDiagnostic(0, 0))
        assertFalse(shouldLogDiagnostic(LOG_EVERY_TICKS - 1, 0))
        assertTrue(shouldLogDiagnostic(LOG_EVERY_TICKS, 0))

        val lastLogTick = LOG_EVERY_TICKS
        assertFalse(shouldLogDiagnostic(lastLogTick + 1, lastLogTick))
        assertFalse(shouldLogDiagnostic(lastLogTick + LOG_EVERY_TICKS - 1, lastLogTick))
        assertTrue(shouldLogDiagnostic(lastLogTick + LOG_EVERY_TICKS, lastLogTick))
    }

    @Test
    fun `race reset does not delay the next diagnostic log until the old tick value`() {
        val lastLogTickBeforeReset = LOG_EVERY_TICKS * 20
        val tickAfterReset = 1L

        assertTrue(
            shouldLogDiagnostic(tickAfterReset, lastLogTickBeforeReset),
            "a tick below lastLogTick means the simulation was reset and the diagnostic is due",
        )
        assertFalse(
            shouldLogDiagnostic(tickAfterReset + LOG_EVERY_TICKS - 1, tickAfterReset),
            "after the post-reset log the regular cadence resumes",
        )
    }
}
