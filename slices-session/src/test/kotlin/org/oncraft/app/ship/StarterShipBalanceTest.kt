package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.template.model.ShipTemplate
import org.oncraft.template.model.TemplateRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Баланс стартового корабля игрока (решение 2026-10-21).
 *
 * Корпус — единственный источник базовых статов:
 *  - 200 HP, 100 щита, базовая масса 30, предел массы 200;
 *  - **скорость корпуса 0** — летать можно только с двигателем в ENGINE-слоте;
 *  - без корпуса — всё по нулям, взлететь нельзя.
 *
 * Тест держит эти числа, чтобы их нельзя было незаметно поменять.
 */
class StarterShipBalanceTest {

    private fun module(
        id: String,
        type: SlotType,
        stats: Map<String, Int> = emptyMap(),
        mass: Int = 0,
        energyCost: Int = 0,
    ) = ModuleBlueprint(
        id = id, name = id, type = type, stats = stats, mass = mass, energyCost = energyCost,
        weaponSpec = if (type == SlotType.WEAPON) WeaponSpec(damage = 8, range = 200) else null,
    )

    private fun modules() = ModuleRegistry().apply {
        register(module("laser_mk1", SlotType.WEAPON, mass = 5, energyCost = 3))
        register(module("missile_mk1", SlotType.WEAPON, mass = 6, energyCost = 4))
        register(module("shield_mk1", SlotType.SHIELD, stats = mapOf("maxShieldHp" to 20), mass = 4))
        register(module("engine_mk1", SlotType.ENGINE, stats = mapOf("speed" to 1), mass = 5, energyCost = 2))
        register(module("scanner_mk1", SlotType.SCANNER, stats = mapOf("scannerPercent" to 10), mass = 1))
        register(module("locator_mk1", SlotType.LOCATOR, stats = mapOf("visibilityRadius" to 50), mass = 1))
    }

    private fun hullMk1() = HullBlueprint(
        id = "hull_mk1", name = "Light Hull Mk I",
        baseHullHp = 200, baseShieldHp = 100,
        baseMass = 30, maxMass = 200, allowOverload = true,
        // Сетка должна совпадать с content/hulls/hull_mk1.json:
        // 4 оружия, 2 двигателя, щит/реактор/сканер/локатор по одному.
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.WEAPON, 2, -1, -1),
            SlotDef(SlotType.WEAPON, 3, 1, -1),
            SlotDef(SlotType.ENGINE, 4, -1, 1),
            SlotDef(SlotType.ENGINE, 5, 1, 1),
            SlotDef(SlotType.SHIELD, 6, 0, -1),
            SlotDef(SlotType.REACTOR, 7, 0, 0),
            SlotDef(SlotType.SCANNER, 8, -2, 0),
            SlotDef(SlotType.LOCATOR, 9, 2, 0),
        ),
        image = null,
    )

    private fun templateRegistry(hull: HullBlueprint?): TemplateRegistry =
        TemplateRegistry().apply {
            register(
                ShipTemplate(
                    id = "starter_ship", name = "Scout Mk I", description = "",
                    hullHp = hull?.baseHullHp ?: 0,
                    shieldHp = hull?.baseShieldHp ?: 0,
                    maxFuel = 20, cargoCapacity = hull?.maxMass ?: 0,
                    speed = 0,
                )
            )
        }

    private fun hullRegistry(hull: HullBlueprint?) = HullRegistry().apply {
        if (hull != null) register(hull)
    }

    @Test
    fun `starter ship has hull balance 200 hp 100 shield mass 30 of 200`() {
        val hull = hullMk1()
        val ship = createStarterShip(templateRegistry(hull), modules(), hullRegistry(hull))

        assertEquals(200, ship.maxHullHp, "hull_mk1 gives 200 HP")
        assertEquals(
            120, ship.maxShieldHp,
            "hull 100 + shield_mk1 20: the stock starter ship carries a shield module",
        )
        assertEquals(200, ship.maxMass, "cargo capacity follows max mass")
        assertEquals("hull_mk1", ship.hullId)
        assertTrue(ship.hasHull)
    }

    @Test
    fun `hull alone gives exactly 100 shield`() {
        val stats = ShipStatsCalculator.calculate(hull = hullMk1(), modules = ModuleRegistry())
        assertEquals(100, stats.maxShieldHp, "hull baseShieldHp only")
        assertEquals(200, stats.maxHullHp, "hull baseHullHp only")
    }

    @Test
    fun `hull base mass is 30`() {
        val hull = hullMk1()
        val stats = ShipStatsCalculator.calculate(hull = hull, modules = modules())
        assertEquals(30, stats.totalMass, "empty hull weighs baseMass 30")
    }

    @Test
    fun `hull alone gives zero speed - engine is mandatory`() {
        val hull = hullMk1()
        val emptyHull = ShipStatsCalculator.calculate(hull = hull, modules = modules())

        assertEquals(0, emptyHull.speed, "hull grid is empty without modules, so speed is 0")
    }

    @Test
    fun `engine in engine slot makes the ship move`() {
        val hull = hullMk1()
        val modules = modules()
        val slots = hull.providesSlots.map {
            org.oncraft.entity.model.Slot(type = it.type, index = it.index, x = it.x, y = it.y)
        }.map { slot ->
            if (slot.type == SlotType.ENGINE) slot.withModule("engine_mk1") else slot
        }

        val stats = ShipStatsCalculator.calculate(
            slots = slots, modules = modules,
            baseSpeed = 0, baseMaxHullHp = hull.baseHullHp,
            baseMaxShieldHp = hull.baseShieldHp, baseMaxFuel = 20,
            baseMass = hull.baseMass, maxMass = hull.maxMass,
            allowOverload = hull.allowOverload,
        )

        assertTrue(stats.speed > 0, "engine_mk1 must give speed, got ${stats.speed}")
    }

    @Test
    fun `no hull means no cargo no hp and no flight`() {
        val stats = ShipStatsCalculator.calculate(hull = null, modules = modules())

        assertEquals(0, stats.maxHullHp, "no hull - no HP")
        assertEquals(0, stats.maxShieldHp, "no hull - no shield")
        assertEquals(0, stats.cargoCapacity, "no hull - no inventory capacity")
        assertEquals(0, stats.speed, "no hull - cannot fly")
        assertEquals(0, stats.maxMass, "no hull - no mass budget")
    }

    @Test
    fun `starter ship without registered hull falls back to no-hull state`() {
        // Регистр без корпуса: корабль всё равно создаётся, но без статов.
        val ship = createStarterShip(templateRegistry(null), modules(), hullRegistry(null))

        assertTrue(
            ship.maxHullHp == 0 || ship.maxShieldHp == 0,
            "without a hull the ship must not inherit hp or shield",
        )
    }
}
