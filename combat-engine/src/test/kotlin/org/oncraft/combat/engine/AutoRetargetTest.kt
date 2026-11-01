package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPlan
import org.oncraft.combat.model.ResolvedWeapon
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.entity.model.Coordinates
import org.oncraft.galaxy.model.StarSystem
import org.oncraft.ship.model.ShipInstance
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Автоперенаведение (`WeaponSpec.autoRetarget`, TD-20.4).
 *
 * ## Зачем это нужно
 *
 * Залп разрешается последовательно. Если союзник убил цель раньше,
 * чем дошла очередь оружия с `autoRetarget`, оно должно перевестись
 * на другого врага, а не потерять выстрел. Без флага поведение прежнее:
 * выстрел пропадает.
 *
 * ## Главный риск
 *
 * Два равноудалённых врага. Выбор должен быть **детерминированным**,
 * иначе реплей разойдётся при одинаковом состоянии боя.
 */
class AutoRetargetTest {

    private val map = StarSystem(id = "sys", name = "Test")

    private fun ship(id: String, faction: String, x: Int, hp: Int) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id,
            templateId = "scout",
            hullId = "hull_mk1",
            hullHp = hp,
            maxHullHp = 100,
        ),
        coordinates = Coordinates(x, 0),
        faction = faction,
    )

    private fun state(dead: Boolean): SystemState = SystemState(
        systemId = "sys",
        tick = 5,
        ships = listOf(
            ship("shooter", "player", 0, 100),
            ship("target", "pirate", 10, if (dead) 0 else 50),
            ship("backup", "pirate", 20, 50),
        ).associateBy { it.shipId },
    )

    private fun resolver(autoRetarget: Boolean): WeaponResolver = object : WeaponResolver {
        override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> = listOf(
            ResolvedWeapon(
                slotIndex = 0,
                moduleId = "laser_mk1",
                damage = 10,
                range = 100,
                accuracy = 100,
                autoRetarget = autoRetarget,
            ),
        )
    }

    private fun resolve(state: SystemState, autoRetarget: Boolean): SystemState {
        val plans = mapOf(
            "shooter" to CombatPlan(
                playerId = "shooter",
                target = "target",
                weaponTargets = mapOf(0 to "target"),
            ),
        )
        return CombatEngine().resolveFire(state, plans, resolver(autoRetarget), map).first
    }

    @Test
    fun `without flag a dead target loses the shot`() {
        val after = resolve(state(dead = true), autoRetarget = false)
        assertEquals(50, after.findShip("backup")!!.ship.hullHp, "выстрел не должен перенаводиться")
    }

    @Test
    fun `with flag the shot retargets to a living enemy`() {
        val after = resolve(state(dead = true), autoRetarget = true)
        assertTrue(
            after.findShip("backup")!!.ship.hullHp < 50,
            "выстрел не перенаведён на живого врага",
        )
    }

    @Test
    fun `alive target is hit without retargeting`() {
        val after = resolve(state(dead = false), autoRetarget = true)
        assertTrue(after.findShip("target")!!.ship.hullHp < 50, "не попал в живую цель")
        assertEquals(50, after.findShip("backup")!!.ship.hullHp, "задел постороннего")
    }

    @Test
    fun `draw between equal distances is deterministic`() {
        // Два равноудалённых врага: выбор должен быть одинаковым при повторе.
        val s = SystemState(
            systemId = "sys",
            tick = 5,
            ships = listOf(
                ship("shooter", "player", 0, 100),
                ship("target", "pirate", 0, 0),
                ship("alpha", "pirate", 10, 50),
                ship("beta", "pirate", 10, 50),
            ).associateBy { it.shipId },
        )
        val first = resolve(s, autoRetarget = true)
        val second = resolve(s, autoRetarget = true)
        val hpFirst = listOf("alpha", "beta").map { first.findShip(it)!!.ship.hullHp }
        val hpSecond = listOf("alpha", "beta").map { second.findShip(it)!!.ship.hullHp }
        assertEquals(hpFirst, hpSecond, "равные дистанции дали разный выбор")
    }

    @Test
    fun `friendly ships are not chosen as targets`() {
        // Перенаведение не должно задеть союзника.
        val s = SystemState(
            systemId = "sys",
            tick = 5,
            ships = listOf(
                ship("shooter", "player", 0, 100),
                ship("ally", "player", 5, 50),
                ship("target", "pirate", 10, 0),
            ).associateBy { it.shipId },
        )
        val after = resolve(s, autoRetarget = true)
        assertEquals(50, after.findShip("ally")!!.ship.hullHp, "перенаведение попало в союзника")
    }
}
