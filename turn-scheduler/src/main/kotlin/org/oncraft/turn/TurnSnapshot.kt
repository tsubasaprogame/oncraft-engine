package org.oncraft.turn

/**
 * Immutable per-participant state used by [TurnSnapshot].
 *
 * @param actionPoints current points; only meaningful during an active turn
 * @param maxActionPoints per-turn budget refreshed at round and turn start
 */
data class TurnParticipantState(
    val id: ParticipantId,
    val initiative: Int,
    val team: TeamId?,
    val actionPoints: Int,
    val maxActionPoints: Int,
    val defeated: Boolean,
    val actedThisRound: Boolean,
    val delayedThisRound: Boolean,
    val skipNextTurn: Boolean,
    val stunTurns: Int,
    val effects: List<StatusEffect>,
)

/**
 * Stable diagnostics snapshot of the scheduler.
 *
 * [order] is the full current-round order: non-delayed participants first, delayed participants at
 * the end, defeated participants excluded. [participants] is always sorted by [ParticipantId], so
 * it does not depend on the order mode or on initiative changes. [toText] is for tests and logs;
 * its layout is stable but it is not a machine format.
 */
data class TurnSnapshot(
    val round: Int,
    val current: ParticipantId?,
    val phase: TurnPhase?,
    val order: List<ParticipantId>,
    val participants: List<TurnParticipantState>,
    val ended: Boolean,
) {
    fun toText(): String = buildString {
        append("round=").append(round)
        append(" current=").append(current?.name ?: "none")
        append(" phase=").append(phase?.name ?: "none")
        append(" ended=").append(ended)
        append('\n')
        append("order:")
        if (order.isEmpty()) {
            append(" none")
        } else {
            for (id in order) {
                append(' ').append(id.name)
            }
        }
        append('\n')
        append("participants:")
        if (participants.isEmpty()) {
            append(" none")
        }
        append('\n')
        for (participant in participants) {
            append("  ").append(participant.id.name)
                .append(" initiative=").append(participant.initiative)
                .append(" team=").append(participant.team?.name ?: "none")
                .append(" ap=").append(participant.actionPoints)
                .append('/').append(participant.maxActionPoints)
                .append(" defeated=").append(participant.defeated)
                .append(" acted=").append(participant.actedThisRound)
                .append(" delayed=").append(participant.delayedThisRound)
                .append(" skipNext=").append(participant.skipNextTurn)
                .append(" stun=").append(participant.stunTurns)
                .append(" effects=")
            if (participant.effects.isEmpty()) {
                append("none")
            } else {
                participant.effects.forEachIndexed { index, effect ->
                    if (index > 0) append(',')
                    append(effect.id).append(':').append(effect.remainingTurns)
                        .append('@').append(effect.timing.name)
                }
            }
            append('\n')
        }
    }.trimEnd('\n')
}
