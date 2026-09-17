package org.oncraft.galaxy.model

import org.oncraft.core.util.JsonUtil
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class GalaxyStateSerializationTest {

    @Test
    fun `GalaxyState Active round-trip through JSON`() {
        val original = GalaxyState.Active(
            galaxyId = "milky_way",
            currentSystemId = "sol",
            currentPlanetId = "earth",
            currentFacilityId = "earth_spaceport",
            fuel = 15,
            visitedSystemIds = setOf("sol", "sirius")
        )
        val json = JsonUtil.toJson(original)
        println("JSON: $json")

        val restored = JsonUtil.fromJson<GalaxyState>(json)

        assertEquals(original, restored)
        assertEquals("milky_way", restored.galaxyId)
        assertEquals("sol", restored.currentSystemId)
        assertEquals("earth", restored.currentPlanetId)
        assertEquals("earth_spaceport", restored.currentFacilityId)
        assertEquals(15, restored.fuel)
        assertEquals(setOf("sol", "sirius"), restored.visitedSystemIds)
    }
}
