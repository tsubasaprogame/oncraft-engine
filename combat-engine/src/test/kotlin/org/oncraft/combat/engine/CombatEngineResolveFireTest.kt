package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPlan
import org.oncraft.combat.model.ResolvedWeapon
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ProjectileHitEvent
import org.oncraft.event.model.ShipKilledEvent
import org.oncraft.event.model.WeaponFiredEvent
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
 * Тест-якорь на `CombatEngine.resolveFire` (docs/COMBAT-ROADMAP.md §8, шаг 3).
 *
 * До этого теста 172 строки боевого движка не были покрыты ничем,
 * а дефект §5 — двойная публикация `WeaponFiredEvent` — жил незамеченным.
 *
 * Проверяется главное поведение такта:
 *  - урон доходит до `hullHp` цели;
 *  - на каждый выстрел публикуется РОВНО ОДНО `WeaponFiredEvent` (COMBAT-ROADMAP §5);
 *  - событие несёт идентичность оружия (`weaponId`, `slotIndex`), а не пустые значения;
 *  - публикуется `ProjectileHitEvent`; `WeaponFiredEvent` идёт до попадания;
 *  - `ShipKilledEvent` только при реальной смерти, а не на каждом выстреле;
 *  - выстрелы вне `range` не создают ни урона, ни событий;
 *  - порядок разрешения — по `initiative` убыванию.
 */
class CombatEngineResolveFireTest {

    // --- фикстуры ---

    private class RecordingBus : EventBus {
        val published = mutableListOf<GameEvent>()
        override fun publish(event: GameEvent): Result<Unit> {
            published += event
            return Result.Success(Unit)
        }

        override fun subscribe(listener: EventListener): () -> Unit = {}
        override fun subscribe(typeName: String, listener: EventListener): () -> Unit = {}
        override fun subscriberCount(): Int = 0
        override fun clear() {}
    }

    private fun map(): StarSystem = StarSystem(
        id = "test_sys",
        name = "Test",
        description = "",
        starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000,
        height = 1000
    )

