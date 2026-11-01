package org.oncraft.ui.desktop.system

import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.LocationTransitionFixture
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SystemScreenHostTest {
    @Test
    fun `entering current system again does not charge an hour`() {
        val session = LocationTransitionFixture.session()

        val hudTick = chargeSystemEntryTime(
            fromSystemId = "sol",
            systemId = "sol",
            target = session,
        )

        assertNull(hudTick)
        assertEquals(7L, session.gameTime.tick)
    }

    @Test
    fun `real system jump charges exactly one hour`() {
        val session = LocationTransitionFixture.session()

        val hudTick = chargeSystemEntryTime(
            fromSystemId = "sol",
            systemId = "other",
            target = session,
        )

        assertEquals(97L, hudTick)
        assertEquals(97L, session.gameTime.tick)
    }
}
