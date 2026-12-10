package org.oncraft.turn

/** How [TurnScheduler] builds its round order. */
enum class TurnOrderMode {
    /** Initiative descending, then [ParticipantId] ascending as the stable tiebreak. */
    INITIATIVE,

    /**
     * Initiative descending inside each team, then teams take turns round-robin.
     *
     * The first team is the one owning the participant with the best initiative in the roster;
     * subsequent teams follow in the same first-appearance order. A participant without a team is
     * a singleton side. See `docs/TURN-SCHEDULER.md`.
     */
    SIDE_ALTERNATION,
}

/** Explicit phase of one active turn. */
enum class TurnPhase {
    /** The turn was announced and start-of-turn effects have ticked; the actor may not spend yet. */
    START,

    /** The actor may call [TurnScheduler.spendActionPoints]. */
    ACTION,

    /** End-of-turn effects have ticked. Finish with [TurnScheduler.endTurn] or [TurnScheduler.skip]. */
    END,
}

/** Boundary at which a [StatusEffect] loses one remaining turn. */
enum class EffectTiming {
    ON_TURN_START,
    ON_TURN_END,
    ON_ROUND_START,
    ON_ROUND_END,
}

/** Why a participant's turn was skipped. */
enum class SkipReason {
    /** [TurnScheduler.skip] was called on the active turn. */
    MANUAL,

    /** [TurnScheduler.skipNextTurn] was consumed. */
    SKIP_NEXT_TURN,

    /** An active [TurnScheduler.stun] counter was consumed. */
    STUN,
}

/** Why the scheduler stopped producing turns. */
enum class BattleEndReason {
    /** [TurnScheduler.endBattle] was called by the owner. */
    EXPLICIT,

    /** No non-defeated participant is left in the roster. */
    NO_ACTIVE_PARTICIPANTS,
}