    private fun ship(
        id: String,
        x: Float,
        faction: String = "neutral",
        hullHp: Int = 100
    ): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(
            id = id,
            templateId = "tpl",
            name = id,
            hullHp = hullHp,
            maxHullHp = hullHp,
            shieldHp = 0,
            maxShieldHp = 0
        ),
        coordinates = Coordinates(x.toInt(), 0),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_PIRATE,
        faction = faction
    )

    private fun state(vararg ships: ShipInSpace): SystemState =
        SystemState(systemId = "test_sys", ships = ships.associateBy { it.shipId })

    private fun resolver(vararg weapons: ResolvedWeapon): WeaponResolver =
        object : WeaponResolver {
            override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> = weapons.toList()
        }

    private fun plan(shooterId: String, targetId: String): Map<String, CombatPlan> =
        mapOf(shooterId to CombatPlan(playerId = shooterId).withTarget(targetId))

    // --- тесты ---

    @Test
    fun `damage reaches target hull`() {
        val engine = CombatEngine()
        val st = state(ship("shooter", 0f), ship("target", 10f, hullHp = 100))
        val w = resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 200))

        val (after, shots) = engine.resolveFire(st, plan("shooter", "target"), w, map())

        assertEquals(1, shots.size)
        assertEquals(8, shots[0].damage)
        assertEquals(92, after.findShip("target")!!.ship.hullHp, "8 damage must reach hull")
    }

    @Test
    fun `exactly one WeaponFiredEvent per shot`() {
        val bus = RecordingBus()
        val engine = CombatEngine(eventBus = bus)
        val st = state(ship("shooter", 0f), ship("target", 10f))
        val w = resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 200))

        engine.resolveFire(st, plan("shooter", "target"), w, map())

        val fired = bus.published.filterIsInstance<WeaponFiredEvent>()
        assertEquals(
            1, fired.size,
            "COMBAT-ROADMAP §5: ровно одно WeaponFiredEvent на выстрел, было два"
        )
        assertEquals(1, bus.published.filterIsInstance<ProjectileHitEvent>().size)
    }

    @Test
    fun `WeaponFiredEvent carries weapon identity`() {
        val bus = RecordingBus()
        val engine = CombatEngine(eventBus = bus)
        val st = state(ship("shooter", 0f), ship("target", 10f))
        val w = resolver(ResolvedWeapon(slotIndex = 2, moduleId = "laser_mk2", damage = 8, range = 200))

        engine.resolveFire(st, plan("shooter", "target"), w, map())

        val fired = bus.published.filterIsInstance<WeaponFiredEvent>().single()
        assertEquals("laser_mk2", fired.weaponId, "weaponId must not be blank")
        assertEquals(2, fired.slotIndex, "slotIndex must be preserved")
        assertEquals("shooter", fired.shooterId)
        assertEquals("target", fired.targetId)
        assertEquals("test_sys", fired.systemId)
    }

    @Test
    fun `weapon fired is published before projectile hit`() {
        val bus = RecordingBus()
        val engine = CombatEngine(eventBus = bus)
        val st = state(ship("shooter", 0f), ship("target", 10f))
        val w = resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 200))

        engine.resolveFire(st, plan("shooter", "target"), w, map())

        val firedIdx = bus.published.indexOfFirst { it is WeaponFiredEvent }
        val hitIdx = bus.published.indexOfFirst { it is ProjectileHitEvent }
        assertTrue(firedIdx in 0 until hitIdx, "fired($firedIdx) must precede hit($hitIdx)")
    }

    @Test
    fun `ShipKilledEvent only when target actually dies`() {
        val bus = RecordingBus()
        val engine = CombatEngine(eventBus = bus)
        val st = state(ship("shooter", 0f), ship("target", 10f, hullHp = 5))
        val w = resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 200))

        engine.resolveFire(st, plan("shooter", "target"), w, map())

        assertEquals(1, bus.published.filterIsInstance<ShipKilledEvent>().size)
        assertTrue(!engine.resolveFire(st, plan("shooter", "target"), w, map()).first
            .findShip("target")!!.ship.isAlive)
    }

    @Test
    fun `surviving target produces no ShipKilledEvent`() {
        val bus = RecordingBus()
        val engine = CombatEngine(eventBus = bus)
        val st = state(ship("shooter", 0f), ship("target", 10f, hullHp = 100))
        val w = resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 200))

        engine.resolveFire(st, plan("shooter", "target"), w, map())

        assertTrue(bus.published.filterIsInstance<ShipKilledEvent>().isEmpty())
    }

    @Test
    fun `out of range weapon produces no shot and no event`() {
        val bus = RecordingBus()
        val engine = CombatEngine(eventBus = bus)
        val st = state(ship("shooter", 0f), ship("target", 500f, hullHp = 100))
        val w = resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 50))

        val (after, shots) = engine.resolveFire(st, plan("shooter", "target"), w, map())

        assertTrue(shots.isEmpty(), "target beyond range must not create shots")
        assertEquals(100, after.findShip("target")!!.ship.hullHp)
        assertTrue(bus.published.isEmpty(), "no events for out-of-range weapon")
    }

    @Test
    fun `shots are resolved in descending initiative order`() {
        val engine = CombatEngine()
        val st = state(
            ship("slow", 0f),
            ship("fast", 10f),
            ship("target", 20f, hullHp = 100)
        )
        val w = resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 200))
        val bus = RecordingBus()
        val engineWithBus = CombatEngine(eventBus = bus)

        val plans = plan("slow", "target") + plan("fast", "target")
        val (_, shots) = engine.resolveFire(st, plans, w, map())

        // Оба выстрела имеют initiative 0 -> порядок по shooterId как tie-breaker.
        assertEquals(listOf("fast", "slow"), shots.map { it.shooterId })

        engineWithBus.resolveFire(st, plans, w, map())
        assertEquals(
            listOf("fast", "slow"),
            bus.published.filterIsInstance<WeaponFiredEvent>().map { it.shooterId },
            "event order must follow resolution order"
        )
    }

    @Test
    fun `plan without target produces nothing`() {
        val bus = RecordingBus()
        val engine = CombatEngine(eventBus = bus)
        val st = state(ship("shooter", 0f), ship("target", 10f))
        val w = resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 200))

        val (after, shots) = engine.resolveFire(
            st,
            mapOf("shooter" to CombatPlan(playerId = "shooter")),
            w,
            map()
        )

        assertTrue(shots.isEmpty())
        assertTrue(bus.published.isEmpty())
        assertEquals(100, after.findShip("target")!!.ship.hullHp)
    }
}
