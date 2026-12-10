package org.oncraft.turn

/**
 * Canonical engine identifier shared by turn participants, teams and status effects.
 *
 * Names are not case-folded or trimmed silently: `"Hero"` and `"hero"` are different ids, and a
 * name with surrounding whitespace is rejected instead of being normalised. Control characters are
 * rejected so ids stay safe for text diagnostics and logs.
 */
internal fun requireIdentifier(kind: String, value: String) {
    require(value.isNotBlank()) { "$kind must not be blank" }
    require(value == value.trim()) {
        "$kind must not have surrounding whitespace: '$value'"
    }
    require(value.none { it.isISOControl() }) {
        "$kind must not contain control characters: '$value'"
    }
}

/**
 * Stable identity of a combatant/actor.
 *
 * Natural ordering is lexicographic by [name]. It is the documented tiebreak after initiative, so
 * the same roster always produces the same order on every JVM.
 */
@JvmInline
value class ParticipantId(val name: String) : Comparable<ParticipantId> {
    init {
        requireIdentifier("Participant id", name)
    }

    override fun compareTo(other: ParticipantId): Int = name.compareTo(other.name)

    override fun toString(): String = name
}

/**
 * Optional side/team identity used by [TurnOrderMode.SIDE_ALTERNATION].
 *
 * A participant without a team forms its own singleton side.
 */
@JvmInline
value class TeamId(val name: String) {
    init {
        requireIdentifier("Team id", name)
    }

    override fun toString(): String = name
}
