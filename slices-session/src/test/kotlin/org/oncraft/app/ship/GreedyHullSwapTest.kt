package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Смена корпуса: модули сохраняются по типу слота, а не по индексу.
 *
 * Дефект: `generateSlotsFromHull` сопоставлял старый и новый слот по `index`.
 * При смене корпуса индексы съезжают, и весь лоадаут уезжал в инвентарь,
 * хотя слоты того же типа есть — игрок не мог переодеться без ручной
 * перестановки каждого модуля.
 */
class GreedyHullSwapTest {

    private fun modules() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                "laser_mk1", "Laser", type = SlotType.WEAPON,
                weaponSpec = org.oncraft.blueprint.model.WeaponSpec(damage = 8, range = 200),
            )
        )
        register(ModuleBlueprint("engine_mk1", "Engine", type = SlotType.ENGINE))
        register(ModuleBlueprint("shield_mk1", "Shield", type = SlotType.SHIELD))
        register(ModuleBlueprint("reactor_mk1", "Reactor", type = SlotType.REACTOR))
    }

    /** Малый корпус: 2 оружия, 1 двигатель, 1 щит. */
    private fun smallHull() = HullBlueprint(
        id = "hull_mk1", name = "Small",
        baseHullHp = 200, baseShieldHp = 100, baseMass = 30, maxMass = 200,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.ENGINE, 2, 0, 1),
            SlotDef(SlotType.SHIELD, 3, 0, -1),
            SlotDef(SlotType.HULL, 4, 0, 0),
        ),
        image = null,
    )

    /** Большой корпус: индексы слотов ДРУГИЕ, но типы те же + лишние. */
    private fun bigHull() = HullBlueprint(
        id = "hull_mk2", name = "Big",
        baseHullHp = 300, baseShieldHp = 150, baseMass = 60, maxMass = 300,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.REACTOR, 0, 0, 0),
            SlotDef(SlotType.WEAPON, 1, -1, 0),
            SlotDef(SlotType.WEAPON, 2, 1, 0),
            SlotDef(SlotType.WEAPON, 3, 0, -1),
            SlotDef(SlotType.ENGINE, 4, -1, 1),
            SlotDef(SlotType.SHIELD, 5, 1, 1),
            SlotDef(SlotType.HULL, 6, 0, 0),
        ),
        image = null,
    )

    private fun shipWithSmallHull() = ShipInstance(
        id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = listOf(
            Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
            Slot(type = SlotType.WEAPON, index = 1, moduleId = "laser_mk1"),
            Slot(type = SlotType.ENGINE, index = 2, moduleId = "engine_mk1"),
            Slot(type = SlotType.SHIELD, index = 3, moduleId = "shield_mk1"),
            Slot(type = SlotType.HULL, index = 4, moduleId = "hull_mk1"),
        ),
    )

    @Test
    fun `modules follow their type when hull indexes shift`() {
        val result = ShipLoadoutService.installHull(
            ship = shipWithSmallHull(),
            // Корпус обязан лежать в трюме: installHull забирает его оттуда,
            // иначе тот же корпус оказался бы и на корабле, и в инвентаре.
            inventory = Inventory().add(
                org.oncraft.item.model.ItemInstance.single("bought", "hull_mk2"),
            ),
            hull = bigHull(),
            dock = DockingContext.Docked("loc", DockingKind.STATION),
            nowMs = 1L,
            modules = modules(),
        )

        assertNotNull(result, "смена корпуса должна пройти")

        val weapons = result.ship.slots.filter { it.type == SlotType.WEAPON }
        assertEquals(
            2, weapons.count { it.moduleId == "laser_mk1" },
            "оба лазера переехали на новые индексы, а не в инвентарь",
        )
        assertEquals(
            "engine_mk1",
            result.ship.slots.first { it.type == SlotType.ENGINE }.moduleId,
            "двигатель сохранился",
        )
        assertEquals(
            "shield_mk1",
            result.ship.slots.first { it.type == SlotType.SHIELD }.moduleId,
            "щит сохранился",
        )
    }

    @Test
    fun `same type modules keep their exact index when it matches`() {
        // Новый корпус с теми же индексами для оружия: позиция сохраняется.
        val sameIndex = HullBlueprint(
            id = "hull_mk1b", name = "Same",
            baseHullHp = 250, baseShieldHp = 100, baseMass = 30, maxMass = 200,
            allowOverload = true,
            providesSlots = listOf(
                SlotDef(SlotType.WEAPON, 0, -1, 0),
                SlotDef(SlotType.WEAPON, 1, 1, 0),
                SlotDef(SlotType.ENGINE, 2, 0, 1),
                SlotDef(SlotType.SHIELD, 3, 0, -1),
                SlotDef(SlotType.HULL, 4, 0, 0),
            ),
            image = null,
        )

        val result = ShipLoadoutService.installHull(
            ship = shipWithSmallHull(),
            inventory = Inventory().add(
                org.oncraft.item.model.ItemInstance.single("bought", "hull_mk1b"),
            ),
            hull = sameIndex,
            dock = DockingContext.Docked("loc", DockingKind.STATION),
            nowMs = 1L,
            modules = modules(),
        )

        assertNotNull(result)
        assertEquals("laser_mk1", result.ship.slots.first { it.index == 0 }.moduleId)
        assertEquals("laser_mk1", result.ship.slots.first { it.index == 1 }.moduleId)
    }

    @Test
    fun `modules that do not fit go to inventory, not lost`() {
        // Обратная замена: большой корпус → малый. Три оружия не влезут в два слота.
        val bigShip = ShipInstance(
            id = "s2", templateId = "starter_ship", name = "Ship", hullId = "hull_mk2",
            hullHp = 300, maxHullHp = 300, shieldHp = 150, maxShieldHp = 150,
            fuel = 20.0, maxFuel = 20.0, cargoCapacity = 300, speed = 1,
            slots = listOf(
                Slot(type = SlotType.WEAPON, index = 1, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON, index = 2, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON, index = 3, moduleId = "laser_mk1"),
                Slot(type = SlotType.ENGINE, index = 4, moduleId = "engine_mk1"),
                Slot(type = SlotType.SHIELD, index = 5, moduleId = "shield_mk1"),
                Slot(type = SlotType.HULL, index = 6, moduleId = "hull_mk2"),
            ),
        )

        val result = ShipLoadoutService.installHull(
            ship = bigShip,
            // Малый корпус должен лежать в трюме — его забирает installHull.
            inventory = Inventory().add(
                org.oncraft.item.model.ItemInstance.single("bought", "hull_mk1"),
            ),
            hull = smallHull(),
            dock = DockingContext.Docked("loc", DockingKind.STATION),
            nowMs = 1L,
            modules = modules(),
        )

        assertNotNull(result)
        val weaponsInstalled = result.ship.slots.count { it.type == SlotType.WEAPON && it.moduleId != null }
        assertEquals(2, weaponsInstalled, "в малый корпус влезают два оружия")
        assertTrue(
            result.inventory.totalCount("laser_mk1") >= 1,
            "третий лазер ушёл в инвентарь, а не пропал",
        )
    }
}
