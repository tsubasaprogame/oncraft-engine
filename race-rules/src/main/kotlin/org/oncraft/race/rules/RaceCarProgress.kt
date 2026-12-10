package org.oncraft.race.rules

/**
 * Per-car observation fed to [RaceSession] once per simulation tick.
 *
 * Values come from the authoritative car simulation; this type only carries progress, not a
 * transform or any physics handle.
 *
 * @param id stable car identifier, unique within one [RaceSession.step] call
 * @param lapsCompleted number of fully completed checkpoint cycles
 * @param nextCheckpointIndex index of the next checkpoint expected in `0 until checkpointCount`
 * @param progress fraction of the current lap already covered, in `0..1`; used as the final
 *   tie-breaker before the car id
 */
data class RaceCarProgress(
    val id: String,
    val lapsCompleted: Int,
    val nextCheckpointIndex: Int,
    val progress: Float = 0f,
) {
    init {
        require(id.isNotBlank()) { "Race car id must not be blank" }
        require(lapsCompleted >= 0) {
            "lapsCompleted must be non-negative for car '$id', got $lapsCompleted"
        }
        require(nextCheckpointIndex >= 0) {
            "nextCheckpointIndex must be non-negative for car '$id', got $nextCheckpointIndex"
        }
        require(progress.isFinite() && progress in 0f..1f) {
            "progress must be finite and in 0..1 for car '$id', got $progress"
        }
    }
}
