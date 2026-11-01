package org.oncraft.app.system

import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.replay.model.CommandKind
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TD-230 Фаза 1: сессия пишет команды в лог.
 *
 * Проверяется главное свойство: **каждое** мутирующее действие оставляет
 * запись. Если метод меняет состояние, но не логируется, реплей потеряет шаг
 * и разойдётся с реальностью — а обнаружится это только при разборе бага.
 *
 * Отдельно закреплено: тик в записи — это тик **до** применения. Сдвиг на один
 * такт испортил бы всю реконструкцию.
 */
class SessionCommandLogTest {

    private fun map() = StarSystem(
        id = "test_sys", name = "Test", description = "", starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000, height = 1000,
    )

    private fun ship(id: String, x: Int = 100): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id, templateId = "tpl", name = id,
            hullHp = 100, maxHullHp = 100, shieldHp = 0, maxShieldHp = 0,
        ),
        coordinates = Coordinates(x, 100),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_PIRATE,
    )

    private fun session(): SystemSession {
        val state = SystemState(
            systemId = "test_sys",
            ships = listOf(ship("player", 0), ship("enemy", 10)).associateBy { it.shipId },
        )
        return SystemSession(map(), "player", state)
    }

    @Test
    fun `applyCommand is logged`() {
        val s = session()

        s.applyCommand(ShipCommand(turn = 0.0, thrust = 1.0))

        val entries = s.commandLog.snapshot()
        assertEquals(1, entries.size)
        assertEquals(CommandKind.SHIP_COMMAND, entries.single().kind)
        assertEquals("player", entries.single().playerId)
    }

    @Test
    fun `autopilot target is logged`() {
        val s = session()

        s.setAutopilotTarget(Coordinates(50, 50))

        assertEquals(CommandKind.AUTOPILOT_TARGET, s.commandLog.snapshot().single().kind)
    }

    @Test
    fun `startCombat is logged with the enemy id`() {
        val s = session()

        s.startCombat("enemy")

        val entry = s.commandLog.snapshot().single()
        assertEquals(CommandKind.COMBAT_START, entry.kind)
        assertTrue(entry.payload.contains("enemy"), "payload несёт цель боя")
    }

    @Test
    fun `turn start is logged`() {
        val s = session()

        s.startTurn()

        assertEquals(CommandKind.TURN_START, s.commandLog.snapshot().single().kind)
    }

    @Test
    fun `weapon target is logged with slot and ship`() {
        val s = session()
        s.startCombat("enemy")

        s.combatSetWeaponTarget(2, "enemy")

        val entries = s.commandLog.snapshot()
        val weapon = entries.last()
        assertEquals(CommandKind.WEAPON_TARGET, weapon.kind)
        assertTrue(weapon.payload.contains("\"slotIndex\":2"), "payload несёт слот")
        assertTrue(weapon.payload.contains("enemy"), "payload несёт цель")
    }

    @Test
    fun `clearing weapon targets is logged`() {
        val s = session()
        s.startCombat("enemy")
        s.combatSetWeaponTarget(0, "enemy")

        s.clearWeaponTargets()

        assertEquals(CommandKind.WEAPON_TARGETS_CLEAR, s.commandLog.snapshot().last().kind)
    }

    @Test
    fun `logged tick is the tick before mutation`() {
        val s = session()
        val tickBefore = s.state.tick

        s.applyCommand(ShipCommand(turn = 0.0, thrust = 1.0))

        assertEquals(
            tickBefore,
            s.commandLog.snapshot().single().tick,
            "тик записи — состояние ДО команды",
        )
    }

    @Test
    fun `sequence increments across different commands`() {
        val s = session()

        s.applyCommand(ShipCommand(turn = 0.0, thrust = 1.0))
        s.setAutopilotTarget(Coordinates(10, 10))
        s.startTurn()

        assertEquals(
            listOf(0L, 1L, 2L),
            s.commandLog.snapshot().map { it.sequence },
        )
    }

    @Test
    fun `failed command is not logged`() {
        val state = SystemState(systemId = "test_sys", ships = emptyMap())
        val s = SystemSession(map(), "ghost", state)

        val result = s.applyCommand(ShipCommand(turn = 0.0, thrust = 1.0))

        assertTrue(result is org.oncraft.core.errors.Result.Failure)
        assertEquals(0, s.commandLog.size(), "неудачная команда не попадает в лог")
    }

    @Test
    fun `all mutating combat methods log`() {
        val s = session()
        s.startCombat("enemy")

        s.combatSetWaypoint(Coordinates(5, 5))
        s.combatSetTarget("enemy")
        s.combatSetWeaponTarget(0, "enemy")
        s.clearWeaponTargets()

        val kinds = s.commandLog.snapshot().map { it.kind }
        assertTrue(CommandKind.COMBAT_WAYPOINT in kinds)
        assertTrue(CommandKind.COMBAT_TARGET in kinds)
        assertTrue(CommandKind.WEAPON_TARGET in kinds)
        assertTrue(CommandKind.WEAPON_TARGETS_CLEAR in kinds)
    }
}
