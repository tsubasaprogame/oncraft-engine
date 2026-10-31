package org.oncraft.ui.desktop

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.world.NavigationState
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TakeoffFlowTest {
    @Test
    fun `takeoff through service charges exactly one hour and clears planet after success`() = runBlocking {
        val fixture = LocationTransitionFixture(playerX = 510)
        fixture.galaxy.land("earth").getOrThrow()
        val navigation = NavigationState().apply {
            currentPlanetId = "earth"
            currentFacilityId = "earth_spaceport"
        }
        var successCalls = 0

        takeoffTransition(
            transitions = fixture.service,
            navState = navigation,
            onSuccess = { successCalls++ },
            onFailure = { error("Unexpected takeoff failure: $it") },
        )

        assertEquals(1, successCalls)
        assertNull(navigation.currentPlanetId)
        assertNull(navigation.currentFacilityId)
        assertEquals(97L, fixture.session.gameTime.tick)
        assertEquals(17L, fixture.session.state.tick)
    }

    @Test
    fun `takeoff failure preserves navigation state and time`() = runBlocking {
        val fixture = LocationTransitionFixture()
        val navigation = NavigationState().apply { currentPlanetId = "earth" }
        var successCalls = 0
        var failureCalls = 0

        takeoffTransition(
            transitions = fixture.service,
            navState = navigation,
            onSuccess = { successCalls++ },
            onFailure = { failureCalls++ },
        )

        assertEquals(0, successCalls)
        assertEquals(1, failureCalls)
        assertEquals("earth", navigation.currentPlanetId)
        assertEquals(7L, fixture.session.gameTime.tick)
    }

    @Test
    fun `facility transitions update navigation only after service success`() = runBlocking {
        val fixture = LocationTransitionFixture(playerX = 510)
        fixture.galaxy.land("earth").getOrThrow()
        val navigation = NavigationState().apply { currentPlanetId = "earth" }
        var failures = 0

        enterFacilityTransition(
            transitions = fixture.service,
            facilityId = "unknown",
            navState = navigation,
            onSuccess = { error("Unknown facility must not succeed") },
            onFailure = { failures++ },
        )
        assertNull(navigation.currentFacilityId)

        enterFacilityTransition(
            transitions = fixture.service,
            facilityId = "earth_spaceport",
            navState = navigation,
            onSuccess = {},
            onFailure = { error("Unexpected enter failure: $it") },
        )
        assertEquals("earth_spaceport", navigation.currentFacilityId)

        leaveFacilityTransition(
            transitions = fixture.service,
            navState = navigation,
            onSuccess = {},
            onFailure = { error("Unexpected leave failure: $it") },
        )
        assertNull(navigation.currentFacilityId)
        assertEquals(1, failures)
        assertEquals(7L, fixture.session.gameTime.tick)
    }
}
