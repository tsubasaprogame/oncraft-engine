package org.oncraft.galaxy.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GalaxyEngineLandTest {

    @Test
    fun `land on planet of current system succeeds`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        val result = engine.land("earth")

        assertTrue(result.isSuccess())
        val state = result.getOrThrow()
        assertEquals("earth", state.currentPlanetId)
    }

    @Test
    fun `land on planet of another system fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        // ac2 is in alpha_centauri, we are in sol
        val result = engine.land("ac2")

        assertTrue(result.isFailure())
    }

    @Test
    fun `land twice fails`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)

        engine.land("earth")
        val result = engine.land("earth")

        assertTrue(result.isFailure())
    }

    @Test
    fun `land without galaxy fails`() = runBlocking {
        val engine = GalaxyEngine()
        val result = engine.land("earth")

        assertTrue(result.isFailure())
    }
}
