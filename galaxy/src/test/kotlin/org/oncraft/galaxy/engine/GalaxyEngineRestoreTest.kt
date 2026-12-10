package org.oncraft.galaxy.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GalaxyEngineRestoreTest {

    @Test
    fun `full flow start travel land enterFacility restore`() = runBlocking {
        val (engine1, galaxy) = TestFixtures.makeTestEngine()
        engine1.start(galaxy)
        engine1.land("earth")
        engine1.enterFacility("earth_spaceport")

        val savedState = engine1.current().getOrThrow()

        val engine2 = GalaxyEngine()
        val result = engine2.restore(galaxy, savedState)

        assertTrue(result.isSuccess())
        val restored = engine2.current().getOrThrow()

        assertEquals(savedState.galaxyId, restored.galaxyId)
        assertEquals(savedState.currentSystemId, restored.currentSystemId)
        assertEquals(savedState.currentPlanetId, restored.currentPlanetId)
        assertEquals(savedState.currentFacilityId, restored.currentFacilityId)
        assertEquals(savedState.fuel, restored.fuel)
        assertEquals(savedState.visitedSystemIds, restored.visitedSystemIds)
    }
}
