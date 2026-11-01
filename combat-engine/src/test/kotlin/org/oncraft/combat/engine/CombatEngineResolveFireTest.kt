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

    @Test
    fun `hull hit wears exactly one durable module without changing slots or shots`() {
        val bus = RecordingBus()
        val slots = listOf(
            org.oncraft.entity.model.Slot(
                type = org.oncraft.entity.model.SlotType.HULL,
                index = 0,
                moduleId = "hull_mk1",
                moduleInstanceId = "hull-instance",
            ),
            org.oncraft.entity.model.Slot(
                type = org.oncraft.entity.model.SlotType.SHIELD,
                index = 2,
                moduleId = "shield_mk1",
                moduleInstanceId = "shield-instance",
            ),
            org.oncraft.entity.model.Slot(
                type = org.oncraft.entity.model.SlotType.WEAPON,
                index = 4,
                moduleId = "laser_mk1",
                moduleInstanceId = "laser-instance",
            ),
        )
        val target = ship("target", 10f).let { it.copy(ship = it.ship.copy(slots = slots)) }
        val st = state(ship("shooter", 0f), target)
        val w = resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser_mk1", damage = 8, range = 200))

        val (after, shots) = CombatEngine(eventBus = bus).resolveFire(
            st,
            plan("shooter", "target"),
            w,
            map(),
            moduleDurability = { 20 },
        )

        val worn = bus.published.filterIsInstance<org.oncraft.event.model.ModulesWorn>().single()
        assertEquals("target", worn.shipId)
        assertEquals(1, worn.slotIndexes.size)
        assertTrue(worn.slotIndexes.single() in listOf(2, 4))
        assertEquals(8, worn.wearPerModule)
        assertEquals(st.tick, worn.tick)
        assertEquals(92, after.findShip("target")!!.ship.hullHp)
        assertEquals(slots, after.findShip("target")!!.ship.slots)
        assertEquals(1, shots.size)
        assertEquals(1, bus.published.filterIsInstance<WeaponFiredEvent>().size)
        assertEquals(1, bus.published.filterIsInstance<ProjectileHitEvent>().size)
    }

    @Test
    fun `miss does no module durability work`() {
        val bus = RecordingBus()
        val target = ship("target", 10f).let {
            it.copy(ship = it.ship.copy(slots = listOf(
                org.oncraft.entity.model.Slot(
                    type = org.oncraft.entity.model.SlotType.WEAPON,
                    index = 1,
                    moduleInstanceId = "module-instance",
                ),
            )))
        }
        val missTick = (0L..1000L).first {
            !HitRoll.hits(1, it, "shooter", 0, "target")
        }
        val st = state(ship("shooter", 0f), target).copy(tick = missTick)
        var lookups = 0

        val (after, shots) = CombatEngine(eventBus = bus).resolveFire(
            st,
            plan("shooter", "target"),
            resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser", damage = 8, range = 200, accuracy = 1)),
            map(),
            moduleDurability = { lookups++; 20 },
        )

        assertTrue(shots.isEmpty())
        assertEquals(0, lookups)
        assertEquals(100, after.findShip("target")!!.ship.hullHp)
        assertTrue(bus.published.filterIsInstance<org.oncraft.event.model.ModulesWorn>().isEmpty())
    }

    @Test
    fun `zero hull damage does no module durability work`() {
        val bus = RecordingBus()
        val target = ship("target", 10f).let {
            it.copy(ship = it.ship.copy(slots = listOf(
                org.oncraft.entity.model.Slot(
                    type = org.oncraft.entity.model.SlotType.WEAPON,
                    index = 1,
                    moduleInstanceId = "module-instance",
                ),
            )))
        }
        var lookups = 0

        val (after, shots) = CombatEngine(eventBus = bus).resolveFire(
            state(ship("shooter", 0f), target),
            plan("shooter", "target"),
            resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser", damage = 0, range = 200)),
            map(),
            moduleDurability = { lookups++; 20 },
        )

        assertEquals(1, shots.size)
        assertEquals(0, lookups)
        assertEquals(100, after.findShip("target")!!.ship.hullHp)
        assertTrue(bus.published.filterIsInstance<org.oncraft.event.model.ModulesWorn>().isEmpty())
    }

    @Test
    fun `legacy target keeps hull damage without module lookups or wear`() {
        val bus = RecordingBus()
        val target = ship("target", 10f).let {
            it.copy(ship = it.ship.copy(slots = listOf(
                org.oncraft.entity.model.Slot(
                    type = org.oncraft.entity.model.SlotType.WEAPON,
                    index = 1,
                    moduleId = "legacy-module",
                ),
            )))
        }
        var lookups = 0

        val (after, shots) = CombatEngine(eventBus = bus).resolveFire(
            state(ship("shooter", 0f), target),
            plan("shooter", "target"),
            resolver(ResolvedWeapon(slotIndex = 0, moduleId = "laser", damage = 8, range = 200)),
            map(),
            moduleDurability = { lookups++; 20 },
        )

        assertEquals(1, shots.size)
        assertEquals(0, lookups)
        assertEquals(92, after.findShip("target")!!.ship.hullHp)
        assertTrue(bus.published.filterIsInstance<org.oncraft.event.model.ModulesWorn>().isEmpty())
    }

    @Test
    fun `auto retarget wears a module on the actual target`() {
        val bus = RecordingBus()
        val deadTarget = ship("target", 10f, faction = "pirates", hullHp = 0)
        val backup = ship("backup", 20f, faction = "pirates").let {
            it.copy(ship = it.ship.copy(slots = listOf(
                org.oncraft.entity.model.Slot(
                    type = org.oncraft.entity.model.SlotType.SHIELD,
                    index = 3,
                    moduleInstanceId = "backup-shield",
                ),
            )))
        }
        val st = state(
            ship("shooter", 0f, faction = "player"),
            deadTarget,
            backup,
        )

        val (after, shots) = CombatEngine(eventBus = bus).resolveFire(
            st,
            plan("shooter", "target"),
            resolver(ResolvedWeapon(
                slotIndex = 0,
                moduleId = "laser",
                damage = 8,
                range = 200,
                autoRetarget = true,
            )),
            map(),
            moduleDurability = { if (it == "backup-shield") 20 else null },
        )

        val worn = bus.published.filterIsInstance<org.oncraft.event.model.ModulesWorn>().single()
        assertEquals("backup", worn.shipId)
        assertEquals(listOf(3), worn.slotIndexes)
        assertEquals(8, worn.wearPerModule)
        assertEquals(92, after.findShip("backup")!!.ship.hullHp)
        assertEquals("target", shots.single().targetId)
    }

    @Test
    fun `weapon knockback defaults to zero instead of deriving from damage`() {
        val bus = RecordingBus()
        val st = state(ship("shooter", 0f), ship("target", 10f))
        val weapon = resolver(
            ResolvedWeapon(slotIndex = 0, moduleId = "laser", damage = 1000, range = 200),
        )

        val (_, shots) = CombatEngine(eventBus = bus).resolveFire(st, plan("shooter", "target"), weapon, map())

        assertEquals(0f, shots.single().knockback)
        assertEquals(0f, bus.published.filterIsInstance<ProjectileHitEvent>().single().knockback)
    }

    @Test
    fun `confirmed shot and hit event carry explicit knockback and direction`() {
        val bus = RecordingBus()
        val st = state(ship("shooter", 2f), ship("target", 10f))
        val weapon = resolver(
            ResolvedWeapon(
                slotIndex = 0,
                moduleId = "mass_driver",
                damage = 1,
                range = 200,
                knockback = 7.5f,
            ),
        )

        val (_, shots) = CombatEngine(eventBus = bus).resolveFire(st, plan("shooter", "target"), weapon, map())

        val shot = shots.single()
        val hit = bus.published.filterIsInstance<ProjectileHitEvent>().single()
        assertEquals(7.5f, shot.knockback)
        assertEquals(7.5f, hit.knockback)
        assertEquals(shot.fromX, hit.fromX)
        assertEquals(shot.fromY, hit.fromY)
        assertEquals(shot.toX, hit.toX)
        assertEquals(shot.toY, hit.toY)
    }

    @Test
    fun `confirmed hit sink excludes queued shots skipped after overkill`() {
        val confirmed = mutableListOf<org.oncraft.combat.model.Shot>()
        val st = state(
            ship("a", 0f),
            ship("b", 0f),
            ship("target", 10f, hullHp = 5),
        )
        val weapon = resolver(
            ResolvedWeapon(
                slotIndex = 0,
                moduleId = "mass_driver",
                damage = 10,
                range = 200,
                knockback = 7f,
            ),
        )

        val (_, queued) = CombatEngine(confirmedHitSink = confirmed::add).resolveFire(
            st,
            plan("a", "target") + plan("b", "target"),
            weapon,
            map(),
        )

        assertEquals(2, queued.size)
        assertEquals(listOf("a"), confirmed.map { it.shooterId })
        assertEquals(7f, confirmed.single().knockback)
    }

    @Test
    fun `auto retarget hit event and confirmed callback share actual target and direction`() {
        val bus = RecordingBus()
        val confirmed = mutableListOf<org.oncraft.combat.model.Shot>()
        val st = state(
            ship("shooter", 0f, faction = "player"),
            ship("target", 10f, faction = "pirates", hullHp = 0),
            ship("backup", 20f, faction = "pirates"),
        )
        val weapon = resolver(
            ResolvedWeapon(
                slotIndex = 0,
                moduleId = "mass_driver",
                damage = 8,
                range = 200,
                autoRetarget = true,
                knockback = 7f,
            ),
        )

        val (after, _) = CombatEngine(eventBus = bus, confirmedHitSink = confirmed::add).resolveFire(
            st,
            plan("shooter", "target"),
            weapon,
            map(),
        )

        val hit = bus.published.filterIsInstance<ProjectileHitEvent>().single()
        val confirmedShot = confirmed.single()
        assertEquals("backup", hit.targetId)
        assertEquals(20f, hit.toX)
        assertEquals(0f, hit.toY)
        assertEquals(confirmedShot.targetId, hit.targetId)
        assertEquals(confirmedShot.fromX, hit.fromX)
        assertEquals(confirmedShot.fromY, hit.fromY)
        assertEquals(confirmedShot.toX, hit.toX)
        assertEquals(confirmedShot.toY, hit.toY)
        assertEquals(92, after.findShip("backup")!!.ship.hullHp)
    }
}
