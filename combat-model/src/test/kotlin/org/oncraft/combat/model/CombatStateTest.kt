package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.system.state.SystemState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CombatStateTest {

    private fun baseState(): SystemState = SystemState(systemId = "test_sys")

    @Test
    fun `combat plan withWaypoint replaces waypoints`() {
        val plan = CombatPlan(playerId = "p1")
            .withWaypoint(Coordinates(10, 20))
            .withWaypoint(Coordinates(30, 40))
        assertEquals(1, plan.waypoints.size)
        assertEquals(Coordinates(30, 40), plan.waypoints[0])
        assertEquals(Coordinates(30, 40), plan.firstWaypoint)
    }

    @Test
    fun `combat plan withReady sets flag`() {
        val plan = CombatPlan(playerId = "p1").withReady(true)
        assertTrue(plan.ready)
    }

    @Test
    fun `combat plan cleared resets`() {
        val plan = CombatPlan(playerId = "p1")
            .withWaypoint(Coordinates(1, 2))
            .withReady(true)
            .cleared()
        assertFalse(plan.ready)
        assertTrue(plan.waypoints.isEmpty())
        assertFalse(plan.hasWaypoints)
    }

    @Test
    fun `combat state init rejects zero combatTickSeconds`() {
        assertFailsWith<IllegalArgumentException> {
            CombatState(systemState = baseState(), combatTickSeconds = 0.0)
        }
    }

    @Test
    fun `combat state init rejects negative turnNumber`() {
        assertFailsWith<IllegalArgumentException> {
            CombatState(systemState = baseState(), turnNumber = -1)
        }
    }

    @Test
    fun `combat state planFor returns default for unknown player`() {
        val state = CombatState(systemState = baseState())
        val plan = state.planFor("ghost")
        assertEquals("ghost", plan.playerId)
        assertFalse(plan.ready)
        assertTrue(plan.waypoints.isEmpty())
    }

    @Test
    fun `combat state allReady false when empty playerIds`() {
        val state = CombatState(systemState = baseState())
        assertFalse(state.allReady(emptySet()))
    }

    @Test
    fun `combat state allReady false when any not ready`() {
        val state = CombatState(systemState = baseState())
            .withPlan(CombatPlan(playerId = "p1").withReady(true))
            .withPlan(CombatPlan(playerId = "p2").withReady(false))
        assertFalse(state.allReady(setOf("p1", "p2")))
    }

    @Test
    fun `combat state allReady true when all ready`() {
        val state = CombatState(systemState = baseState())
            .withPlan(CombatPlan(playerId = "p1").withReady(true))
            .withPlan(CombatPlan(playerId = "p2").withReady(true))
        assertTrue(state.allReady(setOf("p1", "p2")))
    }

    @Test
    fun `resolutionTicksTotal for 3_0 sec equals 90`() {
        val state = CombatState(systemState = baseState(), combatTickSeconds = 3.0)
        assertEquals(90, state.resolutionTicksTotal)
    }
}