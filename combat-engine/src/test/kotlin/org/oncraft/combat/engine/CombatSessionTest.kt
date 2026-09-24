package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatState
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CombatSessionTest {

    private fun testMap(): StarSystem = StarSystem(
        id = "test_sys",
        name = "Test",
        description = "",
        starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000,
        height = 1000
    )

    private fun emptySystemState(): SystemState = SystemState(
        systemId = "test_sys",
        ships = emptyMap()
    )

    private fun session(playerIds: Set<String> = setOf("p1", "p2")): CombatSession =
        CombatSession(
            systemId = "test_sys",
            map = testMap(),
            initialState = CombatState(systemState = emptySystemState()),
            playerIds = playerIds
        )

    @Test
    fun `startCombat from IDLE transitions to PLANNING`() {
        val s = session()
        val result = s.startCombat()
        assertTrue(result is Result.Success)
        assertEquals(CombatPhase.PLANNING, s.state.phase)
    }

    @Test
    fun `startCombat from PLANNING returns failure`() {
        val s = session()
        s.startCombat()
        val result = s.startCombat()
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `setWaypoint during PLANNING updates plan`() {
        val s = session()
        s.startCombat()
        val result = s.setWaypoint("p1", Coordinates(100, 200))
        assertTrue(result is Result.Success)
        assertEquals(Coordinates(100, 200), s.state.planFor("p1").firstWaypoint)
    }

    @Test
    fun `setWaypoint during IDLE returns failure`() {
        val s = session()
        val result = s.setWaypoint("p1", Coordinates(1, 2))
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `setWaypoint unknown player returns failure`() {
        val s = session()
        s.startCombat()
        val result = s.setWaypoint("ghost", Coordinates(1, 2))
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `setReady toggles flag`() {
        val s = session()
        s.startCombat()
        s.setReady("p1", true)
        assertTrue(s.state.planFor("p1").ready)
        s.setReady("p1", false)
        assertTrue(!s.state.planFor("p1").ready)
    }

    @Test
    fun `startResolution without all ready returns failure`() {
        val s = session()
        s.startCombat()
        s.setReady("p1", true)
        val result = s.startResolution()
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `startResolution with all ready transitions to RESOLVING with tickRemaining 90`() {
        val s = session()
        s.startCombat()
        s.setReady("p1", true)
        s.setReady("p2", true)
        val result = s.startResolution()
        assertTrue(result is Result.Success)
        assertEquals(CombatPhase.RESOLVING, s.state.phase)
        assertEquals(90, s.state.tickRemaining)
    }

    @Test
    fun `tick during RESOLVING decrements tickRemaining`() {
        val s = session()
        s.startCombat()
        s.setReady("p1", true)
        s.setReady("p2", true)
        s.startResolution()
        s.tick()
        assertEquals(89, s.state.tickRemaining)
        assertTrue(s.state.isResolving)
    }

    @Test
    fun `tick until 0 transitions back to PLANNING with turnNumber + 1 and cleared plans`() {
        val s = session()
        s.startCombat()
        s.setWaypoint("p1", Coordinates(5, 5))
        s.setReady("p1", true)
        s.setReady("p2", true)
        s.startResolution()
        repeat(90) { s.tick() }
        assertEquals(CombatPhase.PLANNING, s.state.phase)
        assertEquals(1, s.state.turnNumber)
        assertEquals(0, s.state.tickRemaining)
        assertTrue(s.state.planFor("p1").waypoints.isEmpty())
        assertTrue(!s.state.planFor("p1").ready)
    }

    @Test
    fun `tick during PLANNING returns failure`() {
        val s = session()
        s.startCombat()
        val result = s.tick()
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `endCombat from PLANNING returns to IDLE`() {
        val s = session()
        s.startCombat()
        val result = s.endCombat()
        assertTrue(result is Result.Success)
        assertEquals(CombatPhase.IDLE, s.state.phase)
    }

    @Test
    fun `endCombat from IDLE returns failure`() {
        val s = session()
        val result = s.endCombat()
        assertTrue(result is Result.Failure)
    }
}