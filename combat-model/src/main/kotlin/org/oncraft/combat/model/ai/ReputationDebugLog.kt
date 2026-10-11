package org.oncraft.combat.model.ai

/**
 * TD-80 Phase 1c diagnostic logger; tests may intercept [sink].
 *
 * Throttle: max 1 log per 100 ticks per process to avoid spam.
 */
object ReputationDebugLog {
    @Volatile
    var sink: ((String) -> Unit)? = null

    private const val THROTTLE_TICKS = 100L
    @Volatile
    private var lastLoggedTick: Long = 0

    fun enabled(): Boolean =
        System.getProperty("oncraft.debug.reputation", "false").toBoolean()

    fun log(line: String, tick: Long = 0) {
        // Throttle: max 1 log per THROTTLE_TICKS.
        if (tick > 0 && tick - lastLoggedTick < THROTTLE_TICKS) return
        if (tick > 0) lastLoggedTick = tick

        val destination = sink
        if (destination != null) destination(line) else println(line)
    }

    /** Reset throttle state (for tests). */
    fun resetThrottle() {
        lastLoggedTick = 0
    }
}
