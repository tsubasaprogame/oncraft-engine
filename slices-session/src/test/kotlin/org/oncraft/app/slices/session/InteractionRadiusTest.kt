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
 * TD-22b: Interaction radius from locator modules.
 *
 * Decay formula (same as SHIELD_SPECIAL.damageReduction):
 *   Σ v_i × 0.5^(i-1), sorted descending.
 *
 * Test cases:
 *   - no locator  → 0
 *   - mk1 (50)    → 50
 *   - mk2 + mk1   → 100 + 50×0.5 = 125
 *   - mk3 + mk2 + mk1 → 150 + 100×0.5 + 50×0.25 = 212
 */
class InteractionRadiusTest {

    @Test
    fun `no locator gives zero interaction radius`() {
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = emptyList(),
            modules = emptyRegistry(),
            baseTemplate = defaultTemplate()
        )
        assertEquals(0, result.interactionRadius, "No locator → interactionRadius = 0")
    }

    @Test
    fun `mk1 locator gives 50 interaction radius`() {
        val slot = Slot(
            type = SlotType.LOCATOR,
            index = 0,
            x = 0,
            y = 0,
            locked = false,
            moduleId = "locator_mk1"
        )
        val registry = ModuleRegistry().apply {
            register(
                ModuleBlueprint(
                    id = "locator_mk1",
                    name = "Locator Mk I",
                    type = SlotType.LOCATOR,
                    tier = 1,
                    hp = 10,
                    energyCost = 2,
                    stats = mapOf("visibilityRadius" to 50),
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
        assertEquals(50, result.interactionRadius, "mk1 → interactionRadius = 50")
    }

    @Test
    fun `mk2 + mk1 gives 125 interaction radius`() {
        val slots = listOf(
            Slot(
                type = SlotType.LOCATOR, index = 0, x = 0, y = 0,
                locked = false, moduleId = "locator_mk2"
            ),
            Slot(
                type = SlotType.LOCATOR, index = 1, x = 0, y = 1,
                locked = false, moduleId = "locator_mk1"
            )
        )
        val registry = ModuleRegistry().apply {
            register(
                ModuleBlueprint(
                    id = "locator_mk2", name = "Locator Mk II", type = SlotType.LOCATOR,
                    tier = 2, hp = 15, energyCost = 3,
                    stats = mapOf("visibilityRadius" to 100),
                    image = null, basePrice = 300, weaponSpec = null
                )
            )
            register(
                ModuleBlueprint(
                    id = "locator_mk1", name = "Locator Mk I", type = SlotType.LOCATOR,
                    tier = 1, hp = 10, energyCost = 2,
                    stats = mapOf("visibilityRadius" to 50),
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
        // 100 + 50 * 0.5 = 125
        assertEquals(125, result.interactionRadius, "mk2+mk1 → interactionRadius = 125")
    }

    @Test
    fun `mk3 + mk2 + mk1 gives 212 interaction radius`() {
        val slots = listOf(
            Slot(
                type = SlotType.LOCATOR, index = 0, x = 0, y = 0,
                locked = false, moduleId = "locator_mk3"
            ),
            Slot(
                type = SlotType.LOCATOR, index = 1, x = 0, y = 1,
                locked = false, moduleId = "locator_mk2"
            ),
            Slot(
                type = SlotType.LOCATOR, index = 2, x = 0, y = 2,
                locked = false, moduleId = "locator_mk1"
            )
        )
        val registry = ModuleRegistry().apply {
            register(
                ModuleBlueprint(
                    id = "locator_mk3", name = "Locator Mk III", type = SlotType.LOCATOR,
                    tier = 3, hp = 20, energyCost = 4,
                    stats = mapOf("visibilityRadius" to 150),
                    image = null, basePrice = 500, weaponSpec = null
                )
            )
            register(
                ModuleBlueprint(
                    id = "locator_mk2", name = "Locator Mk II", type = SlotType.LOCATOR,
                    tier = 2, hp = 15, energyCost = 3,
                    stats = mapOf("visibilityRadius" to 100),
                    image = null, basePrice = 300, weaponSpec = null
                )
            )
            register(
                ModuleBlueprint(
                    id = "locator_mk1", name = "Locator Mk I", type = SlotType.LOCATOR,
                    tier = 1, hp = 10, energyCost = 2,
                    stats = mapOf("visibilityRadius" to 50),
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
        // 150 + 100 * 0.5 + 50 * 0.25 = 150 + 50 + 12.5 = 212.5 → 212
        assertEquals(212, result.interactionRadius, "mk3+mk2+mk1 → interactionRadius = 212")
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
