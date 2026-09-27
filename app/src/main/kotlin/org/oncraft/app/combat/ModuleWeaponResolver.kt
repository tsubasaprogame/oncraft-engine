package org.oncraft.app.combat

import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.combat.model.ResolvedWeapon
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.ship.model.ShipInstance

/**
 * TD-20.1: реализация WeaponResolver через ModuleRegistry.
 *
 * :combat-engine не знает про :blueprint-engine — резолвер живёт тут, в :app.
 *
 * MVP: возвращает оружие из всех слотов с moduleId.
 * Post-MVP: проверять HP слота, энергопотребление, перезарядку.
 */
class ModuleWeaponResolver(
    private val moduleRegistry: ModuleRegistry
) : WeaponResolver {

    override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> {
        val result = mutableListOf<ResolvedWeapon>()
        for (slot in ship.slots) {
            val moduleId = slot.moduleId ?: continue
            val bp = moduleRegistry.get(moduleId) ?: continue
            val spec = bp.weaponSpec ?: continue
            result += ResolvedWeapon(
                slotIndex = slot.index,
                moduleId = moduleId,
                damage = spec.damage,
                range = spec.range,
                initiative = spec.initiative
            )
        }
        return result
    }
}
