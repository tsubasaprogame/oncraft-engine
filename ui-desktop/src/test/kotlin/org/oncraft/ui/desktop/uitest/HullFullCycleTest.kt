package org.oncraft.ui.desktop.uitest

import org.oncraft.app.ship.DockingContext
import org.oncraft.app.ship.DockingKind
import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TD-211: полный цикл смены корпуса — путь, а не один экран.
 *
 * ## Зачем этот тест отдельно от UI-теста
 *
 * `ShipScreenHullUiTest` доказывает, что клик по корпусу доходит до
 * `onRemoveHull`. Но жалоба владельца была не про клик: корпус снимался,
 * а **надеть новый было нечем**. Проверка одного экрана это не ловит —
 * нужен весь путь: снятие → инвентарь → установка → новая сетка слотов.
 *
 * Здесь нет Compose: это доменная цепочка, которую вызывает UI. Если она
 * ломается, экран бессилен, сколько бы кнопок на нём ни было.
 */
class HullFullCycleTest {

    private fun hullMk1() = HullBlueprint(
        id = "hull_mk1", name = "Light Mk I",
        baseHullHp = 200, baseShieldHp = 100, baseMass = 30, maxMass = 200,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.ENGINE, 2, 0, 1),
            SlotDef(SlotType.REACTOR, 3, 0, 0),
            SlotDef(SlotType.HULL, 4, 0, 0),
        ),
        image = null,
    )

    private fun hullMk2() = HullBlueprint(
        id = "hull_mk2", name = "Heavy Mk II",
        baseHullHp = 300, baseShieldHp = 150, baseMass = 60, maxMass = 300,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.WEAPON, 2, 0, -1),
            SlotDef(SlotType.ENGINE, 3, -1, 1),
            SlotDef(SlotType.REACTOR, 4, 0, 0),
            SlotDef(SlotType.HULL, 5, 0, 0),
        ),
        image = null,
    )

    private fun modules() = org.oncraft.blueprint.model.ModuleRegistry().apply {
        register(
            org.oncraft.blueprint.model.ModuleBlueprint(
                "engine_mk1", "Engine", type = SlotType.ENGINE,
                stats = mapOf("speed" to 1), energyCost = 1,
            )
        )
        register(
            org.oncraft.blueprint.model.ModuleBlueprint(
                "laser_mk1", "Laser", type = SlotType.WEAPON,
                weaponSpec = org.oncraft.blueprint.model.WeaponSpec(damage = 8, range = 200),
                energyCost = 1,
            )
        )
    }

    private fun shipOnMk1() = ShipInstance(
        id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = listOf(
            org.oncraft.entity.model.Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
            org.oncraft.entity.model.Slot(type = SlotType.WEAPON, index = 1),
            org.oncraft.entity.model.Slot(type = SlotType.ENGINE, index = 2, moduleId = "engine_mk1"),
            org.oncraft.entity.model.Slot(type = SlotType.REACTOR, index = 3),
            org.oncraft.entity.model.Slot(type = SlotType.HULL, index = 4, moduleId = "hull_mk1"),
        ),
    )

    private val dock = DockingContext.Docked("earth", DockingKind.STATION)

    @Test
    fun `removing the hull returns modules and the hull itself to inventory`() {
        val result = org.oncraft.app.ship.ShipLoadoutService.removeHull(
            ship = shipOnMk1(),
            inventory = Inventory(),
            dock = dock,
            nowMs = 1L,
        )

        assertNotNull(result, "в доке снятие корпуса обязано работать")
        assertNull(result.ship.hullId, "корпус снят")
        assertEquals(0, result.ship.maxHullHp, "без корпуса всё по нулям")

        assertTrue(
            result.inventory.totalCount("hull_mk1") >= 1,
            "снятый корпус лежит в инвентаре — иначе его некуда деть",
        )
        assertTrue(
            result.inventory.totalCount("laser_mk1") >= 1,
            "модули со слотов вернулись в инвентарь",
        )
        assertTrue(
            result.inventory.totalCount("engine_mk1") >= 1,
            "двигатель тоже вернулся",
        )
    }

    @Test
    fun `hull cannot be removed in flight`() {
        val result = org.oncraft.app.ship.ShipLoadoutService.removeHull(
            ship = shipOnMk1(),
            inventory = Inventory(),
            dock = DockingContext.InFlight,
            nowMs = 1L,
        )

        assertNull(result, "в космосе корпус менять нельзя")
    }

    @Test
    fun `full cycle - remove old hull then fit a new one`() {
        // 1. Снимаем корпус — всё уезжает в трюм.
        val removed = org.oncraft.app.ship.ShipLoadoutService.removeHull(
            ship = shipOnMk1(),
            inventory = Inventory(),
            dock = dock,
            nowMs = 1L,
        )
        assertNotNull(removed, "шаг 1: снятие")

        // 2. В трюме появляется купленный ранее mk2.
        val withNewHull = removed.inventory.add(
            ItemInstance.single("bought-hull", "hull_mk2")
        )

        // 3. Ставим новый корпус — путь, которого НЕ БЫЛО в UI.
        val fitted = org.oncraft.app.ship.ShipLoadoutService.installHull(
            ship = removed.ship,
            inventory = withNewHull,
            hull = hullMk2(),
            dock = dock,
            nowMs = 2L,
            modules = modules(),
        )

        assertNotNull(fitted, "шаг 3: установка нового корпуса обязана работать")
        assertEquals("hull_mk2", fitted.ship.hullId, "корабль переодет")
        assertEquals(300, fitted.ship.maxHullHp, "характеристики от нового корпуса")

        assertTrue(
            fitted.inventory.totalCount("hull_mk1") >= 1,
            "старый корпус вернулся в трюм, а не исчез",
        )
    }

    @Test
    fun `hull fit is refused in flight`() {
        val shipless = shipOnMk1().copy(hullId = null, slots = emptyList())

        val result = org.oncraft.app.ship.ShipLoadoutService.installHull(
            ship = shipless,
            inventory = Inventory().add(ItemInstance.single("h", "hull_mk2")),
            hull = hullMk2(),
            dock = DockingContext.InFlight,
            nowMs = 1L,
            modules = modules(),
        )

        assertNull(result, "ставить корпус можно только в доке")
    }
}
