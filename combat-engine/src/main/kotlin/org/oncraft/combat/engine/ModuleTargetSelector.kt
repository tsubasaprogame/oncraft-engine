package org.oncraft.combat.engine

import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import java.lang.Math.floorMod

internal object ModuleTargetSelector {
    fun select(
        target: ShipInstance,
        moduleDurability: (String) -> Int?,
        tick: Long,
        shooterId: String,
        weaponSlotIndex: Int,
        actualTargetId: String,
        volleyIndex: Int,
    ): Int? {
        val candidates = target.slots.mapNotNull { slot ->
            if (slot.type == SlotType.HULL) return@mapNotNull null
            val instanceId = slot.moduleInstanceId ?: return@mapNotNull null
            val durability = moduleDurability(instanceId) ?: return@mapNotNull null
            if (durability > 0) slot.index else null
        }.sorted()
        if (candidates.isEmpty()) return null

        var hash = 17L
        hash = hash * 31L + tick
        shooterId.forEach { hash = hash * 31L + it.code }
        hash = hash * 31L + weaponSlotIndex
        actualTargetId.forEach { hash = hash * 31L + it.code }
        hash = hash * 31L + volleyIndex
        return candidates[floorMod(hash, candidates.size)]
    }
}
