package org.oncraft.net.prediction

/**
 * Tuning for deterministic client-side prediction.
 *
 * [historyTicks] bounds the number of recorded input/state ticks. [maxReplayTicks] bounds how many
 * unacknowledged inputs may be replayed after an authoritative snapshot; a larger correction is
 * resynchronised without replay. [correctionSmoothing] is a presentation-only decay ratio in
 * `[0, 1)`: `0.0` snaps the visual pose immediately, larger values retain a fraction of the
 * correction as a temporary visual offset that decays by `1 - correctionSmoothing` per predicted
 * step. It never changes the simulated state.
 */
data class PredictionConfig(
    val historyTicks: Int = DEFAULT_HISTORY_TICKS,
    val maxReplayTicks: Int = DEFAULT_MAX_REPLAY_TICKS,
    val correctionSmoothing: Double = DEFAULT_CORRECTION_SMOOTHING,
) {
    init {
        require(historyTicks in 1..MAX_HISTORY_TICKS) {
            "historyTicks must be in 1..$MAX_HISTORY_TICKS, got $historyTicks"
        }
        require(maxReplayTicks in 0..MAX_REPLAY_TICKS) {
            "maxReplayTicks must be in 0..$MAX_REPLAY_TICKS, got $maxReplayTicks"
        }
        require(correctionSmoothing.isFinite()) {
            "correctionSmoothing must be finite, got $correctionSmoothing"
        }
        require(correctionSmoothing >= 0.0 && correctionSmoothing < 1.0) {
            "correctionSmoothing must be in [0, 1), got $correctionSmoothing"
        }
    }

    companion object {
        const val DEFAULT_HISTORY_TICKS: Int = 120
        const val DEFAULT_MAX_REPLAY_TICKS: Int = 120
        const val DEFAULT_CORRECTION_SMOOTHING: Double = 0.0
        const val MAX_HISTORY_TICKS: Int = 10_000
        const val MAX_REPLAY_TICKS: Int = 10_000
    }
}
