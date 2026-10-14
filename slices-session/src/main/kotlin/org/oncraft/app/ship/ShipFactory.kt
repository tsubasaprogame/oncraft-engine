package org.oncraft.app.ship

import org.oncraft.app.ship.ShipStatsRecomputer
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleRegistry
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
    templateRegistry: TemplateRegistry,
    modules: ModuleRegistry,
    hulls: HullRegistry,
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
    // TD-22-hull-slots: withSlots должен совпадать с hull_mk1.providesSlots (7 слотов).
    // 12 слотов → 7, лишние модули (shield_mk2, engine_mk2, shield_special, fuel, repair) убраны.
    val withSlots = if (base.slots.isEmpty()) {
        base.copy(
            hullId = "hull_mk1",
            slots = listOf(
                Slot(type = SlotType.WEAPON,  index = 0, x =  1, y =  0, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON,  index = 1, x = -1, y =  0, moduleId = "missile_mk1"),
                Slot(type = SlotType.SHIELD,  index = 2, x =  0, y =  1, moduleId = "shield_mk1"),
                Slot(type = SlotType.ENGINE,  index = 3, x =  1, y = -1, moduleId = "engine_mk1"),
                Slot(type = SlotType.REACTOR, index = 4, x =  0, y =  0),
                Slot(type = SlotType.SCANNER, index = 5, x = -1, y = -1, moduleId = "scanner_mk1"),
                Slot(type = SlotType.LOCATOR, index = 6, x =  1, y = -1, moduleId = "locator_mk1"),
            )
        )
    } else base

    // TD-22a/b: recompute — чтобы interactionRadius и scannerPercent были
    // рассчитаны из модулей, а не остались 0.
    val fallbackTemplate = ShipTemplate(
        id = "starter_ship",
        name = "Scout Mk I",
        description = "",
        hullHp = 100,
        shieldHp = 50,
        maxFuel = 20,
        cargoCapacity = 10,
        speed = 5
    )
    return ShipStatsRecomputer.recompute(
        ship = withSlots,
        newSlots = withSlots.slots,
        modules = modules,
        baseTemplate = template ?: fallbackTemplate,
        hull = hulls.get("hull_mk1"),
    )
}
