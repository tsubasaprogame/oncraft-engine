package org.oncraft.race.rules

/**
 * Immutable per-car state exposed by [RaceSession].
 *
 * Lap times are whole ticks at 60 Hz; see [RaceTicks].
 */
data class RaceCarState(
    val id: String,
    val lapsCompleted: Int,
    val nextCheckpointIndex: Int,
    val progress: Float,
    /** Tick at which the current lap started, or `null` before the race clock started. */
    val lapStartTick: Long?,
    /** Duration of the most recently completed lap in ticks, or `null` if none completed. */
    val lastLapTicks: Long?,
    /** Best completed lap in ticks, or `null` if none completed. */
    val bestLapTicks: Long?,
    val finished: Boolean,
    val finishTick: Long?,
    val finishPosition: Int?,
)

/** One row of the deterministic race classification. */
data class RaceStanding(
    val rank: Int,
    val carId: String,
    val lapsCompleted: Int,
    val nextCheckpointIndex: Int,
    val progress: Float,
    val finished: Boolean,
    val finishTick: Long?,
    val lastLapTicks: Long?,
    val bestLapTicks: Long?,
)

/** Notable race transitions produced by [RaceSession.step]. */
sealed interface RaceEvent {
    data class PhaseChanged(
        val tick: Long,
        val from: RacePhase,
        val to: RacePhase,
    ) : RaceEvent

    data class LapCompleted(
        val tick: Long,
        val carId: String,
        /** One-based lap number that was just completed. */
        val lapNumber: Int,
        val lapTicks: Long,
        val bestLapTicks: Long,
    ) : RaceEvent

    data class CarFinished(
        val tick: Long,
        val carId: String,
        /** One-based finish position within this session. */
        val position: Int,
        /** Ticks from the first racing tick to [tick]. */
        val totalTicks: Long,
    ) : RaceEvent
}

/** Result of one explicit tick. */
data class RaceTickResult(
    val tick: Long,
    val phase: RacePhase,
    val countdownRemainingTicks: Long,
    val cars: List<RaceCarState>,
    val standings: List<RaceStanding>,
    val events: List<RaceEvent>,
)
