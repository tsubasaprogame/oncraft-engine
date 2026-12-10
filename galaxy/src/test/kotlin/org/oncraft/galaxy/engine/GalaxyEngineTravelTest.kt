package org.oncraft.galaxy.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.galaxy.model.GalaxyState
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GalaxyEngineTravelTest {

    @Test
    fun `travel with sufficient fuel succeeds`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        val result = engine.travel("sol_to_ac")

        assertTrue(result.isSuccess())
        val state = result.getOrThrow()
        assertEquals("alpha_centauri", state.currentSystemId)
        assertEquals(18, state.fuel)
        assertTrue(state.visitedSystemIds.contains("alpha_centauri"))
    }

    @Test
    fun `travel without fuel fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        // Simulate low fuel by restoring state
        val lowFuelState = GalaxyState.Active(
            galaxyId = "test_galaxy",
            currentSystemId = "sol",
            currentPlanetId = null,
            currentFacilityId = null,
            fuel = 1,
            visitedSystemIds = setOf("sol")
        )
        engine.restore(galaxy, lowFuelState)

        val result = engine.travel("sol_to_ac")

        assertTrue(result.isFailure())
    }

    @Test
    fun `travel with non-existent routeId fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        val result = engine.travel("nonexistent_route")

        assertTrue(result.isFailure())
    }

    @Test
    fun `travel in wrong direction fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        // ac_to_sol goes FROM alpha_centauri, but we are in sol
        val result = engine.travel("ac_to_sol")

        assertTrue(result.isFailure())
    }

    @Test
    fun `travel resets currentPlanetId`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        engine.land("earth")
        val state1 = engine.current().getOrThrow()
        assertEquals("earth", state1.currentPlanetId)

        engine.travel("sol_to_ac")
        val state2 = engine.current().getOrThrow()
        assertEquals(null, state2.currentPlanetId)
    }
}
