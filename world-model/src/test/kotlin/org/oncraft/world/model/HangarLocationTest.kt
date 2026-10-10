package org.oncraft.world.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates

/**
 * TD-79b: round-trip сериализации HangarLocation и InstanceLocation.InHangar.
 */
class HangarLocationTest {

    private val mapper = ObjectMapper().apply {
        registerKotlinModule()
        configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    }

    @Test
    fun `HangarLocation round-trip`() {
        val hangar = HangarLocation(objectId = "station_alpha", systemId = "sol")
        val json = mapper.writeValueAsString(hangar)
        val parsed = mapper.readValue(json, HangarLocation::class.java)

        assertEquals(hangar, parsed)
        assertEquals("station_alpha", parsed.objectId)
        assertEquals("sol", parsed.systemId)
    }

    @Test
    fun `InstanceLocation InHangar round-trip with coordinates`() {
        val loc: InstanceLocation = InstanceLocation.InHangar(
            hangar = HangarLocation("luna", "sol"),
            takeoffCoordinates = Coordinates(510, 505)
        )
        val json = mapper.writeValueAsString(loc)
        val parsed = mapper.readValue(json, InstanceLocation::class.java)

        assertTrue(parsed is InstanceLocation.InHangar, "type discriminator must resolve. JSON: $json")
        parsed as InstanceLocation.InHangar
        assertEquals("luna", parsed.hangar.objectId)
        assertEquals("sol", parsed.hangar.systemId)
        assertEquals(Coordinates(510, 505), parsed.takeoffCoordinates)
        assertTrue(json.contains("\"type\":\"InHangar\""))
    }

    @Test
    fun `InstanceLocation InSystem round-trip still works`() {
        // Регрессия: InSystem(systemId, coordinates) не должен сломаться.
        val loc: InstanceLocation = InstanceLocation.InSystem("sol", Coordinates(10, 20))
        val json = mapper.writeValueAsString(loc)
        val parsed = mapper.readValue(json, InstanceLocation::class.java)

        assertTrue(parsed is InstanceLocation.InSystem)
        parsed as InstanceLocation.InSystem
        assertEquals("sol", parsed.systemId)
        assertEquals(Coordinates(10, 20), parsed.coordinates)
    }
}
