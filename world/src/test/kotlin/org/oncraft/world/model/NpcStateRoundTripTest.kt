package org.oncraft.world.model

import com.fasterxml.jackson.databind.JsonNode
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates

/**
 * Тест round-trip сериализации NpcState через NpcOverrides.
 * TD-78 Step 1.
 */
class NpcStateRoundTripTest {

    @Test
    fun `full state round-trip through NpcOverrides`() {
        val originalState = NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.TravelTo(objectId = "station_gamma"),
            cargo = mapOf("ore" to 50, "fuel" to 100),
            credits = 5000,
            homeObjectId = "planet_mars",
            busyUntilTick = 9999L,
            cargoCapacity = 42,
        )

        val jsonNode: JsonNode = NpcOverrides.serialize(originalState)
        val parsedState: NpcState = NpcOverrides.parse(jsonNode)

        assertEquals(originalState.role, parsedState.role)
        assertEquals(originalState.goal, parsedState.goal)
        assertEquals(originalState.cargo, parsedState.cargo)
        assertEquals(originalState.credits, parsedState.credits)
        assertEquals(originalState.homeObjectId, parsedState.homeObjectId)
        assertEquals(originalState.busyUntilTick, parsedState.busyUntilTick)
        assertEquals(originalState.cargoCapacity, parsedState.cargoCapacity)
    }

    @Test
    fun `parse null node returns default state`() {
        val state = NpcOverrides.parse(null)

        assertEquals(NpcRole.CIVILIAN, state.role)
        assertEquals(NpcGoal.Idle, state.goal)
        assertTrue(state.cargo.isEmpty())
        assertEquals(0, state.credits)
        assertNull(state.homeObjectId)
        assertEquals(0L, state.busyUntilTick)
    }

    @Test
    fun `parse invalid JSON returns default state`() {
        val invalidJson = """{"invalid": "structure", "no_type": true}"""
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val node = mapper.readTree(invalidJson)

        val state = NpcOverrides.parse(node)

        // Should return default state without throwing
        assertNotNull(state)
        assertEquals(NpcRole.CIVILIAN, state.role)
    }

    @Test
    fun `dirty flag works correctly`() {
        val state = NpcState(role = NpcRole.PIRATE)

        assertFalse(state.dirty)

        val dirtyState = state.markDirty()
        assertTrue(dirtyState.dirty)

        val cleanState = dirtyState.clearDirty()
        assertFalse(cleanState.dirty)
    }

    @Test
    fun `state with complex goal serializes correctly`() {
        val waypoints = listOf(
            Coordinates(100, 200),
            Coordinates(300, 400)
        )
        val originalState = NpcState(
            role = NpcRole.PATROL,
            goal = NpcGoal.Patrol(waypoints = waypoints),
            credits = 1000
        )

        val jsonNode = NpcOverrides.serialize(originalState)
        val parsedState = NpcOverrides.parse(jsonNode)

        assertEquals(NpcRole.PATROL, parsedState.role)
        assertTrue(parsedState.goal is NpcGoal.Patrol)
        val patrolGoal = parsedState.goal as NpcGoal.Patrol
        assertEquals(2, patrolGoal.waypoints.size)
        assertEquals(Coordinates(100, 200), patrolGoal.waypoints[0])
        assertEquals(Coordinates(300, 400), patrolGoal.waypoints[1])
    }

    @Test
    fun `state with DockAt goal serializes correctly`() {
        val originalState = NpcState(
            role = NpcRole.CIVILIAN,
            goal = NpcGoal.DockAt(stationId = "station_omega", reason = DockReason.REPAIR)
        )

        val jsonNode = NpcOverrides.serialize(originalState)
        val parsedState = NpcOverrides.parse(jsonNode)

        assertTrue(parsedState.goal is NpcGoal.DockAt)
        val dockGoal = parsedState.goal as NpcGoal.DockAt
        assertEquals("station_omega", dockGoal.stationId)
        assertEquals(DockReason.REPAIR, dockGoal.reason)
    }

    @Test
    fun `TravelTo with initialDistance survives NpcOverrides round-trip`() {
        // TD-78 Step 7: initialDistance должна пережить save/load,
        // иначе NPC начнёт заново фиксировать дистанцию после reload.
        val originalState = NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.TravelTo(objectId = "station_gamma", initialDistance = 412.5),
            credits = 1000
        )

        val jsonNode = NpcOverrides.serialize(originalState)
        val parsedState = NpcOverrides.parse(jsonNode)

        assertTrue(parsedState.goal is NpcGoal.TravelTo)
        val travelGoal = parsedState.goal as NpcGoal.TravelTo
        assertEquals("station_gamma", travelGoal.objectId)
        assertEquals(412.5, travelGoal.initialDistance)
    }

    @Test
    fun `TravelTo with null initialDistance survives NpcOverrides round-trip`() {
        // TD-78 Step 7: null initialDistance (цель только выдана) не должна
        // превращаться в 0.0 при save/load.
        val originalState = NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.TravelTo(objectId = "station_gamma", initialDistance = null)
        )

        val jsonNode = NpcOverrides.serialize(originalState)
        val parsedState = NpcOverrides.parse(jsonNode)

        val travelGoal = parsedState.goal as NpcGoal.TravelTo
        assertEquals("station_gamma", travelGoal.objectId)
        assertNull(travelGoal.initialDistance)
    }
}
