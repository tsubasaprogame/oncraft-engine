package org.oncraft.app.system

/**
 * TD-63: фаза мира вне боя.
 *
 * PLANNING — мир заморожен, игрок отдаёт приказы.
 * RESOLVING — идёт ход (TURN_TICKS тиков), всё движется.
 *
 * Бой ведётся отдельно через CombatPhase — слияние
 * запланировано отдельным шагом (TD-63 шаг 5).
 */
enum class WorldPhase {
    PLANNING,
    RESOLVING
}
