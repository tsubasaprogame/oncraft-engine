package org.oncraft.session.api

/** Намерение автопилота доставить игрока к цели и завершить посадку. */
data class LandingIntent(
    val systemId: String,
    val targetId: String,
    val startedAtTick: Long,
)

/** Корабль вошёл в зону; переход ожидает обработки на границе тика. */
data class PendingPlayerDocking(
    val systemId: String,
    val targetId: String,
)
