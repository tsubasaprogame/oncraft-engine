package org.oncraft.app.ship

import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipFactory
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.ShipTemplate
import org.oncraft.template.model.TemplateRegistry

/**
 * TD-6c: фабрика стартового корабля. Перенесено из :app/Main.kt.
 */
fun createStarterShip(
    templateRegistry: TemplateRegistry
): ShipInstance {
    val template = templateRegistry.get("starter_ship")
        as? ShipTemplate
    val base = if (template != null) {
        ShipFactory.create(template, customName = "Scout Mk I")
    } else {
        ShipInstance(
            id = ShipFactory.newId(),
            templateId = "starter_ship",
            name = "Scout Mk I",
            hullHp = 100, maxHullHp = 100,
            shieldHp = 50, maxShieldHp = 50,
            fuel = 20.0, maxFuel = 20.0,
            cargoCapacity = 10, speed = 5,
            stats = emptyMap()
        )
    }
    // TD-52 Ф1b: ring 1 вокруг корпуса (6 слотов) для hex-рендера.
    // Корпус в (0,0) axial. Slots:
    //   (1,0), (-1,0)  — WEAPON ×2
    //   (0,1), (0,-1)  — SHIELD ×2
    //   (1,-1), (-1,1) — ENGINE ×2
    // TD-52 Ф3: ring 2 — 6 locked слотов с unlockCost 3000.
    return if (base.slots.isEmpty()) {
        base.copy(
            slots = listOf(
                // Ring 1 — unlocked.
                Slot(type = SlotType.WEAPON,  index = 0, x =  1, y =  0, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON,  index = 1, x = -1, y =  0),
                Slot(type = SlotType.SHIELD,  index = 2, x =  0, y =  1),
                Slot(type = SlotType.SHIELD,  index = 3, x =  0, y = -1),
                Slot(type = SlotType.ENGINE,  index = 4, x =  1, y = -1),
                Slot(type = SlotType.ENGINE,  index = 5, x = -1, y =  1),
                // Ring 2 — locked. TD-22: спец-слоты под новые модули.
                Slot(type = SlotType.HULL,           index = 6,  x =  2, y =  0, locked = true, unlockCost = 3000L),
                Slot(type = SlotType.SHIELD_SPECIAL, index = 7,  x = -2, y =  0, locked = true, unlockCost = 3000L),
                Slot(type = SlotType.FUEL,           index = 8,  x =  0, y =  2, locked = true, unlockCost = 3000L),
                Slot(type = SlotType.SCANNER,        index = 9,  x =  0, y = -2, locked = true, unlockCost = 3000L),
                Slot(type = SlotType.LOCATOR,        index = 10, x =  2, y = -2, locked = true, unlockCost = 3000L),
                Slot(type = SlotType.UTILITY,        index = 11, x = -2, y =  2, locked = true, unlockCost = 3000L),
            )
        )
    } else base
}
