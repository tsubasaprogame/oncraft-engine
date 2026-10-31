package org.oncraft.ui.desktop

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.ui.desktop.system.planLandingTransition
import org.oncraft.ui.desktop.world.NavigationState
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LandingFlowTest {
    @Test
    fun `plan through service projects target and parent into navigation`() = runBlocking {
        val fixture = LocationTransitionFixture()
        val navigation = NavigationState()
        var resumed = false

        planLandingTransition(
            transitions = fixture.service,
            targetId = "earth",
            navState = navigation,
            onSuccess = { resumed = true },
            onFailure = { error("Unexpected plan failure: $it") },
        )

        assertEquals("earth", navigation.pendingLandId)
        assertNull(navigation.pendingLandParentId)
        assertEquals(532, fixture.session.playerShip()?.targetCoordinates?.x)
        assertTrue(resumed)
        assertEquals(7L, fixture.session.gameTime.tick)
    }

    @Test
    fun `complete failure cancels pending landing without navigation or time charge`() = runBlocking {
        val fixture = LocationTransitionFixture(playerX = 510, withEnemy = true)
        fixture.session.startCombat("enemy").getOrThrow()
        fixture.session.startTurn().getOrThrow()
        val navigation = NavigationState().apply {
            planLanding("earth", null)
            landingActive = true
            landingProgress = 0.75f
        }
        var successCalls = 0
        var failure: String? = null

        completeLandingTransition(
            transitions = fixture.service,
            targetId = "earth",
            navState = navigation,
            onSuccess = { successCalls++ },
            onFailure = { failure = it },
        )

        assertEquals(0, successCalls)
        assertTrue(failure?.isNotBlank() == true)
        assertNull(navigation.pendingLandId)
        assertNull(navigation.pendingLandParentId)
        assertNull(navigation.currentPlanetId)
        assertEquals(false, navigation.landingActive)
        assertEquals(0f, navigation.landingProgress)
        assertEquals(7L, fixture.session.gameTime.tick)
        assertNull(fixture.current().currentPlanetId)
    }

    @Test
    fun `complete success updates navigation and returns landed state`() = runBlocking {
        val fixture = LocationTransitionFixture(playerX = 510)
        val navigation = NavigationState().apply { planLanding("earth", null) }
        var landed: GalaxyState? = null

        completeLandingTransition(
            transitions = fixture.service,
            targetId = "earth",
            navState = navigation,
            onSuccess = { landed = it },
            onFailure = { error("Unexpected completion failure: $it") },
        )

        assertEquals("earth", navigation.currentPlanetId)
        assertNull(navigation.pendingLandId)
        assertEquals("earth", assertIs<GalaxyState>(landed).currentPlanetId)
        assertEquals(97L, fixture.session.gameTime.tick)
    }
}
