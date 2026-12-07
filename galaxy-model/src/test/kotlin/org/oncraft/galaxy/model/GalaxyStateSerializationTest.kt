package org.oncraft.galaxy.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.util.JsonUtil
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GalaxyStateSerializationTest {

    @Test
    fun `deserialize Active without optional fields`() {
        val mapper = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        val json = """
        {
          "type": "Active",
          "galaxyId": "milky_way",
          "currentSystemId": "sol"
        }
        """.trimIndent()
        val state = mapper.readValue(json, GalaxyState::class.java)
        assertTrue(state is GalaxyState.Active)
        assertEquals("milky_way", state.galaxyId)
        assertEquals("sol", state.currentSystemId)
        assertTrue(state.currentPlanetId == null)
        assertTrue(state.currentFacilityId == null)
        assertEquals(0, state.fuel)
        assertTrue(state.visitedSystemIds.isEmpty())
    }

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
