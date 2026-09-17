package org.oncraft.galaxy.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GalaxyEngineTakeOffTest {

    @Test
    fun `takeOff from planet succeeds`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        engine.land("earth")
        val result = engine.takeOff()

        assertTrue(result.isSuccess())
        val state = result.getOrThrow()
        assertEquals(null, state.currentPlanetId)
    }

    @Test
    fun `takeOff without planet fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        val result = engine.takeOff()

        assertTrue(result.isFailure())
    }

    @Test
    fun `takeOff after enterFacility resets facility`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        engine.land("earth")
        engine.enterFacility("earth_spaceport")
        val state1 = engine.current().getOrThrow()
        assertEquals("earth_spaceport", state1.currentFacilityId)

        engine.takeOff()
        val state2 = engine.current().getOrThrow()
        assertEquals(null, state2.currentFacilityId)
        assertEquals(null, state2.currentPlanetId)
    }
}
