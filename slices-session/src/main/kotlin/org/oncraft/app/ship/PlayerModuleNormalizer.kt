package org.oncraft.app.ship

import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.SlotType
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance

fun normalizePlayerModules(
    player: PlayerState.Active,
    modules: ModuleRegistry,
): PlayerState.Active {
    var inventory = player.inventory.copy(installedInstanceIds = emptySet())

    fun normalizeShip(ship: ShipInstance): ShipInstance = ship.copy(
        slots = ship.slots.map { slot ->
            if (slot.type == SlotType.HULL || slot.isEmpty) return@map slot

            val instanceId = slot.moduleInstanceId ?: "${ship.id}:module:${slot.index}"
            val existing = inventory.find(instanceId)
            val templateId = existing?.templateId ?: slot.moduleId ?: return@map slot
            if (existing == null) {
                inventory = inventory.putInstalled(ItemInstance.single(instanceId, templateId))
            } else if (!inventory.isInstalled(instanceId)) {
                inventory = inventory.putInstalled(existing)
            }
            modules.get(templateId)?.let { blueprint ->
                inventory = inventory.initializeDurability(instanceId, blueprint.maxDurability)
            }
            slot.withModuleInstance(instanceId, templateId)
        },
    )

    return player.copy(
        ship = player.ship?.let(::normalizeShip),
        ships = player.ships.map(::normalizeShip),
        inventory = inventory,
    )
}
