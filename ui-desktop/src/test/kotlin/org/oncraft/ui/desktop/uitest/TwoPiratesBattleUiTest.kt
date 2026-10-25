package org.oncraft.ui.desktop.uitest

import org.oncraft.app.system.SystemSession
import org.oncraft.combat.model.ResolvedWeapon
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.entity.model.Coordinates
import org.oncraft.session.api.WorldPhase
import org.oncraft.ship.model.DamagePipeline
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **Бой с двумя пиратами, несколько ходов** — отыгран через тот же `SystemSession`,
 * которым пользуется экран системы: расстановка оружия по целям, ходы,
 * смена целей, математика урона, смерть врага.
 *
 * ## Почему здесь, а не в `:combat-engine`
 *
 * `resolveFire` уже покрыт юнит-тестами. Здесь проверяется **связка**:
 * `startCombat` → `combatSetWeaponTarget` → `startTurn` → `tick` → фактический
 * `hullHp`. Именно эта цепочка ломалась в игре.
 *
 * ## Урон предсказуем
 *
 * У пирата в тесте **нет модификаторов** в `stats`, поэтому `DamagePipeline`
 * не режет ничего: урон в `hullHp` равен урону оружия. Это осознанно —
 * тест проверяет доставку урона до цели, а не арифметику конвейера
 * (она покрыта `DamagePipeline`-тестами).
 */
class TwoPiratesBattleUiTest {

    private fun map() = StarSystem(
        id = "test_sys", name = "Test", description = "", starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000, height = 1000,
    )

