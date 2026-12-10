package org.oncraft.turn

/**
 * Immutable configuration of one participant.
 *
 * @param id stable identity; unique inside one [TurnScheduler]
 * @param initiative higher values act earlier
 * @param team optional side used by [TurnOrderMode.SIDE_ALTERNATION]
 * @param actionPoints per-turn action budget refreshed at round and turn start; must be non-negative
 * @param defeated a participant that starts outside the active order (still visible in snapshots)
 */
data class TurnParticipant(
    val id: ParticipantId,
    val initiative: Int,
    val team: TeamId? = null,
    val actionPoints: Int = 1,
    val defeated: Boolean = false,
) {
    init {
        require(actionPoints >= 0) { "actionPoints must be non-negative, got $actionPoints" }
    }
}

/**
 * Deterministic scheduler configuration.
 *
 * There is deliberately no clock, tick rate, RNG seed or turn limit here: turns advance only when
 * the owner calls [TurnScheduler.next], and all ordering is derived from the roster.
 */
data class TurnSchedulerConfig(
    val orderMode: TurnOrderMode = TurnOrderMode.INITIATIVE,
)

/**
 * Timed status entry. It carries no gameplay modifier: the scheduler only counts and expires it.
 *
 * @param id unique inside one participant
 * @param remainingTurns number of matching boundaries until expiry; must be at least 1
 * @param timing boundary at which [remainingTurns] decreases
 */
data class StatusEffect(
    val id: String,
    val remainingTurns: Int,
    val timing: EffectTiming,
) {
    init {
        requireIdentifier("Status effect id", id)
        require(remainingTurns >= 1) {
            "remainingTurns must be at least 1, got $remainingTurns"
        }
    }
}
