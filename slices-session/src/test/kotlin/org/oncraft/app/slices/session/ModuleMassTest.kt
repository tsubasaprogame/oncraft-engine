package org.oncraft.app.slices.session

import org.oncraft.app.ship.ShipStatsRecomputer
import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.ShipTemplate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * TD-22-module-mass: mass calculation and massFactor from ShipStatsRecomputer.
 *
 * Test cases:
 *   - empty hull -> full massFactor (1.0)
 *   - 4 x mass=5 -> massFactor=0.829 (loadRatio=0.286)
 *   - strict mode caps at loadRatio=1.0
 *   - free mode allows overload with penalty
 *   - hull allowOverload=false caps at loadRatio=1.0
 */
class ModuleMassTest {

    private fun mk1Hull(allowOverload: Boolean = true) = HullBlueprint(
        id = "hull_mk1", name = "Test Hull",
        baseHullHp = 100, baseMass = 30, maxMass = 100,
        allowOverload = allowOverload,
        providesSlots = mk1Slots(), image = null
    )

    private fun mk3Hull() = HullBlueprint(
        id = "hull_mk3", name = "Heavy Hull",
        baseHullHp = 180, baseMass = 100, maxMass = 300,
        allowOverload = false,
        providesSlots = mk3Slots(), image = null
    )

    private fun mk1Slots() = listOf(
        SlotDef(SlotType.WEAPON, 0, 1, 0),
        SlotDef(SlotType.WEAPON, 1, -1, 0),
        SlotDef(SlotType.WEAPON, 2, 0, -1),
        SlotDef(SlotType.WEAPON, 3, 0, 1),
        SlotDef(SlotType.WEAPON, 4, 1, -1),
        SlotDef(SlotType.WEAPON, 5, -1, 1),
        SlotDef(SlotType.WEAPON, 6, 2, 0),
        SlotDef(SlotType.WEAPON, 7, -2, 0),
        SlotDef(SlotType.WEAPON, 8, 1, 1),
        SlotDef(SlotType.WEAPON, 9, -1, -1),
        SlotDef(SlotType.WEAPON, 10, 2, -1),
        SlotDef(SlotType.WEAPON, 11, -2, -1),
        SlotDef(SlotType.WEAPON, 12, 0, 2),
        SlotDef(SlotType.WEAPON, 13, 0, -2),
        SlotDef(SlotType.SHIELD, 14, 0, 2),
        SlotDef(SlotType.ENGINE, 15, 1, 1),
        SlotDef(SlotType.REACTOR, 16, -1, -1),
        SlotDef(SlotType.SCANNER, 17, 0, 0),
        SlotDef(SlotType.LOCATOR, 18, 1, -1)
    )

