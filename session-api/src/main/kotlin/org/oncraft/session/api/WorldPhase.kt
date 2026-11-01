package org.oncraft.session.api

/**
 * TD-63 шаг 5: фаза единого цикла мира и боя.
 *
 * PLANNING — мир заморожен, игрок отдаёт приказы.
 * RESOLVING — идёт ход (TURN_TICKS тиков), всё движется.
 *
 * Живёт в :session-api, чтобы :ui-cli и :ui-desktop видели её
 * без зависимости от :slices-session.
 */
enum class WorldPhase {
    PLANNING,
    RESOLVING
}