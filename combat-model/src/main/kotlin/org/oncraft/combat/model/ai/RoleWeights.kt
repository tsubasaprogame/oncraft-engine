package org.oncraft.combat.model.ai

import org.oncraft.world.model.NpcRole

/**
 * TD-81 (Utility AI, этап 6.1): веса профиля роли.
 *
 * Роль = набор весов «насколько важно рассмотрение для неё». Смена поведения роли —
 * правка одной строки здесь, а не ветки в decideXxx.
 *
 * Значения — черновик из дизайна (docs/TD-81-npc-utility-ai.md §4), уточняются визуально.
 */
object RoleWeights {

    private val TRADER = mapOf(
        ConsiderationType.TRADE to 1.0f,
        ConsiderationType.FLEE to 0.8f,
        ConsiderationType.PURSUE to 0.1f,
        ConsiderationType.PATROL to 0.2f,
        ConsiderationType.DEFEND to 0.0f,
        ConsiderationType.IDLE to 0.3f
    )

    private val PIRATE = mapOf(
        ConsiderationType.TRADE to 0.2f,
        ConsiderationType.FLEE to 0.4f,
        ConsiderationType.PURSUE to 1.0f,
        ConsiderationType.PATROL to 0.0f,
        ConsiderationType.DEFEND to 0.0f,
        ConsiderationType.IDLE to 0.2f
    )

    private val PATROL = mapOf(
        ConsiderationType.TRADE to 0.0f,
        ConsiderationType.FLEE to 0.3f,
        ConsiderationType.PURSUE to 0.5f,
        ConsiderationType.PATROL to 0.6f,
        ConsiderationType.DEFEND to 1.0f,
        ConsiderationType.IDLE to 0.2f
    )

    private val CIVILIAN = mapOf(
        ConsiderationType.TRADE to 0.3f,
        ConsiderationType.FLEE to 1.0f,
        ConsiderationType.PURSUE to 0.0f,
        ConsiderationType.PATROL to 0.0f,
        ConsiderationType.DEFEND to 0.0f,
        ConsiderationType.IDLE to 0.8f
    )

    private val ALLY = mapOf(
        ConsiderationType.TRADE to 0.2f,
        ConsiderationType.FLEE to 0.6f,
        ConsiderationType.PURSUE to 0.4f,
        ConsiderationType.PATROL to 0.2f,
        ConsiderationType.DEFEND to 0.8f,
        ConsiderationType.IDLE to 0.3f
    )

    private val RANGER = mapOf(
        ConsiderationType.TRADE to 0.5f,
        ConsiderationType.FLEE to 0.5f,
        ConsiderationType.PURSUE to 0.5f,
        ConsiderationType.PATROL to 0.4f,
        ConsiderationType.DEFEND to 0.3f,
        ConsiderationType.IDLE to 0.3f
    )

    private val byRole: Map<NpcRole, Map<ConsiderationType, Float>> = mapOf(
        NpcRole.TRADER to TRADER,
        NpcRole.PIRATE to PIRATE,
        NpcRole.PATROL to PATROL,
        NpcRole.CIVILIAN to CIVILIAN,
        NpcRole.ALLY to ALLY,
        NpcRole.RANGER to RANGER
    )

    /** Вес рассмотрения для роли. Неизвестные комбинации → 0. */
    fun of(role: NpcRole, type: ConsiderationType): Float =
        byRole[role]?.get(type) ?: 0f
}

/** Удобный extension: `role.weight(ConsiderationType.TRADE)`. */
fun NpcRole.weight(type: ConsiderationType): Float = RoleWeights.of(this, type)
