package org.oncraft.net.mode

/**
 * Engine-neutral per-pocket simulation time policy (owner-side).
 *
 * REALTIME: step every global host tick (legacy/default).
 * PAUSED: no automatic step; owner may request explicit turn step(s).
 * CADENCE: step every [cadenceTicks] global host ticks (deterministic).
 */
data class PocketTimePolicy(
    val mode: Mode = Mode.REALTIME,
    val cadenceTicks: Int = 1,
) {
    enum class Mode { REALTIME, PAUSED, CADENCE }

    init {
        require(cadenceTicks >= 1) { "cadenceTicks must be >= 1" }
        if (mode == Mode.CADENCE) require(cadenceTicks >= 2) { "CADENCE requires cadenceTicks >= 2" }
        if (mode != Mode.CADENCE) require(cadenceTicks == 1) { "cadenceTicks only applies to CADENCE" }
    }

    companion object {
        val REALTIME = PocketTimePolicy(Mode.REALTIME, 1)
        fun paused(): PocketTimePolicy = PocketTimePolicy(Mode.PAUSED, 1)
        fun cadence(ticks: Int): PocketTimePolicy = PocketTimePolicy(Mode.CADENCE, ticks)
    }
}
