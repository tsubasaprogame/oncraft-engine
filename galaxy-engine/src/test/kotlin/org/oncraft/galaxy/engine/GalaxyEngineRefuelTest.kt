package org.oncraft.galaxy.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GalaxyEngineRefuelTest {

    @Test
    fun `refuel fills the tank back to galaxy capacity`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)
        engine.travel("sol_to_ac")
        assertEquals(18, engine.current().getOrThrow().fuel)

        val result = engine.refuel()

        assertTrue(result.isSuccess())
        assertEquals(galaxy.startFuel, result.getOrThrow().fuel)
        assertEquals(galaxy.startFuel, engine.current().getOrThrow().fuel)
    }

    @Test
    fun `refuel keeps the current system`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)
        engine.travel("sol_to_ac")

        val state = engine.refuel().getOrThrow()

        assertEquals("alpha_centauri", state.currentSystemId)
    }

    @Test
    fun `refuel price is nine credits per missing unit`() {
        assertEquals(180L, RefuelPricing.costOf(20))
        assertEquals(0L, RefuelPricing.costOf(0))
        assertEquals(0L, RefuelPricing.costOf(-3))
    }
}
