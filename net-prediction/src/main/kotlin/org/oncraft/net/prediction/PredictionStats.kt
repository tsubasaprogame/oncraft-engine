package org.oncraft.net.prediction

import java.util.Locale

/** Deterministic outcome of one [PredictionEngine.reconcile] call. */
enum class ReconcileOutcome {
    /** No snapshot has been applied yet. */
    NONE,

    /** The first snapshot initialized the prediction world. */
    INITIALIZED,

    /** The snapshot was applied and unacknowledged local input was replayed. */
    RECONCILED,

    /** The snapshot was newer than the predicted tick; the client resynchronised without replay. */
    RESYNC_AHEAD,

    /** Replay was required but the input history was trimmed, gapped or above the replay limit. */
    RESYNC_HISTORY,

    /** The snapshot did not contain the local player; only remote players were applied. */
    MISSING_LOCAL_PLAYER,

    /** The snapshot tick is older than the last applied server tick and was ignored. */
    IGNORED_OLD,

    /** The snapshot tick equals the last applied server tick and was ignored. */
    IGNORED_DUPLICATE,
}

/** Result of one reconciliation, including the deterministic error measured at the server tick. */
data class ReconcileResult(
    val outcome: ReconcileOutcome,
    val serverTick: Long,
    val predictedTick: Long,
    val replayedTicks: Int,
    val positionError: Double,
    val headingError: Double,
    val errorAvailable: Boolean,
)

/**
 * Stable snapshot of prediction bookkeeping.
 *
 * [positionError] is the Euclidean distance between the local state the client had predicted at
 * the last applied server tick and the authoritative state at that tick. [headingError] is the
 * absolute wrapped angle difference in `[0, PI]`. Both are `0.0` when the error could not be
 * measured (no local player, first snapshot or a snapshot ahead of the prediction).
 */
data class PredictionStats(
    val predictedTick: Long,
    val lastServerTick: Long,
    val replayCount: Int,
    val totalReplayCount: Long,
    val positionError: Double,
    val headingError: Double,
    val corrections: Long,
    val historySize: Int,
    val lastOutcome: ReconcileOutcome,
    val localPlayerPresent: Boolean,
    val errorAvailable: Boolean,
) {
    /** Convenience alias for the primary positional error. */
    val error: Double get() = positionError

    /** Stable single-line representation; numbers use six decimals and `Locale.ROOT`. */
    fun toText(): String = buildString {
        append("predictedTick=").append(predictedTick)
        append(" lastServerTick=").append(lastServerTick)
        append(" replayCount=").append(replayCount)
        append(" totalReplayCount=").append(totalReplayCount)
        append(" positionError=").append(metric(positionError))
        append(" headingError=").append(metric(headingError))
        append(" corrections=").append(corrections)
        append(" historySize=").append(historySize)
        append(" lastOutcome=").append(lastOutcome.name)
        append(" localPlayerPresent=").append(localPlayerPresent)
        append(" errorAvailable=").append(errorAvailable)
    }

    companion object {
        internal fun metric(value: Double): String {
            val rounded = StrictMath.rint(value * 1_000_000.0) / 1_000_000.0
            val safe = if (rounded == 0.0 || rounded == -0.0) 0.0 else rounded
            return String.format(Locale.ROOT, "%.6f", safe)
        }
    }
}
