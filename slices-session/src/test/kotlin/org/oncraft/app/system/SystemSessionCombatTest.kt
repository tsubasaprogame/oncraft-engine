package org.oncraft.app.system

import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.ship.model.ShipInstance
import org.oncraft.session.api.WorldPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TD-63 шаг 5: бой слит в SystemSession.
 * Тесты проверяют ЕДИНЫЙ цикл PLANNING -> RESOLVING -> PLANNING для боя и мира.
 */
class SystemSessionCombatTest {

    private fun testMap(): StarSystem = StarSystem(
        id = "test_sys",
        name = "Test",
        description = "",
        starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000,
        height = 1000
    )

    private fun ship(id: String, faction: String = "neutral"): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "tpl", name = id),
        coordinates = Coordinates(100, 100),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_PIRATE,
        faction = faction
    )

    private fun session(enemy: Boolean = true): SystemSession {
        val ships = buildMap {
            put("player", ship("player", "player"))
            if (enemy) put("enemy1", ship("enemy1", "pirates"))
        }
        val state = SystemState(systemId = "test_sys", ships = ships)
        return SystemSession(testMap(), "player", state)
    }

    @Test
    fun `session starts in PLANNING worldPhase without combat`() {
        val s = session()
        assertEquals(WorldPhase.PLANNING, s.worldPhase)
        assertNull(s.combatState)
        assertTrue(!s.inCombat)
    }

    @Test
    fun `startCombat activates combat inside the same session`() {
        val s = session()
        val r = s.startCombat("enemy1")
        assertTrue(r is Result.Success)
        assertNotNull(s.combatState)
        assertTrue(s.inCombat)
        assertEquals(WorldPhase.PLANNING, s.worldPhase)
    }

    @Test
    fun `startCombat twice returns failure`() {
        val s = session()
        s.startCombat("enemy1")
        assertTrue(s.startCombat("enemy1") is Result.Failure)
    }

    @Test
    fun `startCombat unknown enemy returns failure`() {
        val s = session()
        assertTrue(s.startCombat("ghost") is Result.Failure)
    }

    @Test
    fun `startTurn in combat transitions worldPhase to RESOLVING`() {
        val s = session()
        s.startCombat("enemy1")
        val r = s.startTurn()
        assertTrue(r is Result.Success)
        assertEquals(WorldPhase.RESOLVING, s.worldPhase)
        assertEquals(SystemSession.TURN_TICKS, s.worldTickRemaining)
        assertEquals(90, s.combatState?.tickRemaining)
    }

    @Test
    fun `combatSetWaypoint during PLANNING updates plan`() {
        val s = session()
        s.startCombat("enemy1")
        val r = s.combatSetWaypoint(Coordinates(500, 500))
        assertTrue(r is Result.Success)
        assertEquals(Coordinates(500, 500), s.combatState?.planFor("player")?.firstWaypoint)
    }

    @Test
    fun `combatSetTarget during PLANNING updates plan`() {
        val s = session()
        s.startCombat("enemy1")
        val r = s.combatSetTarget("enemy1")
        assertTrue(r is Result.Success)
        assertEquals("enemy1", s.combatState?.planFor("player")?.target)
    }

    @Test
    fun `combatSetTarget unknown ship returns failure`() {
        val s = session()
        s.startCombat("enemy1")
        assertTrue(s.combatSetTarget("ghost") is Result.Failure)
    }

    @Test
    fun `tick during combat RESOLVING decrements combat tickRemaining`() {
        val s = session()
        s.startCombat("enemy1")
        s.startTurn()
        s.tick(1)
        assertEquals(89, s.combatState?.tickRemaining)
        assertEquals(89, s.worldTickRemaining)
    }

    @Test
    fun `combat turn completes and returns to PLANNING`() {
        val s = session()
        s.startCombat("enemy1")
        s.startTurn()
        repeat(SystemSession.TURN_TICKS) { s.tick(1) }
        assertEquals(WorldPhase.PLANNING, s.worldPhase)
        // Бой остаётся активным, но снова в PLANNING.
        assertNotNull(s.combatState)
        assertTrue(s.inCombat)
    }

    @Test
    fun `endCombat during RESOLVING returns failure`() {
        val s = session()
        s.startCombat("enemy1")
        s.startTurn()
        assertTrue(s.endCombat() is Result.Failure)
    }

    @Test
    fun `endCombat during PLANNING clears combat`() {
        val s = session()
        s.startCombat("enemy1")
        val r = s.endCombat()
        assertTrue(r is Result.Success)
        assertNull(s.combatState)
        assertTrue(!s.inCombat)
    }

    @Test
    fun `endCombat without combat returns failure`() {
        val s = session()
        assertTrue(s.endCombat() is Result.Failure)
    }

    @Test
    fun `world turn without combat also works`() {
        val s = session(enemy = false)
        val r = s.startTurn()
        assertTrue(r is Result.Success)
        assertEquals(WorldPhase.RESOLVING, s.worldPhase)
        repeat(SystemSession.TURN_TICKS) { s.tick(1) }
        assertEquals(WorldPhase.PLANNING, s.worldPhase)
    }

    @Test
    fun `tryAutoContinueTurn refused after requestPauseAfterTurn`() {
        val s = session(enemy = false)
        s.startTurn()
        s.requestPauseAfterTurn()
        repeat(SystemSession.TURN_TICKS) { s.tick(1) }
        assertEquals(WorldPhase.PLANNING, s.worldPhase)
        assertTrue(!s.tryAutoContinueTurn())
    }

    @Test
    fun `combat and world share the same cycle - startTurn works in both`() {
        val noCombat = session(enemy = false)
        assertTrue(noCombat.startTurn() is Result.Success)
        assertEquals(WorldPhase.RESOLVING, noCombat.worldPhase)

        val inCombat = session()
        inCombat.startCombat("enemy1")
        assertTrue(inCombat.startTurn() is Result.Success)
        assertEquals(WorldPhase.RESOLVING, inCombat.worldPhase)
    }
}
