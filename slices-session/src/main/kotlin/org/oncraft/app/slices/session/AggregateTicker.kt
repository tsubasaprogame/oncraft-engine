package org.oncraft.app.slices.session

/**
 * TD-6c / TD-20.7: агрегатный тикер мира.
 *
 * MVP: NOOP. Не тикает. См. правило 15 (заморозка).
 * Реализация — TD-20.7 (Living World).
 */
interface AggregateTicker {
    fun tick(elapsedTicks: Long)

    companion object {
        val NOOP: AggregateTicker = object : AggregateTicker {
            override fun tick(elapsedTicks: Long) = Unit
        }
    }
}
