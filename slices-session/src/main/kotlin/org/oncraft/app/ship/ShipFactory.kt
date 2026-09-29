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
    // TD-20.1: стартовое оружие. Пока хардкод — потом через blueprint starter_ship.
    return if (base.slots.isEmpty()) {
        base.copy(
            slots = listOf(
                Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
                Slot(type = SlotType.ENGINE, index = 1)
            )
        )
    } else base
}
