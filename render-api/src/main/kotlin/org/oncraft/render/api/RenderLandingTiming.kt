package org.oncraft.render.api

object RenderLandingTiming {
    const val DURATION_TICKS: Long = 90L

    fun isReady(tick: Long, requestTick: Long): Boolean =
        tick - requestTick >= DURATION_TICKS

    fun progressTicks(tick: Long, requestTick: Long): Int =
        minOf(DURATION_TICKS, tick - requestTick).toInt()
}