    private fun mk3Slots() = listOf(
        SlotDef(SlotType.WEAPON, 0, 1, 0),
        SlotDef(SlotType.WEAPON, 1, -1, 0),
        SlotDef(SlotType.WEAPON, 2, 0, 1),
        SlotDef(SlotType.WEAPON, 3, 0, -1),
        SlotDef(SlotType.WEAPON, 4, 1, -1),
        SlotDef(SlotType.WEAPON, 5, -1, 1),
        SlotDef(SlotType.WEAPON, 6, 2, 0),
        SlotDef(SlotType.WEAPON, 7, -2, 0),
        SlotDef(SlotType.WEAPON, 8, 1, 1),
        SlotDef(SlotType.WEAPON, 9, -1, -1),
        SlotDef(SlotType.WEAPON, 10, 2, -1),
        SlotDef(SlotType.WEAPON, 11, -2, -1),
        SlotDef(SlotType.WEAPON, 12, 0, 2),
        SlotDef(SlotType.WEAPON, 13, 0, -2),
        SlotDef(SlotType.WEAPON, 14, 1, 2),
        SlotDef(SlotType.WEAPON, 15, -1, 2),
        SlotDef(SlotType.WEAPON, 16, 2, 1),
        SlotDef(SlotType.WEAPON, 17, -2, 1),
        SlotDef(SlotType.WEAPON, 18, 2, -2),
        SlotDef(SlotType.WEAPON, 19, -2, 2),
        SlotDef(SlotType.WEAPON, 20, 3, 0),
        SlotDef(SlotType.WEAPON, 21, -3, 0),
        SlotDef(SlotType.WEAPON, 22, 0, 3),
        SlotDef(SlotType.WEAPON, 23, 0, -3),
        SlotDef(SlotType.WEAPON, 24, 1, 3),
        SlotDef(SlotType.WEAPON, 25, -1, 3),
        SlotDef(SlotType.WEAPON, 26, 3, 1),
        SlotDef(SlotType.WEAPON, 27, -3, 1),
        SlotDef(SlotType.WEAPON, 28, 3, -1),
        SlotDef(SlotType.WEAPON, 29, -3, -1),
        SlotDef(SlotType.WEAPON, 30, 1, -3),
        SlotDef(SlotType.WEAPON, 31, -1, -3),
        SlotDef(SlotType.WEAPON, 32, 2, 2),
        SlotDef(SlotType.WEAPON, 33, -2, 2),
        SlotDef(SlotType.WEAPON, 34, 2, -2),
        SlotDef(SlotType.WEAPON, 35, -2, -2),
        SlotDef(SlotType.WEAPON, 36, 3, 2),
        SlotDef(SlotType.WEAPON, 37, -3, 2),
        SlotDef(SlotType.WEAPON, 38, 3, -2),
        SlotDef(SlotType.WEAPON, 39, -3, -2),
        SlotDef(SlotType.WEAPON, 40, 2, 3),
        SlotDef(SlotType.WEAPON, 41, -2, 3),
        SlotDef(SlotType.WEAPON, 42, 2, -3),
        SlotDef(SlotType.WEAPON, 43, -2, -3),
        SlotDef(SlotType.WEAPON, 44, 3, 3),
        SlotDef(SlotType.WEAPON, 45, -3, 3),
        SlotDef(SlotType.WEAPON, 46, 3, -3),
        SlotDef(SlotType.WEAPON, 47, -3, -3),
        SlotDef(SlotType.WEAPON, 48, 4, 0),
        SlotDef(SlotType.WEAPON, 49, -4, 0),
        SlotDef(SlotType.SHIELD, 50, 0, -1),
        SlotDef(SlotType.SHIELD, 51, 0, 2),
        SlotDef(SlotType.ENGINE, 52, 0, 1),
        SlotDef(SlotType.REACTOR, 53, 0, 0),
        SlotDef(SlotType.SCANNER, 54, 1, -1),
        SlotDef(SlotType.LOCATOR, 55, -1, -1)
    )