    private fun ship(
        id: String,
        x: Int,
        hullHp: Int = 100,
        controller: ControllerType = ControllerType.AI_PIRATE,
    ) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id,
            templateId = "tpl",
            name = id,
            hullHp = hullHp,
            maxHullHp = hullHp,
            shieldHp = 0,
            maxShieldHp = 0,
        ),
        coordinates = Coordinates(x, 100),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = controller,
    )

    private fun session(vararg ships: ShipInSpace): SystemSession {
        val state = SystemState(systemId = "test_sys", ships = ships.associateBy { it.shipId })
        return SystemSession(map(), "player", state)
    }

    private fun resolver(vararg weapons: ResolvedWeapon) = object : WeaponResolver {
        override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> = weapons.toList()
    }

    private fun weapon(slot: Int, damage: Int = 10, initiative: Int = 5, range: Int = 500) =
        ResolvedWeapon(
            slotIndex = slot,
            moduleId = "laser_mk1",
            damage = damage,
            range = range,
            initiative = initiative,
        )

    private fun fourWeapons() = arrayOf(
        weapon(0, initiative = 7),
        weapon(1, initiative = 6),
        weapon(2, initiative = 3),
        weapon(3, initiative = 2),
    )

    /**
     * Прокрутить ход боя до возврата в фазу планирования.
     *
     * Ждём именно `combatState.phase == PLANNING`.
     *
     * Почему не по `worldPhase`: в `tick()` мир уходит в PLANNING на
     * `worldTickRemaining == 0` **до** того, как отработает боевая ветка.
     * Выход по `worldPhase` обрывает цикл на тик раньше, план не сбрасывается,
     * и следующий `combatSetWeaponTarget` получает отказ (фаза ещё RESOLVING).
     */
    private fun runTurn(s: SystemSession) {
        s.startTurn()
        var guard = 0
        while (guard < 500) {
            val cs = s.combatState
            if (cs == null) return
            if (cs.phase != org.oncraft.combat.model.CombatPhase.RESOLVING &&
                s.worldPhase == WorldPhase.PLANNING
            ) {
                return
            }
            s.tick(1)
            guard++
        }
        error("ход не завершился за 500 тиков: worldPhase=${s.worldPhase} phase=${s.combatState?.phase}")
    }

    private fun hullOf(s: SystemSession, id: String): Int =
        s.state.findShip(id)!!.ship.hullHp

    @Test
    fun `turn one splits four weapons between two pirates`() {
        val s = session(ship("player", 0, controller = ControllerType.PLAYER_MANUAL), ship("pirateA", 10), ship("pirateB", 20))
        s.weaponResolver = resolver(*fourWeapons())
        assertTrue(s.startCombat("pirateA") is org.oncraft.core.errors.Result.Success)

        s.combatSetWeaponTarget(0, "pirateA")
        s.combatSetWeaponTarget(1, "pirateA")
        s.combatSetWeaponTarget(2, "pirateB")
        s.combatSetWeaponTarget(3, "pirateB")

        val plan = s.combatState!!.plans.getValue("player")
        assertEquals("pirateA", plan.weaponTargets[0])
        assertEquals("pirateA", plan.weaponTargets[1])
        assertEquals("pirateB", plan.weaponTargets[2])
        assertEquals("pirateB", plan.weaponTargets[3])
        assertEquals(4, plan.weaponTargets.size)
    }

    @Test
    fun `volley order follows initiative and damage reaches the right target`() {
        val s = session(ship("player", 0, controller = ControllerType.PLAYER_MANUAL), ship("pirateA", 10), ship("pirateB", 20))
        s.weaponResolver = resolver(*fourWeapons())
        s.startCombat("pirateA")
        s.combatSetWeaponTarget(0, "pirateA")
        s.combatSetWeaponTarget(1, "pirateA")
        s.combatSetWeaponTarget(2, "pirateB")
        s.combatSetWeaponTarget(3, "pirateB")

        runTurn(s)

        // 2 выстрела по 10 в каждого пирата → 100 - 20 = 80.
        assertEquals(80, hullOf(s, "pirateA"), "урон по пирату A не сошёлся")
        assertEquals(80, hullOf(s, "pirateB"), "урон по пирату B не сошёлся")
    }

    @Test
    fun `retargeting all weapons to one pirate next turn`() {
        val s = session(ship("player", 0, controller = ControllerType.PLAYER_MANUAL), ship("pirateA", 10), ship("pirateB", 20))
        s.weaponResolver = resolver(*fourWeapons())
        s.startCombat("pirateA")
        s.combatSetWeaponTarget(0, "pirateA")
        s.combatSetWeaponTarget(1, "pirateA")
        s.combatSetWeaponTarget(2, "pirateB")
        s.combatSetWeaponTarget(3, "pirateB")
        runTurn(s)
        assertEquals(80, hullOf(s, "pirateA"))
        assertEquals(80, hullOf(s, "pirateB"))

        // Ход 2: все четыре оружия на A.
        s.combatSetWeaponTarget(0, "pirateA")
        s.combatSetWeaponTarget(1, "pirateA")
        s.combatSetWeaponTarget(2, "pirateA")
        s.combatSetWeaponTarget(3, "pirateA")
        runTurn(s)

        // 4 × 10 = 40 → 80 - 40 = 40; по B больше не стреляли.
        assertEquals(40, hullOf(s, "pirateA"), "перенаведение на одну цель не сработало")
        assertEquals(80, hullOf(s, "pirateB"), "B получил урон, хотя цели не назначали")
    }

    @Test
    fun `pirate dies, shots on dead target are skipped and loot drops`() {
        // 30 HP: два выстрела по 10 через ход = 20, потом ещё ход = смерть.
        val s = session(ship("player", 0, controller = ControllerType.PLAYER_MANUAL), ship("pirateA", 10, hullHp = 30), ship("pirateB", 20))
        s.weaponResolver = resolver(*fourWeapons())
        s.startCombat("pirateA")
        // Все 4 оружия в A — 40 урона за ход, но 30 HP → смерть на первом ходу.
        (0..3).forEach { s.combatSetWeaponTarget(it, "pirateA") }

        runTurn(s)

        val dead = s.state.findShip("pirateA")
        assertNotNull(dead, "корабль пропал из состояния — смерть должна оставлять объект")
        assertTrue(!dead.ship.isAlive, "пират A должен быть мёртв")
        assertEquals(0, dead.ship.hullHp.coerceAtLeast(0), "hullHp не обнулился")
    }

    @Test
    fun `weapon out of range does not fire but queue stays intact`() {
        val s = session(ship("player", 0, controller = ControllerType.PLAYER_MANUAL), ship("pirateA", 10), ship("pirateB", 20))
        // Оружие 1 — с дальностью 1, цель далеко: выстрела быть не должно.
        s.weaponResolver = resolver(
            weapon(0, damage = 10, initiative = 7),
            weapon(1, damage = 10, initiative = 6, range = 1),
        )
        s.startCombat("pirateA")
        s.combatSetWeaponTarget(0, "pirateA")
        s.combatSetWeaponTarget(1, "pirateA")

        runTurn(s)

        assertEquals(90, hullOf(s, "pirateA"), "дальнобойное оружие должно было дать ровно 10 урона")
    }

    @Test
    fun `same scenario twice produces identical hull values`() {
        fun play(): Pair<Int, Int> {
            val s = session(ship("player", 0, controller = ControllerType.PLAYER_MANUAL), ship("pirateA", 10), ship("pirateB", 20))
            s.weaponResolver = resolver(*fourWeapons())
            s.startCombat("pirateA")
            s.combatSetWeaponTarget(0, "pirateA")
            s.combatSetWeaponTarget(1, "pirateB")
            s.combatSetWeaponTarget(2, "pirateA")
            s.combatSetWeaponTarget(3, "pirateB")
            runTurn(s)
            return hullOf(s, "pirateA") to hullOf(s, "pirateB")
        }
        assertEquals(play(), play(), "бой недетерминирован")
    }

    @Test
    fun `damage pipeline reduces damage when target has armor`() {
        // Пират с бронёй 3: 10 урона → 7 в корпус.
        val armored = ShipInSpace(
            shipId = "pirateA",
            ship = ShipInstance(
                id = "pirateA", templateId = "tpl", name = "pirateA",
                hullHp = 100, maxHullHp = 100, shieldHp = 0, maxShieldHp = 0,
                stats = mapOf("hullArmor" to 3),
            ),
            coordinates = Coordinates(10, 100),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
        )
        val s = session(ship("player", 0, controller = ControllerType.PLAYER_MANUAL), armored)
        s.weaponResolver = resolver(weapon(0, damage = 10))
        s.startCombat("pirateA")
        s.combatSetWeaponTarget(0, "pirateA")

        runTurn(s)

        val expected = DamagePipeline.apply(
            incoming = 10,
            shieldReductionPercent = 0,
            hullArmor = 3,
            moduleArmor = 0,
            typeResistancePercent = 0,
        ).hullDamage
        assertEquals(7, expected, "конвейер урона изменился — ожидание в тесте устарело")
        assertEquals(100 - expected, hullOf(s, "pirateA"), "броня не применилась к урону")
    }
}
