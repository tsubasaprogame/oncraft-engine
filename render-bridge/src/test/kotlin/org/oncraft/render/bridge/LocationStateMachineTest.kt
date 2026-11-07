package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocationStateMachineTest {
    @Test
    fun `completion reservation invalidates pending once and retains landing data`() {
        val location = LocationStateMachine()
        location.startLanding("earth", 7)

        location.reserveCompletion("complete")

        assertEquals(2, location.revision)
        assertNull(location.pendingLanding)
        assertEquals(PendingLanding("earth", 7), location.takeCompletion("complete"))
        assertNull(location.takeCompletion("complete"))
    }

    @Test
    fun `stale completion release cannot invalidate replacement request`() {
        val location = LocationStateMachine()
        location.startLanding("earth", 7)
        location.reserveCompletion("old")
        location.startLanding("moon", 9)

        location.releaseCompletion("old")

        assertEquals(3, location.revision)
        assertEquals(PendingLanding("moon", 9), location.pendingLanding)
    }
}
