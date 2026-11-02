package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Slot
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.ShipTemplate

internal interface LoadoutRecalculator {
    fun recompute(
        ship: ShipInstance,
        newSlots: List<Slot>,
        modules: ModuleRegistry,
        baseTemplate: ShipTemplate?,
        hull: HullBlueprint?,
        overloadMode: String,
        instanceTemplateId: (String) -> String?,
    ): ShipInstance

    fun recomputeWithOverflow(
        ship: ShipInstance,
        newSlots: List<Slot>,
        modules: ModuleRegistry,
        baseTemplate: ShipTemplate?,
        hull: HullBlueprint?,
        overloadMode: String,
        greedyRemap: Boolean,
        instanceTemplateId: (String) -> String?,
    ): Pair<ShipInstance, List<ModuleOverflow>>
}

internal class ProductionLoadoutRecalculator : LoadoutRecalculator {
    override fun recompute(
        ship: ShipInstance,
        newSlots: List<Slot>,
        modules: ModuleRegistry,
        baseTemplate: ShipTemplate?,
        hull: HullBlueprint?,
        overloadMode: String,
        instanceTemplateId: (String) -> String?,
    ): ShipInstance = ShipStatsRecomputer.recomputeWithOverflow(
        ship, newSlots, modules, baseTemplate, hull, overloadMode,
        greedyRemap = false, instanceTemplateId = instanceTemplateId,
    ).first

    override fun recomputeWithOverflow(
        ship: ShipInstance,
        newSlots: List<Slot>,
        modules: ModuleRegistry,
        baseTemplate: ShipTemplate?,
        hull: HullBlueprint?,
        overloadMode: String,
        greedyRemap: Boolean,
        instanceTemplateId: (String) -> String?,
    ): Pair<ShipInstance, List<ModuleOverflow>> = ShipStatsRecomputer.recomputeWithOverflow(
        ship, newSlots, modules, baseTemplate, hull, overloadMode,
        greedyRemap, instanceTemplateId,
    )
}
