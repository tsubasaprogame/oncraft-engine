package org.oncraft.combat.model

/**
 * Фаза боя.
 *
 * IDLE — боя нет, обычный полёт.
 * PLANNING — пауза, игроки отдают приказы параллельно.
 * RESOLVING — 3 сек симуляции, auto-pause в конце.
 */
enum class CombatPhase {
    IDLE,
    PLANNING,
    RESOLVING
}