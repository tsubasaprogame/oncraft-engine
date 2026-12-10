package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderSnapshot
import kotlin.math.hypot

data class CombatRgba(
    val red: Float,
    val green: Float,
    val blue: Float,
    val alpha: Float,
)

enum class CombatPresentationColor(val rgba: CombatRgba) {
    SELECTED(CombatRgba(1f, 0.82f, 0.2f, 1f)),
    ARMED(CombatRgba(0.25f, 1f, 0.4f, 1f)),
    IN_RANGE(CombatRgba(0.15f, 0.85f, 1f, 1f)),
    OUT_OF_RANGE(CombatRgba(0.55f, 0.58f, 0.62f, 1f)),
}

data class CombatHullPanelPresentation(
    val shipId: String,
    val currentHp: Int,
    val maxHp: Int,
) {
    val text: String get() = "$currentHp / $maxHp"
}

data class CombatHudPresentation(
    val player: CombatHullPanelPresentation?,
    val target: CombatHullPanelPresentation?,
    val turnText: String?,
    val phaseText: String?,
    val remainingTicks: Int?,
    val autopilotText: String?,
    val controlsText: String,
)

data class CombatAutopilotPresentation(
    val from: RenderPoint,
    val target: RenderPoint,
)

data class CombatShipPresentation(
    val shipId: String,
    val position: RenderPoint,
    val hpFraction: Float,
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

data class CombatSlotPipPresentation(
    val ordinal: Int,
    val slotIndex: Int,
    val color: CombatRgba,
    val targetColor: CombatRgba?,
)

data class CombatTargetDigitPresentation(
    val slotIndex: Int,
    val color: CombatRgba,
)

data class CombatTargetMarkerPresentation(
    val shipId: String,
    val position: RenderPoint,
    val color: CombatRgba,
    val digits: List<CombatTargetDigitPresentation>,
)

data class CombatRangeRingPresentation(
    val slotIndex: Int,
    val center: RenderPoint,
    val radius: Float,
    val color: CombatRgba,
)

data class CombatBeamPresentation(
    val volleyIndex: Int,
    val targetId: String,
    val from: RenderPoint,
    val to: RenderPoint,
    val color: CombatRgba,
)

class CombatPresentation(
    snapshot: RenderSnapshot,
    armedSlots: Set<Int> = emptySet(),
    activeShots: List<ActiveVolleyShot> = emptyList(),
    val destructions: List<ActiveDestruction> = emptyList(),
) {
    val inCombat: Boolean = snapshot.combat != null
    val ships: List<CombatShipPresentation>
    val slots: List<CombatWeaponSlotPresentation>
    val slotPips: List<CombatSlotPipPresentation>
    val targetMarkers: List<CombatTargetMarkerPresentation>
    val rangeRings: List<CombatRangeRingPresentation>
    val beams: List<CombatBeamPresentation>
    val autopilot: CombatAutopilotPresentation?
    val hud: CombatHudPresentation

    init {
        val player = snapshot.ships.firstOrNull { it.player }
        val shipsById = snapshot.ships.associateBy { it.id }
        val targetsBySlot = snapshot.combat?.weaponTargets.orEmpty().associateBy { it.slotIndex }
        ships = snapshot.ships.map { ship ->
            val hpFraction = if (ship.maxHullHp <= 0) {
                0f
            } else {
                (ship.hullHp.toFloat() / ship.maxHullHp).coerceIn(0f, 1f)
            }
            CombatShipPresentation(ship.id, ship.position, hpFraction)
        }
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
        slotPips = slots.mapIndexed { ordinal, slot ->
            CombatSlotPipPresentation(
                ordinal = ordinal,
                slotIndex = slot.slotIndex,
                color = if (slot.armed) {
                    CombatPresentationColor.ARMED.rgba
                } else {
                    CombatPresentationColor.OUT_OF_RANGE.rgba
                },
                targetColor = when {
                    slot.targetId == null -> null
                    slot.inRange -> CombatPresentationColor.IN_RANGE.rgba
                    else -> CombatPresentationColor.OUT_OF_RANGE.rgba
                },
            )
        }
        targetMarkers = snapshot.ships.mapNotNull { ship ->
            val targetedSlots = slots.filter { it.targetId == ship.id }
            if (targetedSlots.isEmpty()) return@mapNotNull null
            CombatTargetMarkerPresentation(
                shipId = ship.id,
                position = ship.position,
                color = CombatPresentationColor.SELECTED.rgba,
                digits = targetedSlots.map { slot ->
                    CombatTargetDigitPresentation(
                        slotIndex = slot.slotIndex,
                        color = if (slot.inRange) {
                            CombatPresentationColor.IN_RANGE.rgba
                        } else {
                            CombatPresentationColor.OUT_OF_RANGE.rgba
                        },
                    )
                },
            )
        }
        rangeRings = slots.filter { it.armed }.map { slot ->
            CombatRangeRingPresentation(
                slotIndex = slot.slotIndex,
                center = requireNotNull(player).position,
                radius = slot.range.toFloat(),
                color = CombatPresentationColor.ARMED.rgba,
            )
        }
        beams = activeShots.filter { it.ageTicks < BEAM_DURATION_TICKS }.map { active ->
            CombatBeamPresentation(
                volleyIndex = active.shot.volleyIndex,
                targetId = active.shot.targetId,
                from = active.shot.from,
                to = active.shot.to,
                color = CombatPresentationColor.SELECTED.rgba.copy(
                    alpha = (1f - active.ageTicks / BEAM_DURATION_TICKS).coerceIn(0f, 1f),
                ),
            )
        }
        autopilot = player?.autopilotTarget?.let { target ->
            CombatAutopilotPresentation(from = player.position, target = target)
        }
        fun panel(ship: org.oncraft.render.api.RenderShip?) = ship?.let {
            CombatHullPanelPresentation(it.id, it.hullHp, it.maxHullHp)
        }
        val selectedTargetId = snapshot.combat?.sharedTargetId
            ?: slots.firstOrNull { it.targetId != null }?.targetId
        hud = CombatHudPresentation(
            player = panel(player),
            target = panel(selectedTargetId?.let(shipsById::get)),
            turnText = snapshot.combat?.let { "ХОД ${it.turnNumber}" },
            phaseText = snapshot.combat?.let {
                if (snapshot.worldPhase == org.oncraft.render.api.RenderWorldPhase.RESOLVING) {
                    "РАЗРЕШЕНИЕ"
                } else {
                    "ПЛАНИРОВАНИЕ"
                }
            },
            remainingTicks = snapshot.combat
                ?.takeIf { snapshot.worldPhase == org.oncraft.render.api.RenderWorldPhase.RESOLVING }
                ?.tickRemaining
                ?.coerceAtLeast(0),
            autopilotText = autopilot?.let {
                "АВТОПИЛОТ  ${it.target.x.toInt()} : ${it.target.y.toInt()}"
            },
            controlsText = if (snapshot.combat == null) {
                "ЛКМ: маршрут   ПКМ: камера   Колесо: масштаб   L: посадка"
            } else {
                "ЛКМ: цель/маршрут   1–9: оружие   Space: ход   X: сброс   Esc: отмена"
            },
        )
    }

    private companion object {
        const val BEAM_DURATION_TICKS = 8f
    }
}