    @Test
    fun `empty hull has full massFactor`() {
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = emptyList(),
            modules = registryWithMass(),
            baseTemplate = defaultTemplate(),
            hull = mk1Hull()
        )
        assertEquals(30, result.mass, "baseMass should be ship mass")
        assertEquals(1.0f, result.massFactor, 0.01f, "empty hull -> massFactor = 1.0")
        assertFalse(result.overloaded, "not overloaded")
    }

    @Test
    fun `4 modules mass5 reduce massFactor`() {
        // hull_mk1: baseMass=30, maxMass=100
        // 4 x 5 = 20, total = 50, loadRatio = (50-30)/(100-30) = 20/70 = 0.286
        // massFactor = 1.0 - 0.286 * 0.6 = 0.829
        val slots = listOf(
            Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
            Slot(type = SlotType.WEAPON, index = 1, moduleId = "laser_mk1"),
            Slot(type = SlotType.WEAPON, index = 2, moduleId = "laser_mk1"),
            Slot(type = SlotType.WEAPON, index = 3, moduleId = "laser_mk1"),
        )
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = slots,
            modules = registryWithMass(),
            baseTemplate = defaultTemplate(),
            hull = mk1Hull()
        )
        assertEquals(50, result.mass, "30 + 4*5 = 50")
        assertEquals(0.83f, result.massFactor, 0.01f, "loadRatio=0.286 -> massFactor~0.83")
        assertFalse(result.overloaded, "not overloaded")
    }

    @Test
    fun `strict mode caps massFactor at overload`() {
        // 14 x 5 = 70, total = 100 = maxMass, loadRatio = 1.0
        val slots = (0 until 14).map { i ->
            Slot(type = SlotType.WEAPON, index = i, moduleId = "laser_mk1")
        }
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = slots,
            modules = registryWithMass(),
            baseTemplate = defaultTemplate(),
            hull = mk1Hull(),
            overloadMode = "strict"
        )
        assertEquals(100, result.mass, "30 + 14*5 = 100")
        assertEquals(0.4f, result.massFactor, 0.01f, "loadRatio=1.0 -> massFactor=0.4")
        assertFalse(result.overloaded, "strict mode caps loadRatio, not overloaded")
    }

    @Test
    fun `free mode allows overload with penalty`() {
        // hull_mk3: baseMass=100, maxMass=300, allowOverload=false
        // free mode ignores allowOverload flag
        // 50 x 5 = 250, total = 350, overloaded!
        val slots = (0 until 50).map { i ->
            Slot(type = SlotType.WEAPON, index = i, moduleId = "laser_mk1")
        }
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = slots,
            modules = registryWithMass(),
            baseTemplate = defaultTemplate(),
            hull = mk3Hull(),
            overloadMode = "free"
        )
        assertEquals(350, result.mass, "100 + 50*5 = 350")
        assertTrue(result.overloaded, "350 > 300 = overloaded")
        // overload: ratio = 250/200 = 1.25, massFactor = 0.4 / 1.25^1.5 = 0.229
        assertTrue(result.massFactor < 0.3f, "overloaded -> massFactor < 0.3")
    }

    @Test
    fun `hull allowOverloadFalse caps massFactor but overloadedFlagIsTrue`() {
        // hull_mk3: baseMass=100, maxMass=300, allowOverload=false
        // 41 x 5 = 205, total = 305 > maxMass, but allowOverload=false -> cap at 300
        val slots = (0 until 41).map { i ->
            Slot(type = SlotType.WEAPON, index = i, moduleId = "laser_mk1")
        }
        val result = ShipStatsRecomputer.recompute(
            ship = baseShip(),
            newSlots = slots,
            modules = registryWithMass(),
            baseTemplate = defaultTemplate(),
            hull = mk3Hull()
        )
        assertEquals(305, result.mass, "actual total mass")
        // loadRatio = (305-100)/(300-100) = 1.025, but capped at 1.0
        // massFactor = 1.0 - 1.0 * 0.6 = 0.4
        assertEquals(0.4f, result.massFactor, 0.01f, "capped at 1.0 -> massFactor=0.4")
        // overloaded is based on totalMass > maxMass, regardless of allowOverload
        assertTrue(result.overloaded, "totalMass 305 > maxMass 300 = overloaded")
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

    private fun registryWithMass(): ModuleRegistry {
        return ModuleRegistry().apply {
            register(
                ModuleBlueprint(
                    id = "laser_mk1", name = "Laser Mk I", type = SlotType.WEAPON,
                    tier = 1, hp = 5, energyCost = 3,
                    stats = mapOf("damage" to 8, "range" to 200, "fireRate" to 1),
                    weaponSpec = WeaponSpec(
                        damage = 8, range = 200, fireRate = 1, projectileSpeed = 0,
                        initiative = 5, critSystemBias = 0.0, autoRetarget = false
                    ),
                    mass = 5,
                    basePrice = 100
                )
            )
        }
    }
}
