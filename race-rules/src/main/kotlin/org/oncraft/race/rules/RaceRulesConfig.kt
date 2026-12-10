package org.oncraft.race.rules

/**
 * Fixed, deterministic configuration of a race session.
 *
 * @param lapCount number of completed laps required to finish the race
 * @param checkpointCount number of ordered checkpoints in one lap
 * @param countdownTicks number of ticks spent in [RacePhase.COUNTDOWN] before racing starts;
 *   zero starts the race on the first tick
 */
data class RaceRulesConfig(
    val lapCount: Int = 1,
    val checkpointCount: Int,
    val countdownTicks: Long = 0L,
) {
    init {
        require(lapCount >= 1) { "lapCount must be at least 1, got $lapCount" }
        require(checkpointCount >= 1) {
            "checkpointCount must be at least 1, got $checkpointCount"
        }
        require(countdownTicks >= 0L) {
            "countdownTicks must be non-negative, got $countdownTicks"
        }
    }
}
