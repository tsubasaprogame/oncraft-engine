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

/**
 * Регрессия: одно и то же оружие перенаводится на разные цели.
 *
 * Владелец: «сначала на одного, потом на другого и потом обратно —
 * у меня стакались орудия на противнике». Проверяем, что план хранит
 * **ровно одну** цель на слот, а не накапливает.
 */
class SingleSlotRetargetTest {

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
    fun `one slot keeps exactly one target after several retargets`() {
        val s = session()
        s.startCombat("enemyA")

        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(0, "enemyB")
        s.combatSetWeaponTarget(0, "enemyA")

        val plan = s.combatState!!.plans.getValue("player")

        assertEquals(1, plan.weaponTargets.size, "ровно одна запись на слот")
        assertEquals("enemyA", plan.weaponTargets[0])
    }

    @Test
    fun `two slots retargeted independently keep one entry each`() {
        val s = session()
        s.startCombat("enemyA")

        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(1, "enemyA")
        // Перенаводим только слот 0.
        s.combatSetWeaponTarget(0, "enemyB")

        val plan = s.combatState!!.plans.getValue("player")

        assertEquals(2, plan.weaponTargets.size)
        assertEquals("enemyB", plan.weaponTargets[0])
        assertEquals("enemyA", plan.weaponTargets[1])
    }

    @Test
    fun `null removes the entry instead of storing an empty target`() {
        val s = session()
        s.startCombat("enemyA")
        s.combatSetWeaponTarget(0, "enemyA")
        s.combatSetWeaponTarget(1, "enemyA")

        s.combatSetWeaponTarget(0, null)

        val plan = s.combatState!!.plans.getValue("player")
        assertEquals(1, plan.weaponTargets.size, "запись удалена, а не заменена на null")
        assertEquals("enemyA", plan.weaponTargets[1])
    }

    @Test
    fun `targeting all four slots at one enemy stores exactly four entries`() {
        val s = session()
        s.startCombat("enemyA")

        listOf(0, 1, 2, 3).forEach { s.combatSetWeaponTarget(it, "enemyA") }

        val plan = s.combatState!!.plans.getValue("player")
        assertEquals(4, plan.weaponTargets.size, "по одной записи на слот, не больше")
        assertEquals(setOf("enemyA"), plan.weaponTargets.values.toSet())
    }
}
