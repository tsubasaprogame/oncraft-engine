package org.oncraft.world.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates

/**
 * Тест сериализации/десериализации всех 7 типов NpcGoal.
 * TD-78 Step 1.
 */
class NpcGoalSerializationTest {
    private val mapper = ObjectMapper().apply {
        registerKotlinModule()
        configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    }

    @Test
    fun `serialize and deserialize Pursue`() {
        // TD-78 Step 6: новый goal Pursue.
        val goal: NpcGoal = NpcGoal.Pursue(shipId = "trader_x", untilTick = 12345L)
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java)

        assertEquals(goal, parsed)
        assertTrue(json.contains("\"type\":\"Pursue\""))
        assertTrue(json.contains("\"shipId\":\"trader_x\""))
    }

    @Test
    fun `serialize and deserialize JumpTo`() {
        // TD-81 (Фикс 1): новый goal JumpTo.
        val goal: NpcGoal = NpcGoal.JumpTo(targetSystemId = "sirius", jumpPointId = "jp_sol_sirius")
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java)

        assertEquals(goal, parsed)
        assertTrue(json.contains("\"type\":\"JumpTo\""))
    }

    @Test
    fun `serialize and deserialize Idle`() {
        val goal: NpcGoal = NpcGoal.Idle
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java)
        
        assertEquals(goal, parsed)
        assertTrue(json.contains("\"type\":\"Idle\""))
    }

    @Test
    fun `serialize and deserialize TravelTo`() {
        val goal: NpcGoal = NpcGoal.TravelTo(objectId = "station_alpha")
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java)
        
        assertEquals(goal, parsed)
        assertTrue(json.contains("\"type\":\"TravelTo\""))
        assertTrue(json.contains("\"objectId\":\"station_alpha\""))
    }

    @Test
    fun `serialize and deserialize TravelTo with initialDistance`() {
        // TD-78 Step 7: initialDistance должна переживать round-trip
        val goal: NpcGoal = NpcGoal.TravelTo(objectId = "station_alpha", initialDistance = 412.5)
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java) as NpcGoal.TravelTo

        assertEquals(goal, parsed)
        assertEquals(412.5, parsed.initialDistance)
        assertTrue(json.contains("\"initialDistance\":412.5"))
    }

    @Test
    fun `deserialize TravelTo without initialDistance defaults to null`() {
        // TD-78 Step 7: старые save (без поля) должны читаться — initialDistance == null
        val json = """{"type":"TravelTo","objectId":"station_1"}"""
        val parsed = mapper.readValue(json, NpcGoal::class.java) as NpcGoal.TravelTo

        assertEquals("station_1", parsed.objectId)
        assertNull(parsed.initialDistance)
    }

    @Test
    fun `serialize and deserialize Patrol`() {
        val waypoints = listOf(
            Coordinates(10, 20),
            Coordinates(30, 40),
            Coordinates(50, 60)
        )
        val goal: NpcGoal = NpcGoal.Patrol(waypoints = waypoints)
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java)
        
        assertEquals(goal, parsed)
        assertTrue(json.contains("\"type\":\"Patrol\""))
        assertTrue(json.contains("\"waypoints\""))
    }

    @Test
    fun `serialize and deserialize FleeFrom`() {
        val goal: NpcGoal = NpcGoal.FleeFrom(shipId = "player_ship_001")
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java)
        
        assertEquals(goal, parsed)
        assertTrue(json.contains("\"type\":\"FleeFrom\""))
        assertTrue(json.contains("\"shipId\":\"player_ship_001\""))
    }

    @Test
    fun `serialize and deserialize DockAt`() {
        val goal: NpcGoal = NpcGoal.DockAt(
            stationId = "station_beta",
            reason = DockReason.REFUEL
        )
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java)
        
        assertEquals(goal, parsed)
        assertTrue(json.contains("\"type\":\"DockAt\""))
        assertTrue(json.contains("\"stationId\":\"station_beta\""))
        assertTrue(json.contains("\"reason\":\"REFUEL\""))
    }

    @Test
    fun `serialize and deserialize Escort`() {
        val goal: NpcGoal = NpcGoal.Escort(shipId = "convoy_leader")
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java)
        
        assertEquals(goal, parsed)
        assertTrue(json.contains("\"type\":\"Escort\""))
        assertTrue(json.contains("\"shipId\":\"convoy_leader\""))
    }

    @Test
    fun `serialize and deserialize WaitAt`() {
        val goal: NpcGoal = NpcGoal.WaitAt(
            objectId = "planet_earth",
            untilTick = 12345L
        )
        val json = mapper.writeValueAsString(goal)
        val parsed = mapper.readValue(json, NpcGoal::class.java)
        
        assertEquals(goal, parsed)
        assertTrue(json.contains("\"type\":\"WaitAt\""))
        assertTrue(json.contains("\"objectId\":\"planet_earth\""))
        assertTrue(json.contains("\"untilTick\":12345"))
    }

    @Test
    fun `unknown properties are ignored`() {
        val json = """{"type":"TravelTo","objectId":"station_1","unknownField":"value"}"""
        val parsed = mapper.readValue(json, NpcGoal::class.java)
        
        assertTrue(parsed is NpcGoal.TravelTo)
        assertEquals("station_1", (parsed as NpcGoal.TravelTo).objectId)
    }
}
