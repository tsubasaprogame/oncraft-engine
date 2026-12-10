package org.oncraft.turn

/**
 * Event emitted by [TurnScheduler], ordered by the monotonic [sequence] the scheduler assigned.
 *
 * Events are queued until [TurnScheduler.drainEvents]; draining clears the queue but never rewinds
 * [sequence]. All timestamps below are turn/round counters, never wall-clock values.
 */
sealed class TurnEvent {
    /** Strictly increasing per scheduler, starting at 1. */
    abstract val sequence: Long

    data class RoundStarted(
        override val sequence: Long,
        val round: Int,
    ) : TurnEvent()

    data class RoundEnded(
        override val sequence: Long,
        val round: Int,
    ) : TurnEvent()

    data class TurnStarted(
        override val sequence: Long,
        val round: Int,
        val participant: ParticipantId,
    ) : TurnEvent()

    data class TurnEnded(
        override val sequence: Long,
        val round: Int,
        val participant: ParticipantId,
    ) : TurnEvent()

    data class PhaseChanged(
        override val sequence: Long,
        val round: Int,
        val participant: ParticipantId,
        val from: TurnPhase,
        val to: TurnPhase,
    ) : TurnEvent()

    /**
     * An effect lost a turn. [remainingTurns] is the value after the tick; `0` is immediately
     * followed by [EffectExpired].
     */
    data class EffectTicked(
        override val sequence: Long,
        val participant: ParticipantId,
        val effectId: String,
        val timing: EffectTiming,
        val remainingTurns: Int,
    ) : TurnEvent()

    data class EffectExpired(
        override val sequence: Long,
        val participant: ParticipantId,
        val effectId: String,
        val timing: EffectTiming,
    ) : TurnEvent()

    data class ParticipantAdded(
        override val sequence: Long,
        val participant: ParticipantId,
        val initiative: Int,
    ) : TurnEvent()

    data class ParticipantRemoved(
        override val sequence: Long,
        val participant: ParticipantId,
    ) : TurnEvent()

    data class ParticipantDefeated(
        override val sequence: Long,
        val participant: ParticipantId,
    ) : TurnEvent()

    data class ParticipantSkipped(
        override val sequence: Long,
        val round: Int,
        val participant: ParticipantId,
        val reason: SkipReason,
    ) : TurnEvent()

    data class ParticipantDelayed(
        override val sequence: Long,
        val round: Int,
        val participant: ParticipantId,
    ) : TurnEvent()

    data class TurnInserted(
        override val sequence: Long,
        val round: Int,
        val participant: ParticipantId,
    ) : TurnEvent()

    data class BattleEnded(
        override val sequence: Long,
        val round: Int,
        val reason: BattleEndReason,
    ) : TurnEvent()
}
