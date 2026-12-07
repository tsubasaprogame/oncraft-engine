package org.oncraft.ship.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShipSerializationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `round-trip`() {
        val original = ShipInstance(
            id = "s1",
            templateId = "freighter",
            name = "Freighter",
            hullHp = 200,
            maxHullHp = 200,
            shieldHp = 100,
            maxShieldHp = 100,
            fuel = 50.0,
            maxFuel = 50.0,
            cargoCapacity = 20,
            speed = 8,
            stats = mapOf("power" to 10)
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ShipInstance::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `JSON contains hullHp shieldHp fuel maxFuel`() {
        val original = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 200,
            shieldHp = 100,
            fuel = 50.0,
            maxFuel = 50.0
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"hullHp\""), "JSON must contain 'hullHp'")
        assertTrue(json.contains("\"shieldHp\""), "JSON must contain 'shieldHp'")
        assertTrue(json.contains("\"fuel\""), "JSON must contain 'fuel'")
        assertTrue(json.contains("\"maxFuel\""), "JSON must contain 'maxFuel'")
    }

    @Test
    fun `JSON does not contain isAlive or hasShield`() {
        val original = ShipInstance(
            id = "s1",
            templateId = "freighter",
            hullHp = 100,
            shieldHp = 50
        )
        val json = mapper.writeValueAsString(original)
        assertFalse(json.contains("\"isAlive\""), "JSON must not contain 'isAlive'")
        assertFalse(json.contains("\"hasShield\""), "JSON must not contain 'hasShield'")
    }

    @Test
    fun `round-trip with defaults`() {
        val original = ShipInstance(id = "s1", templateId = "freighter")
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ShipInstance::class.java)
        assertEquals(original, restored)
        assertEquals(20.0, restored.fuel)
        assertEquals(20.0, restored.maxFuel)
    }

    @Test
    fun `round-trip with empty stats`() {
        val original = ShipInstance(
            id = "s1",
            templateId = "freighter",
            stats = emptyMap()
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ShipInstance::class.java)
        assertEquals(original, restored)
    }
}
