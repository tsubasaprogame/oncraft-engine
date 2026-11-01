package org.oncraft.system.state

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance

class SystemStateSerializationTest {

    private val mapper: ObjectMapper = jacksonObjectMapper()

    private fun makeShipInstance(): ShipInstance {
        return ShipInstance(
            id = "test-ship",
            templateId = "test-template",
            name = "Test Ship",
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 50,
            maxShieldHp = 50,
            fuel = 200.0,
            maxFuel = 200.0
        )
    }

    @Test
    fun system_state_roundtrip() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(100, 200),
            velocity = Velocity(5.0, 3.0),
            controller = ControllerType.AI_PIRATE,
            faction = "pirates"
        )
        val original = SystemState(
            systemId = "sol",
            ships = mapOf("s1" to sis),
            tick = 42,
            paused = false
        )
        val json = mapper.writeValueAsString(original)
        val jsonNode = mapper.readTree(json)
        assertEquals("sol", jsonNode.get("systemId").asText())
        assertEquals(42, jsonNode.get("tick").asLong())
        assertFalse(jsonNode.get("paused").asBoolean())
        assertTrue(jsonNode.get("ships").isObject)
    }

    @Test
    fun system_state_with_defaults_roundtrip() {
        val original = SystemState(systemId = "sol")
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<SystemState>(json)
        assertEquals("sol", restored.systemId)
        assertEquals(0, restored.shipCount)
        assertEquals(0, restored.tick)
        assertTrue(restored.paused)
    }

    @Test
    fun ship_in_space_roundtrip() {
        val ship = makeShipInstance()
        val original = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(100, 200),
            velocity = Velocity(5.0, 3.0),
            heading = Math.PI / 4,
            controller = ControllerType.AI_TRADER,
            faction = "traders",
            blueprintId = "trader_vessel",
            targetCoordinates = Coordinates(500, 500),
            targetShipId = "target-1"
        )
        val json = mapper.writeValueAsString(original)
        val jsonNode = mapper.readTree(json)
        assertEquals("s1", jsonNode.get("shipId").asText())
        assertEquals(100, jsonNode.get("coordinates").get("x").asInt())
        assertEquals(200, jsonNode.get("coordinates").get("y").asInt())
        assertEquals(5.0, jsonNode.get("velocity").get("vx").asDouble(), 0.0001)
        assertEquals(3.0, jsonNode.get("velocity").get("vy").asDouble(), 0.0001)
        assertEquals("AI_TRADER", jsonNode.get("controller").asText())
        assertEquals("traders", jsonNode.get("faction").asText())
    }

    @Test
    fun velocity_serializes_correctly() {
        val v = Velocity(3.0, 4.0)
        val json = mapper.writeValueAsString(v)
        assertTrue(json.contains("\"vx\":3.0"))
        assertTrue(json.contains("\"vy\":4.0"))
    }

    @Test
    fun velocity_with_defaults_serializes_correctly() {
        val v = Velocity()
        val json = mapper.writeValueAsString(v)
        assertTrue(json.contains("\"vx\":0.0"))
        assertTrue(json.contains("\"vy\":0.0"))
    }

    @Test
    fun json_does_not_contain_is_moving() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            velocity = Velocity(5.0, 0.0)
        )
        val json = mapper.writeValueAsString(sis)
        assertFalse(json.contains("isMoving"))
    }

    @Test
    fun json_does_not_contain_is_moving_at_top_level() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            velocity = Velocity(3.0, 4.0)
        )
        val json = mapper.writeValueAsString(sis)
        val jsonNode = mapper.readTree(json)
        assertFalse(jsonNode.has("isMoving"))
    }

    @Test
    fun json_does_not_contain_is_alive() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0)
        )
        val json = mapper.writeValueAsString(sis)
        assertFalse(json.contains("isAlive"))
    }

    @Test
    fun json_does_not_contain_ship_count() {
        val sis = ShipInSpace("s1", makeShipInstance(), Coordinates(0, 0))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis))
        val json = mapper.writeValueAsString(ss)
        assertFalse(json.contains("shipCount"))
    }

    @Test
    fun json_does_not_contain_is_empty() {
        val sis = ShipInSpace("s1", makeShipInstance(), Coordinates(0, 0))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis))
        val json = mapper.writeValueAsString(ss)
        assertFalse(json.contains("isEmpty"))
    }

    @Test
    fun controller_type_serializes_as_string() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            controller = ControllerType.AI_PIRATE
        )
        val json = mapper.writeValueAsString(sis)
        assertTrue(json.contains("AI_PIRATE"))
    }

    @Test
    fun controller_type_deserializes_from_string() {
        val json = """{"shipId":"s1","ship":{"id":"test","templateId":"test-tpl","name":"Test","hullHp":100,"maxHullHp":100,"shieldHp":50,"maxShieldHp":50,"fuel":200.0,"maxFuel":200.0},"coordinates":{"x":0,"y":0},"controller":"PLAYER_AUTOPILOT"}"""
        val restored = mapper.readValue<ShipInSpace>(json)
        assertEquals(ControllerType.PLAYER_AUTOPILOT, restored.controller)
    }

    @Test
    fun system_state_serializes_ship_count_not_ships_as_computed() {
        val sis = ShipInSpace("s1", makeShipInstance(), Coordinates(0, 0))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis))
        val json = mapper.writeValueAsString(ss)
        assertTrue(json.contains("\"ships\""))
        assertFalse(json.contains("\"shipCount\""))
    }
}
