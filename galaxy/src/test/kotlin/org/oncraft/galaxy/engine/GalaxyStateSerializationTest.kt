package org.oncraft.galaxy.engine

import org.oncraft.core.util.JsonUtil
import org.oncraft.galaxy.model.*
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class GalaxyStateSerializationTest {

    @Test
    fun `GalaxyState Active round-trip with nulls`() {
        val original = GalaxyState.Active(
            galaxyId = "milky_way",
            currentSystemId = "sol",
            currentPlanetId = null,
            currentFacilityId = null,
            fuel = 20,
            visitedSystemIds = setOf("sol")
        )
        val json = JsonUtil.toJson(original)
        println("JSON: $json")

        val restored = JsonUtil.fromJson<GalaxyState>(json)

        assertEquals(original, restored)
        assertEquals("milky_way", restored.galaxyId)
        assertEquals("sol", restored.currentSystemId)
        assertEquals(null, restored.currentPlanetId)
        assertEquals(null, restored.currentFacilityId)
        assertEquals(20, restored.fuel)
    }

    @Test
    fun `GalaxyState Active round-trip with planet`() {
        val original = GalaxyState.Active(
            galaxyId = "milky_way",
            currentSystemId = "sol",
            currentPlanetId = "earth",
            currentFacilityId = null,
            fuel = 15,
            visitedSystemIds = setOf("sol")
        )
        val json = JsonUtil.toJson(original)
        println("JSON: $json")

        val restored = JsonUtil.fromJson<GalaxyState>(json)

        assertEquals(original, restored)
        assertEquals("earth", restored.currentPlanetId)
        assertEquals(null, restored.currentFacilityId)
    }

    @Test
    fun `GalaxyState Active round-trip with facility`() {
        val original = GalaxyState.Active(
            galaxyId = "milky_way",
            currentSystemId = "sol",
            currentPlanetId = "earth",
            currentFacilityId = "earth_market",
            fuel = 15,
            visitedSystemIds = setOf("sol")
        )
        val json = JsonUtil.toJson(original)
        println("JSON: $json")

        val restored = JsonUtil.fromJson<GalaxyState>(json)

        assertEquals(original, restored)
        assertEquals("earth", restored.currentPlanetId)
        assertEquals("earth_market", restored.currentFacilityId)
    }
}
