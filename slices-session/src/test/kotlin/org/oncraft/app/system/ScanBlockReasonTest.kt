package org.oncraft.app.system

import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Причина, по которой сканирование невозможно (решение 2026-10-21).
 *
 * Владелец проекта попросил не раздувать меню: причина показывается одной
 * мигающей строкой сверху. Правило живёт в домене, чтобы ПКМ-меню и режим
 * сканера не расходились в формулировках.
 */
class ScanBlockReasonTest {

    private fun map() = StarSystem(
        id = "test_sys", name = "Test", description = "", starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000, height = 1000,
    )

    private fun shipAt(
        id: String,
        x: Int,
        scanner: Int = 0,
        shieldReduction: Int = 0,
    ): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "tpl", name = id).let { s ->
            s.copy(
                scannerPercent = scanner,
                interactionRadius = 200,
                stats = if (shieldReduction > 0) mapOf("damageReduction" to shieldReduction)
                else emptyMap(),
            )
        },
        coordinates = Coordinates(x, 100),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_PIRATE,
    )

    private fun session(vararg ships: ShipInSpace): SystemSession {
        val state = SystemState(systemId = "test_sys", ships = ships.associateBy { it.shipId })
        return SystemSession(map(), "player", state)
    }

    @Test
    fun `scan is allowed when scanner beats the shield`() {
        val s = session(
            shipAt("player", 100, scanner = 50),
            shipAt("enemy", 150, shieldReduction = 10),
        )

        assertNull(s.scanBlockReason("player", "enemy"))
    }

    @Test
    fun `weak scanner is reported with both values`() {
        val s = session(
            shipAt("player", 100, scanner = 10),
            shipAt("enemy", 150, shieldReduction = 40),
        )

        val reason = s.scanBlockReason("player", "enemy")

        assertNotNull(reason)
        assertEquals("не хватает мощности сканера (10 vs 40)", reason)
    }

    @Test
    fun `out of range is reported separately`() {
        val s = session(
            shipAt("player", 100, scanner = 99),
            shipAt("far", 900, shieldReduction = 0),
        )

        val reason = s.scanBlockReason("player", "far")

        assertNotNull(reason)
        assertEquals("не хватает дальности связи", reason)
    }

    @Test
    fun `missing target reports it`() {
        val s = session(shipAt("player", 100, scanner = 99))

        assertEquals("цель не найдена", s.scanBlockReason("player", "ghost"))
    }

    @Test
    fun `equal scanner and shield is a block`() {
        val s = session(
            shipAt("player", 100, scanner = 20),
            shipAt("enemy", 150, shieldReduction = 20),
        )

        // Правило строгое: нужно БОЛЬШЕ, чем щит.
        assertNotNull(s.scanBlockReason("player", "enemy"))
    }

    @Test
    fun `reason agrees with canScan`() {
        val blocked = session(
            shipAt("player", 100, scanner = 5),
            shipAt("enemy", 150, shieldReduction = 50),
        )
        val allowed = session(
            shipAt("player2", 100, scanner = 60),
            shipAt("enemy2", 150, shieldReduction = 50),
        )

        assertEquals(false, blocked.canScan("player", "enemy"))
        assertNotNull(blocked.scanBlockReason("player", "enemy"))
        assertEquals(true, allowed.canScan("player2", "enemy2"))
        assertNull(allowed.scanBlockReason("player2", "enemy2"))
    }
}
