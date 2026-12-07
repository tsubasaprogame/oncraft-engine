package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPlan
import org.oncraft.combat.model.ResolvedWeapon
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.CelestialBody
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
 * SR2-модель наведения: у каждого орудия своя цель (решение 2026-10-21).
 *
 * Владелец проекта описал управление как в Space Rangers: в космосе выбираешь
 * свои гексы-оружия и назначаешь каждому цель. Модель `CombatPlan.weaponTargets`
 * (`slotIndex -> shipId`) существовала, но `resolveFire` её игнорировал —
 * все орудия стреляли в `plan.target`.
 */
class WeaponTargetsTest {

    private fun map(): StarSystem = StarSystem(
        id = "test_sys",
        name = "Test",
        description = "",
        starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000,
        height = 1000,
    )

    private fun ship(id: String, x: Float, hullHp: Int = 100): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id, templateId = "tpl", name = id,
            hullHp = hullHp, maxHullHp = hullHp, shieldHp = 0, maxShieldHp = 0,
        ),
        coordinates = Coordinates(x.toInt(), 0),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_PIRATE,
    )

    private fun state(vararg ships: ShipInSpace): SystemState =
        SystemState(systemId = "test_sys", ships = ships.associateBy { it.shipId })

    private fun resolver(vararg weapons: ResolvedWeapon): WeaponResolver =
        object : WeaponResolver {
            override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> = weapons.toList()
        }

    private fun weapon(slotIndex: Int, damage: Int = 10) = ResolvedWeapon(
        slotIndex = slotIndex, moduleId = "laser_mk1", damage = damage, range = 500,
    )

    @Test
    fun `each weapon shoots at its own target`() {
        val engine = CombatEngine()
        val st = state(
            ship("shooter", 0f),
            ship("enemyA", 10f),
            ship("enemyB", 20f),
        )
        val w = resolver(weapon(0), weapon(1))
        val plan = mapOf(
            "shooter" to CombatPlan(playerId = "shooter")
                .withWeaponTarget(0, "enemyA")
                .withWeaponTarget(1, "enemyB")
        )

        val (after, shots) = engine.resolveFire(st, plan, w, map())

        assertEquals(2, shots.size, "две пушки — два выстрела")
        assertEquals("enemyA", shots.first { it.slotIndex == 0 }.targetId)
        assertEquals("enemyB", shots.first { it.slotIndex == 1 }.targetId)
        assertEquals(90, after.findShip("enemyA")!!.ship.hullHp)
        assertEquals(90, after.findShip("enemyB")!!.ship.hullHp)
    }

    @Test
    fun `weapon without own target falls back to plan target`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("enemyA", 10f), ship("enemyB", 20f))
        val w = resolver(weapon(0), weapon(1))
        val plan = mapOf(
            "shooter" to CombatPlan(playerId = "shooter")
                .withTarget("enemyA")
                .withWeaponTarget(1, "enemyB")
        )

        val (_, shots) = engine.resolveFire(st, plan, w, map())

        assertEquals("enemyA", shots.first { it.slotIndex == 0 }.targetId, "без своей цели — общая")
        assertEquals("enemyB", shots.first { it.slotIndex == 1 }.targetId, "своя цель важнее")
    }

    @Test
    fun `weapon with neither target does not fire`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("enemyA", 10f))
        val w = resolver(weapon(0))
        val plan = mapOf("shooter" to CombatPlan(playerId = "shooter"))

        val (_, shots) = engine.resolveFire(st, plan, w, map())

        assertTrue(shots.isEmpty(), "нет цели — нет выстрела")
    }

    @Test
    fun `two weapons on the same target both fire`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("enemyA", 10f, hullHp = 100))
        val w = resolver(weapon(0), weapon(1, damage = 15))
        val plan = mapOf(
            "shooter" to CombatPlan(playerId = "shooter")
                .withWeaponTarget(0, "enemyA")
                .withWeaponTarget(1, "enemyA")
        )

        val (after, shots) = engine.resolveFire(st, plan, w, map())

        assertEquals(2, shots.size)
        assertEquals(75, after.findShip("enemyA")!!.ship.hullHp, "10 + 15 урона в одну цель")
    }

    @Test
    fun `weapon aimed at a dead target does not fire`() {
        val engine = CombatEngine()
        val dead = ship("enemyA", 10f, hullHp = 1).let {
            it.copy(ship = it.ship.copy(hullHp = 0))
        }
        val st = state(ship("shooter", 0f), dead, ship("enemyB", 20f))
        val w = resolver(weapon(0), weapon(1))
        val plan = mapOf(
            "shooter" to CombatPlan(playerId = "shooter")
                .withWeaponTarget(0, "enemyA")
                .withWeaponTarget(1, "enemyB")
        )

        val (_, shots) = engine.resolveFire(st, plan, w, map())

        assertEquals(1, shots.size, "мёртвая цель пропускается")
        assertEquals("enemyB", shots.single().targetId)
    }

    @Test
    fun `weapon aimed at a missing ship does not fire`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("enemyB", 20f))
        val w = resolver(weapon(0), weapon(1))
        val plan = mapOf(
            "shooter" to CombatPlan(playerId = "shooter")
                .withWeaponTarget(0, "ghost")
                .withWeaponTarget(1, "enemyB")
        )

        val (_, shots) = engine.resolveFire(st, plan, w, map())

        assertEquals(1, shots.size)
        assertEquals("enemyB", shots.single().targetId)
    }

    @Test
    fun `out of range weapon on its own target is skipped`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("far", 900f), ship("near", 10f))
        val short = ResolvedWeapon(slotIndex = 0, moduleId = "short", damage = 10, range = 50)
        val long = ResolvedWeapon(slotIndex = 1, moduleId = "long", damage = 10, range = 1000)
        val w = resolver(short, long)
        val plan = mapOf(
            "shooter" to CombatPlan(playerId = "shooter")
                .withWeaponTarget(0, "far")
                .withWeaponTarget(1, "far")
        )

        val (_, shots) = engine.resolveFire(st, plan, w, map())

        assertEquals(1, shots.size, "короткая пушка не достаёт")
        assertEquals(1, shots.single().slotIndex)
    }

    @Test
    fun `cleared plan keeps weapon targets between turns`() {
        val plan = CombatPlan(playerId = "p")
            .withWeaponTarget(0, "enemyA")
            .withTarget("enemyB")
            .withWaypoint(Coordinates(10, 10))
            .withReady(true)

        val cleared = plan.cleared()

        assertEquals("enemyA", cleared.weaponTargets[0], "наведение держится между ходами")
        assertEquals("enemyB", cleared.target)
        assertTrue(cleared.waypoints.isEmpty(), "waypoint сбрасывается")
    }

    @Test
    fun `removing a weapon target falls back to the shared target`() {
        val plan = CombatPlan(playerId = "p")
            .withTarget("enemyA")
            .withWeaponTarget(0, "enemyB")
            .withWeaponTarget(0, null)

        assertTrue(plan.weaponTargets.isEmpty(), "снятие цели убирает запись")
        assertEquals("enemyA", plan.target)
    }
}
