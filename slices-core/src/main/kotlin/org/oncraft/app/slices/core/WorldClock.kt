package org.oncraft.app.slices.core

/**
 * TD-6c: мировые часы. Единственный источник игрового времени.
 *
 * Правило 27.5.8: mechanic-driven только от tick(), не от wallclock.
 * UI не пишет в mechanic. UI читает mechanic и пишет только в animation.
 *
 * Пока не тикает сам. Позже — подписка на TickAccumulator + gameSpeed.
 */
interface WorldClock {
    /** Текущий игровой тик (монотонно растёт). */
    fun currentTick(): Long

    /** Продвинуть время на N тиков. Вызывает игровой loop. */
    fun advance(ticks: Long)

    /** Заморожен ли мир (например, в MainMenu). */
    fun isPaused(): Boolean
}

class DefaultWorldClock(
    initialTick: Long = 0L,
) : WorldClock {
    private var tick: Long = initialTick
    private var paused: Boolean = false

    override fun currentTick(): Long = tick

    override fun advance(ticks: Long) {
        require(ticks >= 0) { "ticks must be >= 0" }
        if (paused) return
        tick += ticks
    }

    override fun isPaused(): Boolean = paused

    fun pause() { paused = true }
    fun resume() { paused = false }
}
