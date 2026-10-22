package org.oncraft.app.system

import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatState
import org.oncraft.combat.model.ResolvedWeapon
import org.oncraft.combat.model.WeaponResolver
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

/**
 * Разные оружия стреляют по разным целям (решение 2026-10-21).
 *
 * Владелец проекта: «дай возможность оружию стрелять по разным целям,
 * сейчас это только одна цель». Движок читал `weaponTargets`, но проверяем
 * всю цепочку: два вызова `combatSetWeaponTarget` с **разными** целями
 * не должны затирать друг друга.
 */
class WeaponTargetsSessionTest {

    private fun map() = StarSystem(
        id = "test_sys", name = "Test", description = "", starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000, height = 1000,
    )

    private fun ship(id: String, x: Int, hullHp: Int = 100): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id, templateId = "tpl", name = id,
            hullHp = hullHp, maxHullHp = hullHp, shieldHp = 0, maxShieldHp = 0,
        ),
        coordinates = Coordinates(x, 100),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_PIRATE,
    )

    private fun session(vararg ships: ShipInSpace): SystemSession {
        val state = SystemState(systemId = "test_sys", ships = ships.associateBy { it.shipId })
        return SystemSession(map(), "player", state)
    }

    private fun resolver(vararg weapons: ResolvedWeapon): WeaponResolver =
        object : WeaponResolver {
            override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> = weapons.toList()
        }

    private fun weapon(slot: Int) = ResolvedWeapon(
        slotIndex = slot, moduleId = "laser_mk1", damage = 10, range = 500,
    )

    @Test
    fun `assigning a second target keeps the first one`() {
        val s = session(ship("player", 0), ship("enemyA", 10), ship("enemyB", 20))
        s.startCombat("enemyA")

        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(1, "enemyB")

        val plan = s.combatState!!.plans.getValue("player")
        assertEquals("enemyA", plan.weaponTargets[0], "цель первого оружия не затёрта")
        assertEquals("enemyB", plan.weaponTargets[1])
        assertEquals(2, plan.weaponTargets.size)
    }

    @Test
    fun `each weapon damages its own target in one volley`() {
        val s = session(ship("player", 0), ship("enemyA", 10), ship("enemyB", 20))
        s.startCombat("enemyA")
        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(1, "enemyB")
        s.weaponResolver = resolver(weapon(0), weapon(1))

        val engine = org.oncraft.combat.engine.CombatEngine()
        val cs = s.combatState!!
        val (afterState, shots) = engine.resolveFire(
            systemState = s.state,
            plans = cs.plans,
            weaponResolver = s.weaponResolver,
            map = s.map,
        )

        assertEquals(2, shots.size)
        assertEquals("enemyA", shots.first { it.slotIndex == 0 }.targetId)
        assertEquals("enemyB", shots.first { it.slotIndex == 1 }.targetId)
        assertEquals(90, afterState.findShip("enemyA")!!.ship.hullHp)
        assertEquals(90, afterState.findShip("enemyB")!!.ship.hullHp)
    }

    @Test
    fun `removing one target leaves the other`() {
        val s = session(ship("player", 0), ship("enemyA", 10), ship("enemyB", 20))
        s.startCombat("enemyA")
        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(1, "enemyB")

        s.combatSetWeaponTarget(0, null)

        val plan = s.combatState!!.plans.getValue("player")
        assertEquals(null, plan.weaponTargets[0])
        assertEquals("enemyB", plan.weaponTargets[1])
    }

    @Test
    fun `shared target stays independent of per-weapon targets`() {
        val s = session(ship("player", 0), ship("enemyA", 10), ship("enemyB", 20))
        s.startCombat("enemyA")
        s.combatSetTarget("enemyA")
        s.combatSetWeaponTarget(1, "enemyB")

        val plan = s.combatState!!.plans.getValue("player")

        assertEquals("enemyA", plan.target, "общая цель не затёрта")
        assertEquals("enemyB", plan.weaponTargets[1])
    }

    @Test
    fun `targets survive a cleared plan`() {
        val s = session(ship("player", 0), ship("enemyA", 10), ship("enemyB", 20))
        s.startCombat("enemyA")
        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(1, "enemyB")

        // Очистка хода (как после такта): waypoints и ready сбрасываются,
        // наведение — нет.
        val cs = s.combatState!!
        val cleared = cs.withPlan(cs.plans.getValue("player").cleared())

        val plan = cleared.plans.getValue("player")
        assertEquals("enemyA", plan.weaponTargets[0])
        assertEquals("enemyB", plan.weaponTargets[1])
        assertEquals(CombatPhase.PLANNING, cs.phase)
    }

    @Test
    fun `clearing all weapon targets empties the map`() {
        val s = session(ship("player", 0), ship("enemyA", 10))
        s.startCombat("enemyA")
        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(1, "enemyA")

        s.clearWeaponTargets()

        val plan = s.combatState!!.plans.getValue("player")
        assertEquals(0, plan.weaponTargets.size)
    }
}
