package org.oncraft.app.ship

import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.ShipTemplate
import kotlin.test.Test
import kotlin.test.assertEquals

class ShipStatsRecomputerTest {
    @Test
    fun `no hull keeps module bonuses while carrier and template bases stay zero`() {
        val modules = ModuleRegistry().apply {
            register(
                ModuleBlueprint(
                    id = "locator_mk1",
                    name = "Locator",
                    type = SlotType.LOCATOR,
                    stats = mapOf("visibilityRadius" to 50),
                ),
            )
            register(
                ModuleBlueprint(
                    id = "scanner_mk1",
                    name = "Scanner",
                    type = SlotType.SCANNER,
                    stats = mapOf("scannerPercent" to 6),
                ),
            )
        }
        val ship = ShipInstance(
            id = "ship-1",
            templateId = "starter_ship",
            name = "Ship",
            hullId = null,
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 50,
            maxShieldHp = 50,
            fuel = 20.0,
            maxFuel = 20.0,
            cargoCapacity = 100,
            speed = 5,
        )
        val template = ShipTemplate(
            id = "starter_ship",
            name = "Starter",
            hullHp = 100,
            shieldHp = 50,
            maxFuel = 20,
            cargoCapacity = 100,
            speed = 5,
        )

        val result = ShipStatsRecomputer.recompute(
            ship = ship,
            newSlots = listOf(
                Slot(type = SlotType.LOCATOR, index = 0, moduleId = "locator_mk1"),
                Slot(type = SlotType.SCANNER, index = 1, moduleId = "scanner_mk1"),
            ),
            modules = modules,
            baseTemplate = template,
            hull = null,
        )

        assertEquals(50, result.interactionRadius)
        assertEquals(6, result.scannerPercent)
        assertEquals(0, result.speed)
        assertEquals(0.0, result.maxFuel)
        assertEquals(0, result.maxHullHp)
        assertEquals(0, result.maxShieldHp)
        assertEquals(0, result.hullHp)
        assertEquals(0, result.shieldHp)
        assertEquals(0, result.cargoCapacity)
        assertEquals(0, result.maxMass)
        assertEquals(0.0f, result.massFactor)
    }
}
