package org.oncraft.app.slices.session

import org.oncraft.app.ship.ShipStatsRecomputer
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.ShipTemplate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * TD-22a: Scanner percent from scanner modules.
 *
 * Decay formula (same as locator + SHIELD_SPECIAL.damageReduction):
 *   Σ v_i × 0.5^i, sorted descending.
 *
 * Scanner values: mk1=6, mk2=11, mk3=15.
 *
 * Test cases:
 *   - no scanner    → 0
 *   - mk1 (6)       → 6
 *   - mk2 + mk1     → 11 + 6×0.5 = 14
 *   - mk3 + mk2 + mk1 → 16 + 11×0.5 + 6×0.25 = 23
 */
class ScannerPercentTest {

    @Test
    fun `no scanner gives zero scanner percent`() {
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = emptyList(),
            modules = emptyRegistry(),
            baseTemplate = defaultTemplate()
        )
        assertEquals(0, result.scannerPercent, "No scanner → scannerPercent = 0")
    }

    @Test
    fun `mk1 scanner gives 6 scanner percent`() {
        val slot = Slot(
            type = SlotType.SCANNER,
            index = 0,
            x = 0,
            y = 0,
            locked = false,
            moduleId = "scanner_mk1"
        )
        val registry = ModuleRegistry().apply {
            register(
                ModuleBlueprint(
                    id = "scanner_mk1",
                    name = "Scanner Mk I",
                    type = SlotType.SCANNER,
                    tier = 1,
                    hp = 10,
                    energyCost = 2,
                    stats = mapOf("scannerPercent" to 6),
                    image = null,
                    basePrice = 150,
                    weaponSpec = null
                )
            )
        }
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = listOf(slot),
            modules = registry,
            baseTemplate = defaultTemplate()
        )
        assertEquals(6, result.scannerPercent, "mk1 → scannerPercent = 6")
    }

    @Test
    fun `mk2 + mk1 gives 14 scanner percent`() {
        val slots = listOf(
            Slot(
                type = SlotType.SCANNER, index = 0, x = 0, y = 0,
                locked = false, moduleId = "scanner_mk2"
            ),
            Slot(
                type = SlotType.SCANNER, index = 1, x = 0, y = 1,
                locked = false, moduleId = "scanner_mk1"
            )
        )
        val registry = ModuleRegistry().apply {
            register(
                ModuleBlueprint(
                    id = "scanner_mk2", name = "Scanner Mk II", type = SlotType.SCANNER,
                    tier = 2, hp = 15, energyCost = 3,
                    stats = mapOf("scannerPercent" to 11),
                    image = null, basePrice = 300, weaponSpec = null
                )
            )
            register(
                ModuleBlueprint(
                    id = "scanner_mk1", name = "Scanner Mk I", type = SlotType.SCANNER,
                    tier = 1, hp = 10, energyCost = 2,
                    stats = mapOf("scannerPercent" to 6),
                    image = null, basePrice = 150, weaponSpec = null
                )
            )
        }
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = slots,
            modules = registry,
            baseTemplate = defaultTemplate()
        )
        // 11 + 6 * 0.5 = 14
        assertEquals(14, result.scannerPercent, "mk2+mk1 → scannerPercent = 14")
    }

    @Test
    fun `mk3 + mk2 + mk1 gives 23 scanner percent`() {
        val slots = listOf(
            Slot(
                type = SlotType.SCANNER, index = 0, x = 0, y = 0,
                locked = false, moduleId = "scanner_mk3"
            ),
            Slot(
                type = SlotType.SCANNER, index = 1, x = 0, y = 1,
                locked = false, moduleId = "scanner_mk2"
            ),
            Slot(
                type = SlotType.SCANNER, index = 2, x = 0, y = 2,
                locked = false, moduleId = "scanner_mk1"
            )
        )
        val registry = ModuleRegistry().apply {
            register(
                ModuleBlueprint(
                    id = "scanner_mk3", name = "Scanner Mk III", type = SlotType.SCANNER,
                    tier = 3, hp = 20, energyCost = 4,
                    stats = mapOf("scannerPercent" to 16),
                    image = null, basePrice = 500, weaponSpec = null
                )
            )
            register(
                ModuleBlueprint(
                    id = "scanner_mk2", name = "Scanner Mk II", type = SlotType.SCANNER,
                    tier = 2, hp = 15, energyCost = 3,
                    stats = mapOf("scannerPercent" to 11),
                    image = null, basePrice = 300, weaponSpec = null
                )
            )
            register(
                ModuleBlueprint(
                    id = "scanner_mk1", name = "Scanner Mk I", type = SlotType.SCANNER,
                    tier = 1, hp = 10, energyCost = 2,
                    stats = mapOf("scannerPercent" to 6),
                    image = null, basePrice = 150, weaponSpec = null
                )
            )
        }
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = slots,
            modules = registry,
            baseTemplate = defaultTemplate()
        )
        // 16 + 11 * 0.5 + 6 * 0.25 = 16 + 5.5 + 1.5 = 23.0 → 23
        assertEquals(23, result.scannerPercent, "mk3+mk2+mk1 → scannerPercent = 23")
    }

    private fun baseShip(): ShipInstance {
        return ShipInstance(
            id = "test-ship",
            templateId = "scout_mk1",
            name = "Test Ship",
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 50,
            maxShieldHp = 50,
            fuel = 20.0,
            maxFuel = 20.0,
            cargoCapacity = 10,
            speed = 5,
            interactionRadius = 0,
            scannerPercent = 0,
            stats = emptyMap(),
            slots = emptyList()
        )
    }

    private fun defaultTemplate(): ShipTemplate {
        return ShipTemplate(
            id = "scout_mk1",
            name = "Scout Mk I",
            description = "Starter scout ship",
            hullHp = 100,
            shieldHp = 50,
            maxFuel = 20,
            cargoCapacity = 10,
            speed = 5
        )
    }

    private fun emptyRegistry(): ModuleRegistry {
        return ModuleRegistry()
    }
}
