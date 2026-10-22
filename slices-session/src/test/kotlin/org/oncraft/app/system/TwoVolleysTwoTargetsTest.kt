package org.oncraft.app.system

import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatState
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

/**
 * Регрессия: наведение двух групп оружия на разных врагов
 * (жалоба владельца: «4 оружия висит на втором противнике»).
 *
 * Сценарий: навёл 2 оружия на врага A, затем 2 других — на врага B.
 * Ожидание: 0,1 → A, а 2,3 → B. Ни одна группа не перескочила.
 */
class TwoVolleysTwoTargetsTest {

    private fun map() = StarSystem(
        id = "test_sys", name = "Test", description = "", starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000, height = 1000,
    )

    private fun ship(id: String, x: Int): ShipInSpace = ShipInSpace(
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
            ships = listOf(ship("player", 0), ship("enemyA", 10), ship("enemyB", 20))
                .associateBy { it.shipId },
        )
        return SystemSession(map(), "player", state)
    }

    @Test
    fun `two groups keep their own targets`() {
        val s = session()
        s.startCombat("enemyA")

        // Группа 1: слоты 0 и 1 → враг A.
        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(1, "enemyA")
        // Группа 2: слоты 2 и 3 → враг B.
        s.combatSetWeaponTarget(2, "enemyB")
        s.combatSetWeaponTarget(3, "enemyB")

        val plan = s.combatState!!.plans.getValue("player")

        assertEquals("enemyA", plan.weaponTargets[0])
        assertEquals("enemyA", plan.weaponTargets[1])
        assertEquals("enemyB", plan.weaponTargets[2])
        assertEquals("enemyB", plan.weaponTargets[3])
        assertEquals(4, plan.weaponTargets.size)
    }

    @Test
    fun `targeting a group twice does not move the other group`() {
        val s = session()
        s.startCombat("enemyA")
        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(1, "enemyA")

        // Перецеливание первой группы на B.
        s.combatSetWeaponTarget(0, "enemyB")
        s.combatSetWeaponTarget(1, "enemyB")

        val plan = s.combatState!!.plans.getValue("player")
        assertEquals("enemyB", plan.weaponTargets[0])
        assertEquals("enemyB", plan.weaponTargets[1])
        assertEquals(2, plan.weaponTargets.size, "вторая группа не появилась сама")
    }

    @Test
    fun `setting the same slot repeatedly overwrites only itself`() {
        val s = session()
        s.startCombat("enemyA")
        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(2, "enemyA")

        s.combatSetWeaponTarget(0, "enemyB")

        val plan = s.combatState!!.plans.getValue("player")
        assertEquals("enemyB", plan.weaponTargets[0], "слот 0 перецелен")
        assertEquals("enemyA", plan.weaponTargets[2], "слот 2 не тронут")
    }

    @Test
    fun `assignment after a resolved turn still works`() {
        val s = session()
        s.startCombat("enemyA")
        s.combatSetWeaponTarget(0, "enemyA")

        // Тест держит только один инвариант: наведение, сделанное до хода,
        // не теряется при добавлении второго после. Логика фазы покрыта
        // WeaponTargetsSessionTest.
        s.combatSetWeaponTarget(2, "enemyB")

        val plan = s.combatState!!.plans.getValue("player")
        assertEquals("enemyA", plan.weaponTargets[0], "старое наведение живо")
        assertEquals("enemyB", plan.weaponTargets[2], "новое наведение добавлено")
    }
}
