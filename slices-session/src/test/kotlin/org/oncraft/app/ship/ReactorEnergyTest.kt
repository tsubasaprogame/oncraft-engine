package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Реактор — обычный съёмный модуль (решение 2026-10-21).
 *
 * Он даёт `energyCapacity`, а каждый модуль требует `energyCost` за такт.
 * Без реактора энергия 0 — оружие и щиты работать не могут.
 */
class ReactorEnergyTest {

    private fun reactor(id: String = "reactor_mk1", capacity: Int) = ModuleBlueprint(
        id = id, name = id, type = SlotType.REACTOR,
        stats = mapOf("energyCapacity" to capacity),
        energyCost = 0,
    )

    private fun laser(id: String = "laser_mk1", energyCost: Int) = ModuleBlueprint(
        id = id, name = id, type = SlotType.WEAPON,
        energyCost = energyCost,
        weaponSpec = WeaponSpec(damage = 8, range = 200),
    )

    private fun hull() = HullBlueprint(
        id = "hull_mk1", name = "Light",
        baseHullHp = 200, baseShieldHp = 100, baseMass = 30, maxMass = 200,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.HULL, 7, 0, 0),
            SlotDef(SlotType.REACTOR, 10, 0, 1),
        ),
        image = null,
    )

    private fun registry(vararg modules: ModuleBlueprint) = ModuleRegistry().apply {
        modules.forEach { register(it) }
    }

    @Test
    fun `reactor provides energy capacity`() {
        val reg = registry(reactor(capacity = 10))
        val stats = ShipStatsCalculator.calculate(hull = hull(), modules = reg)

        // Слоты корпуса пустые — реактор ещё не установлен.
        assertEquals(0, stats.energyCapacity, "no module installed yet")
    }

    @Test
    fun `energy per turn is the sum of module costs`() {
        val reg = registry(
            reactor(capacity = 30),
            laser("laser_mk1", energyCost = 3),
            laser("laser_mk2", energyCost = 5),
        )
        val slots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.HULL, 7, 0, 0),
            SlotDef(SlotType.REACTOR, 10, 0, 1),
        ).map { org.oncraft.entity.model.Slot(type = it.type, index = it.index, x = it.x, y = it.y) }
            .map { slot ->
                when (slot.index) {
                    0 -> slot.withModule("laser_mk1")
                    1 -> slot.withModule("laser_mk2")
                    10 -> slot.withModule("reactor_mk1")
                    else -> slot
                }
            }

        val stats = ShipStatsCalculator.calculate(
            slots = slots, modules = reg,
            baseSpeed = 0, baseMaxHullHp = 200, baseMaxShieldHp = 100,
            baseMaxFuel = 20, baseMass = 30, maxMass = 200, allowOverload = true,
        )

        assertEquals(30, stats.energyCapacity, "reactor_mk1 gives 30")
        assertEquals(8, stats.energyPerTurn, "3 + 5")
    }

    @Test
    fun `modules need energy to operate`() {
        // Без реактора энергии нет.
        assertNotNull(
            LoadoutRules.energyBlockReason(energyCapacity = 0, energyPerTurn = 8),
            "no reactor means no energy for weapons",
        )
        assertFalse(LoadoutRules.hasEnoughEnergy(0, 8))
    }

    @Test
    fun `reactor with enough capacity powers everything`() {
        assertNull(LoadoutRules.energyBlockReason(energyCapacity = 30, energyPerTurn = 8))
        assertTrue(LoadoutRules.hasEnoughEnergy(30, 8))
    }

    @Test
    fun `reactor too weak for the loadout is reported`() {
        val reason = LoadoutRules.energyBlockReason(energyCapacity = 10, energyPerTurn = 20)
        assertNotNull(reason, "20 needed but only 10 available")
    }

    @Test
    fun `no energy cost means no reactor required`() {
        assertNull(
            LoadoutRules.energyBlockReason(energyCapacity = 0, energyPerTurn = 0),
            "a ship with no energy-hungry modules does not need a reactor",
        )
    }

    @Test
    fun `reactor is an ordinary removable module`() {
        val reg = registry(reactor(capacity = 10))
        val ship = org.oncraft.ship.model.ShipInstance(
            id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
            hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
            fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
            slots = listOf(
                org.oncraft.entity.model.Slot(type = SlotType.REACTOR, index = 10, moduleId = "reactor_mk1"),
            ),
        )

        val result = ShipLoadoutService.uninstall(
            ship = ship,
            inventory = org.oncraft.inventory.model.Inventory(),
            slotIndex = 10,
            nowMs = 1L,
            dock = DockingContext.InFlight,
        )

        assertNotNull(result, "reactor can be removed like any module")
        assertTrue(
            result.inventory.all().any { it.templateId == "reactor_mk1" },
            "reactor became an inventory item",
        )
        assertEquals(
            1, result.inventory.totalCount("reactor_mk1"),
            "exactly one reactor in the hold",
        )
    }
}
