package org.oncraft.galaxy.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GalaxyEngineFacilityTest {

    @Test
    fun `enterFacility from planet succeeds`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        engine.land("earth")
        val result = engine.enterFacility("earth_spaceport")

        assertTrue(result.isSuccess())
        val facility = result.getOrThrow()
        assertEquals("earth_spaceport", facility.id)
        val state = engine.current().getOrThrow()
        assertEquals("earth_spaceport", state.currentFacilityId)
    }

    @Test
    fun `enterFacility from space fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        val result = engine.enterFacility("earth_spaceport")

        assertTrue(result.isFailure())
    }

    @Test
    fun `enterFacility with non-existent facility fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        engine.land("earth")
        val result = engine.enterFacility("nonexistent_facility")

        assertTrue(result.isFailure())
    }

    @Test
    fun `enterFacility twice fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        engine.land("earth")
        engine.enterFacility("earth_spaceport")
        val result = engine.enterFacility("earth_market")

        assertTrue(result.isFailure())
    }

    @Test
    fun `exitFacility succeeds`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        engine.land("earth")
        engine.enterFacility("earth_spaceport")
        val result = engine.exitFacility()

        assertTrue(result.isSuccess())
        val state = result.getOrThrow()
        assertEquals(null, state.currentFacilityId)
    }

    @Test
    fun `exitFacility without facility fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        val result = engine.exitFacility()

        assertTrue(result.isFailure())
    }
}
