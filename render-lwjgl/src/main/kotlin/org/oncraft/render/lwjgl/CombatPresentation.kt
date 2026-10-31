package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderSnapshot
import kotlin.math.hypot

data class CombatShipPresentation(
    val shipId: String,
    val hpFraction: Float,
    val shieldReductionPercent: Int,
)

data class CombatWeaponSlotPresentation(
    val slotIndex: Int,
    val moduleId: String,
    val range: Int,
    val armed: Boolean,
    val targetId: String?,
    val distance: Double?,
    val inRange: Boolean,
)

class CombatPresentation(snapshot: RenderSnapshot, armedSlots: Set<Int> = emptySet()) {
    val inCombat: Boolean = snapshot.combat != null

    val ships: List<CombatShipPresentation> = snapshot.ships.map { ship ->
        val hpFraction = if (ship.maxHullHp <= 0) {
            0f
        } else {
            (ship.hullHp.toFloat() / ship.maxHullHp).coerceIn(0f, 1f)
        }
        CombatShipPresentation(ship.id, hpFraction, ship.shieldReductionPercent)
    }

    val slots: List<CombatWeaponSlotPresentation>

    init {
        val player = snapshot.ships.firstOrNull { it.player }
        val shipsById = snapshot.ships.associateBy { it.id }
        val targetsBySlot = snapshot.combat?.weaponTargets.orEmpty().associateBy { it.slotIndex }
        slots = player?.weapons.orEmpty().sortedBy { it.slotIndex }.map { weapon ->
            val targetId = targetsBySlot[weapon.slotIndex]?.targetId ?: snapshot.combat?.sharedTargetId
            val target = targetId?.let(shipsById::get)
            val distance = if (player == null || target == null) {
                null
            } else {
                hypot(
                    (target.position.x - player.position.x).toDouble(),
                    (target.position.y - player.position.y).toDouble(),
                )
            }
            CombatWeaponSlotPresentation(
                slotIndex = weapon.slotIndex,
                moduleId = weapon.moduleId,
                range = weapon.range,
                armed = weapon.slotIndex in armedSlots,
                targetId = targetId,
                distance = distance,
                inRange = distance != null && distance <= weapon.range,
            )
        }
    }
}
