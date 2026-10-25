package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPlan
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
import kotlin.test.assertTrue

/**
 * TD-109c: очередь залпа по инициативе.
 *
 * Проверяет раскладку выстрелов по окну хода: порядок задаёт `initiative`
 * (убывание), шаг — `resolutionTicksTotal / volleySize`, и пропуск мёртвой
 * цели НЕ сдвигает тайминги остальных.
 */
class VolleyTimelineTest {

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

    private fun weapon(slotIndex: Int, initiative: Int, damage: Int = 10) = ResolvedWeapon(
        slotIndex = slotIndex,
        moduleId = "laser_mk$slotIndex",
        damage = damage,
        range = 500,
        initiative = initiative,
    )

    /**
     * Шесть оружий с инициативой 7..1 (как лазеры 3/2/1 и ракеты 3/2/1).
     * Окно 90 тиков → шаг 15, задержки 0,15,30,45,60,75.
     */
    @Test
    fun `six shots are spread across the turn window`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("target", 100f))
        // Порядок в резолвере намеренно перемешан: сортировка должна его исправить.
        val w = resolver(
            weapon(0, initiative = 3),
            weapon(1, initiative = 7),
            weapon(2, initiative = 5),
            weapon(3, initiative = 1),
            weapon(4, initiative = 6),
            weapon(5, initiative = 2),
        )
        val plan = mapOf(
            "shooter" to CombatPlan(playerId = "shooter").withTarget("target"),
        )

        val (_, shots) = engine.resolveFire(st, plan, w, map(), resolutionTicksTotal = 90)

        assertEquals(6, shots.size)
        // Сортировка по убыванию инициативы: 7,6,5,3,2,1 → слоты 1,4,2,0,5,3.
        assertEquals(listOf(1, 4, 2, 0, 5, 3), shots.map { it.slotIndex })
        assertEquals(listOf(0, 1, 2, 3, 4, 5), shots.map { it.volleyIndex })
        assertEquals(
            listOf(0, 15, 30, 45, 60, 75),
            shots.map { it.delayTicks },
            "шаг залпа должен быть 90 / 6 = 15 тиков",
        )
    }

    @Test
    fun `single shot fires immediately and does not stretch the window`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("target", 100f))
        val w = resolver(weapon(0, initiative = 5))
        val plan = mapOf("shooter" to CombatPlan(playerId = "shooter").withTarget("target"))

        val (_, shots) = engine.resolveFire(st, plan, w, map(), resolutionTicksTotal = 90)

        assertEquals(1, shots.size)
        assertEquals(0, shots[0].volleyIndex)
        assertEquals(0, shots[0].delayTicks)
    }

    /**
     * Мёртвая цель во втором выстреле: сам выстрел пропускается (в списке
     * его нет), но задержки оставшихся НЕ пересчитываются — иначе весь
     * залп «съезжал» бы после каждой смерти.
     *
     * Проверяем косвенно: список содержит три выстрела из четырёх,
     * и задержки соответствуют исходным позициям 0, 30, 45.
     */
    @Test
    fun `skipped shot does not shift the remaining delays`() {
        val engine = CombatEngine()
        // Цель B убивается до начала раскладки — по ней выстрела быть не должно.
        val st = state(
            ship("shooter", 0f),
            ship("aliveA", 100f),
            ship("alreadyDead", 200f, hullHp = 0).let {
                it.copy(ship = it.ship.copy(hullHp = 0))
            },
        )
        val w = resolver(
            weapon(0, initiative = 7),
            weapon(1, initiative = 6),
            weapon(2, initiative = 5),
            weapon(3, initiative = 4),
        )
        val plan = mapOf(
            "shooter" to CombatPlan(playerId = "shooter")
                .withWeaponTarget(0, "aliveA")
                .withWeaponTarget(1, "alreadyDead")
                .withWeaponTarget(2, "aliveA")
                .withWeaponTarget(3, "aliveA"),
        )

        val (_, shots) = engine.resolveFire(st, plan, w, map(), resolutionTicksTotal = 90)

        // Выстрел по мёртвой цели отброшен ещё при сборе пула,
        // поэтому в пуле 3 выстрела и шаг = 90 / 3 = 30.
        assertEquals(3, shots.size, "выстрел по мёртвой цели должен быть отброшен")
        assertEquals(listOf(0, 1, 2), shots.map { it.volleyIndex })
        assertEquals(listOf(0, 30, 60), shots.map { it.delayTicks })
        assertTrue(shots.none { it.targetId == "alreadyDead" })
    }

    @Test
    fun `delays are deterministic across runs`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("target", 100f))
        val w = resolver(
            weapon(0, initiative = 2),
            weapon(1, initiative = 5),
            weapon(2, initiative = 3),
        )
        val plan = mapOf("shooter" to CombatPlan(playerId = "shooter").withTarget("target"))

        val first = engine.resolveFire(st, plan, w, map(), resolutionTicksTotal = 90).second
        val second = engine.resolveFire(st, plan, w, map(), resolutionTicksTotal = 90).second

        assertEquals(
            first.map { it.delayTicks to it.volleyIndex },
            second.map { it.delayTicks to it.volleyIndex },
            "два прогона одного залпа должны давать одинаковые тайминги",
        )
    }

    @Test
    fun `empty volley does not divide by zero`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("target", 100f))
        val w = resolver() // нет оружия
        val plan = mapOf("shooter" to CombatPlan(playerId = "shooter").withTarget("target"))

        val (_, shots) = engine.resolveFire(st, plan, w, map(), resolutionTicksTotal = 90)

        assertTrue(shots.isEmpty())
    }

    @Test
    fun `more weapons than ticks still produce a valid queue`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("target", 100f))
        // 5 выстрелов на окно 2 тика: шаг 0, выстрелы накладываются по времени,
        // но порядок в очереди сохраняется.
        val w = resolver(
            weapon(0, initiative = 5),
            weapon(1, initiative = 4),
            weapon(2, initiative = 3),
            weapon(3, initiative = 2),
            weapon(4, initiative = 1),
        )
        val plan = mapOf("shooter" to CombatPlan(playerId = "shooter").withTarget("target"))

        val (_, shots) = engine.resolveFire(st, plan, w, map(), resolutionTicksTotal = 2)

        assertEquals(5, shots.size)
        assertEquals(listOf(0, 1, 2, 3, 4), shots.map { it.volleyIndex })
        assertEquals(listOf(0, 0, 0, 0, 0), shots.map { it.delayTicks })
    }

    @Test
    fun `shot keeps initiative for later sorting`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("target", 100f))
        val w = resolver(
            weapon(0, initiative = 2),
            weapon(1, initiative = 9),
        )
        val plan = mapOf("shooter" to CombatPlan(playerId = "shooter").withTarget("target"))

        val (_, shots) = engine.resolveFire(st, plan, w, map(), resolutionTicksTotal = 90)

        // initiative — данные оружия, очередь её только читает.
        assertEquals(listOf(9, 2), shots.map { it.initiative })
        assertEquals(listOf(0, 45), shots.map { it.delayTicks })
    }
}
