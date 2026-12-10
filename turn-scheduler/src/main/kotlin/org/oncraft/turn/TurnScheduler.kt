package org.oncraft.turn

import java.util.TreeMap
import org.oncraft.turn.TurnEvent.BattleEnded
import org.oncraft.turn.TurnEvent.EffectExpired
import org.oncraft.turn.TurnEvent.EffectTicked
import org.oncraft.turn.TurnEvent.ParticipantAdded
import org.oncraft.turn.TurnEvent.ParticipantDefeated
import org.oncraft.turn.TurnEvent.ParticipantDelayed
import org.oncraft.turn.TurnEvent.ParticipantRemoved
import org.oncraft.turn.TurnEvent.ParticipantSkipped
import org.oncraft.turn.TurnEvent.PhaseChanged
import org.oncraft.turn.TurnEvent.RoundEnded
import org.oncraft.turn.TurnEvent.RoundStarted
import org.oncraft.turn.TurnEvent.TurnEnded
import org.oncraft.turn.TurnEvent.TurnInserted
import org.oncraft.turn.TurnEvent.TurnStarted

/**
 * Deterministic turn/round scheduler for turn-based genres.
 *
 * The scheduler owns *timing*, not combat rules: which participant acts when, how rounds wrap, how
 * action points are refreshed, when timed status entries tick, and which primitive postponed or
 * skipped a turn. Damage, hit chances, AI or victory conditions belong to the caller.
 *
 * ### Determinism
 *
 * There is no wall clock, no RNG and no hash iteration order. The roster is kept in a [TreeMap]
 * keyed by [ParticipantId]; every list exposed by this class is built from that stable order or
 * from the documented initiative comparator. The same sequence of calls always produces the same
 * snapshot and the same event sequence.
 *
 * ### Ordering
 *
 * * [TurnOrderMode.INITIATIVE]: initiative descending, then [ParticipantId] ascending.
 * * [TurnOrderMode.SIDE_ALTERNATION]: participants are grouped by [TeamId] (a participant without a
 *   team is a singleton side), initiative descending inside each group, groups ordered by their
 *   best initiative, then interleaved round-robin: first member of every group, second member of
 *   every group, and so on.
 * * Defeated and removed participants never receive a turn.
 * * [setInitiative] changes the order immediately. The active turn is not interrupted; the new
 *   order is used when the next turn is selected.
 *
 * ### Rounds
 *
 * [round] starts at `0`, meaning no battle has started. The first [next] creates round `1`. A round
 * ends only when no unacted participant remains and [next] wraps; interrupts scheduled with
 * [insertNext] never increment the round. An empty roster keeps `round == 0`, and [next] returns
 * `null` without emitting events. Once a battle has started and no non-defeated participant remains,
 * the scheduler emits [TurnEvent.BattleEnded] automatically.
 *
 * ### Phases and action points
 *
 * A normal turn is `START -> ACTION -> END`. [advancePhase] moves one step. [endTurn] and [skip]
 * move directly to `END` when needed, so callers may ignore phases. Action points are refreshed to
 * the participant's budget at round start and turn start; they can be spent only in [TurnPhase.ACTION].
 *
 * ### Turn primitives
 *
 * * [skipNextTurn] consumes the participant's next turn with a [SkipReason.SKIP_NEXT_TURN] event.
 * * [stun] stores a counter (`max` of the old and new value) that auto-skips that many future turns.
 * * [delay] moves the current or an upcoming participant to the end of the current round.
 * * [insertNext] schedules an interrupt before the normal order; it does not start a new round.
 *
 * A skipped or delayed turn still emits [TurnEvent.TurnStarted]/[TurnEvent.TurnEnded] and still
 * ticks `ON_TURN_START`/`ON_TURN_END` effects, so stun counters and timed effects always progress.
 *
 * ### Event log
 *
 * Mutating calls append [TurnEvent]s with strictly increasing sequence numbers. [drainEvents]
 * returns them FIFO and clears the queue. The scheduler is not thread-safe; drive it from one
 * simulation thread.
 */
class TurnScheduler(
    val config: TurnSchedulerConfig = TurnSchedulerConfig(),
    participants: List<TurnParticipant> = emptyList(),
) {
    private val states = TreeMap<ParticipantId, MutableParticipant>()
    private val interrupts = ArrayDeque<ParticipantId>()
    private val eventLog = ArrayList<TurnEvent>()

    private var sequence: Long = 0L
    private var currentRound: Int = 0
    private var currentId: ParticipantId? = null
    private var currentPhase: TurnPhase? = null
    private var battleStarted: Boolean = false
    private var battleEnded: Boolean = false

    init {
        for (participant in participants) {
            require(states.put(participant.id, MutableParticipant(participant)) == null) {
                "Duplicate participant id '${participant.id}'"
            }
        }
    }

    /** Current round; `0` until the first [next]. */
    val round: Int get() = currentRound

    /** Participant whose turn is active, or `null` between turns / after the battle ended. */
    val current: ParticipantId? get() = currentId

    /** Phase of the active turn, or `null` when there is none. */
    val phase: TurnPhase? get() = currentPhase

    /** True once [next] has started the battle. */
    val started: Boolean get() = battleStarted

    /** True after [endBattle] or after the last active participant left the roster. */
    val ended: Boolean get() = battleEnded

    /** Action points of the active participant; `0` when no turn is active. */
    val actionPoints: Int get() = currentId?.let { states[it]?.actionPoints } ?: 0

    /**
     * Full current-round order: eligible participants in initiative/side order, delayed
     * participants moved to the end, defeated participants excluded. Response is immutable and
     * recomputed on every access.
     */
    val order: List<ParticipantId> get() = effectiveOrder()

    /** All roster participants in [ParticipantId] order, including defeated ones. */
    fun participants(): List<TurnParticipantState> = states.values.map { it.toState() }

    /** Snapshot of one roster participant, or `null` for an unknown id. */
    fun participant(id: ParticipantId): TurnParticipantState? = states[id]?.toState()

    /** Snapshot of the active participant, or `null` when no turn is active. */
    fun currentParticipant(): TurnParticipantState? = currentId?.let { states[it]?.toState() }

    /**
     * Adds a participant.
     *
     * Before the battle starts it simply joins the roster. Mid-battle it joins the current round
     * as an unacted participant and can therefore act before the round wraps. Adding after the
     * battle ended is rejected.
     */
    fun add(participant: TurnParticipant) {
        check(!battleEnded) { "Cannot add participants after the battle ended" }
        require(!states.containsKey(participant.id)) {
            "Duplicate participant id '${participant.id}'"
        }
        states[participant.id] = MutableParticipant(participant)
        record { ParticipantAdded(it, participant.id, participant.initiative) }
    }

    /**
     * Removes a participant from the roster. If it is the active participant, its turn is finished
     * normally first. An interrupt already queued for the participant is discarded.
     */
    fun remove(id: ParticipantId) {
        requireParticipant(id)
        if (currentId == id) {
            finishTurn(markActed = true)
        }
        states.remove(id)
        interrupts.removeAll { it == id }
        record { ParticipantRemoved(it, id) }
        endWhenNothingCanAct()
    }

    /**
     * Marks a participant defeated. The participant stays in snapshots but leaves the active order.
     * If it is the active participant, its turn is finished normally first.
     */
    fun defeat(id: ParticipantId) {
        val participant = requireParticipant(id)
        if (participant.defeated) {
            return
        }
        if (currentId == id) {
            finishTurn(markActed = true)
        }
        participant.defeated = true
        interrupts.removeAll { it == id }
        record { ParticipantDefeated(it, id) }
        endWhenNothingCanAct()
    }

    /**
     * Changes initiative. The order is recomputed immediately for the next selection; the active
     * turn is untouched. No event is emitted because order is exposed through [snapshot] and [order].
     */
    fun setInitiative(id: ParticipantId, initiative: Int) {
        requireParticipant(id).initiative = initiative
    }

    /** Adds a timed effect to a participant. Duplicate effect ids for one participant are rejected. */
    fun addEffect(id: ParticipantId, effect: StatusEffect) {
        val participant = requireParticipant(id)
        require(!participant.effects.containsKey(effect.id)) {
            "Participant '$id' already has effect '${effect.id}'"
        }
        participant.effects[effect.id] = effect
    }

    /** Removes an effect immediately. Returns whether the effect existed. */
    fun removeEffect(id: ParticipantId, effectId: String): Boolean =
        requireParticipant(id).effects.remove(effectId) != null

    /** Effects of one participant in effect-id order. */
    fun effects(id: ParticipantId): List<StatusEffect> =
        requireParticipant(id).effects.values.toList()

    /**
     * Arms a one-shot skip for the participant's next turn. Re-arming before the turn is consumed
     * is idempotent.
     */
    fun skipNextTurn(id: ParticipantId) {
        val participant = requireParticipant(id)
        require(!participant.defeated) { "Cannot skip the turn of defeated participant '$id'" }
        participant.skipNextTurn = true
    }

    /**
     * Stuns the participant for [turns] future turns. The counter takes the maximum of the old and
     * new value, so repeated smaller stuns do not weaken a longer one. `0` is a no-op. A turn that
     * is already active is not interrupted.
     */
    fun stun(id: ParticipantId, turns: Int) {
        require(turns >= 0) { "stun turns must be non-negative, got $turns" }
        val participant = requireParticipant(id)
        require(!participant.defeated) { "Cannot stun defeated participant '$id'" }
        if (turns > 0) {
            participant.stunTurns = maxOf(participant.stunTurns, turns)
        }
    }

    /**
     * Schedules [id] as the next turn, ahead of the normal order. The round does not advance. An
     * already-acted participant may be inserted for an extra interrupt turn; after that turn it is
     * still marked as having acted this round.
     */
    fun insertNext(id: ParticipantId) {
        check(!battleEnded) { "Cannot insert a turn after the battle ended" }
        check(battleStarted) { "Cannot insert an interrupt before the battle starts" }
        val participant = requireParticipant(id)
        require(!participant.defeated) { "Cannot insert a turn for defeated participant '$id'" }
        interrupts.addLast(id)
        record { TurnInserted(it, currentRound, id) }
    }

    /**
     * Ends the active turn (marking the participant as acted) and returns the next participant
     * whose turn is actionable, or `null` when the battle ended or the roster is empty.
     *
     * Turns auto-skipped by [skipNextTurn] or [stun] are processed inside this call: their events
     * are emitted and selection continues to the next actionable participant. If that consumes the
     * last turn in a round, the round wraps normally.
     */
    fun next(): ParticipantId? {
        if (battleEnded) {
            return null
        }
        if (currentId != null) {
            finishTurn(markActed = true)
        }

        if (!states.values.any { !it.defeated }) {
            if (battleStarted) {
                endBattle(BattleEndReason.NO_ACTIVE_PARTICIPANTS)
            }
            return null
        }
        if (!battleStarted) {
            beginRound()
        }

        while (!battleEnded) {
            var candidate = selectCandidate()
            if (candidate == null) {
                beginRound()
                candidate = selectCandidate()
            }
            if (candidate == null) {
                return null
            }

            val autoSkipped = beginTurn(candidate)
            if (!autoSkipped) {
                return candidate
            }
        }
        return null
    }

    /**
     * Finishes the active turn without starting another one. If the turn is still in `START` or
     * `ACTION`, it moves to `END`, ticks end-of-turn effects and marks the participant as acted.
     */
    fun endTurn() {
        check(currentId != null) { "No active turn to end" }
        finishTurn(markActed = true)
    }

    /**
     * Forfeits the active turn. Emits [TurnEvent.ParticipantSkipped] with [SkipReason.MANUAL], then
     * runs the normal end-of-turn sequence. The participant counts as having acted this round.
     */
    fun skip() {
        val id = currentId ?: throw IllegalStateException("No active turn to skip")
        check(currentPhase != TurnPhase.END) { "Turn is already in END phase; call endTurn()" }
        record { ParticipantSkipped(it, currentRound, id, SkipReason.MANUAL) }
        finishTurn(markActed = true)
    }

    /**
     * Delays the active turn to the end of the current round. The participant is not marked as
     * having acted; it will be selected again after every non-delayed participant. Emits
     * [TurnEvent.ParticipantDelayed], ticks `ON_TURN_END` and ends the turn.
     */
    fun delay() {
        val id = currentId ?: throw IllegalStateException("No active turn to delay")
        delayCurrent(id)
    }

    /** Delays an upcoming participant to the end of the current round. */
    fun delay(id: ParticipantId) {
        if (id == currentId) {
            delayCurrent(id)
            return
        }
        check(battleStarted && !battleEnded) {
            "Cannot delay '$id' before the battle starts or after it ended"
        }
        val participant = requireParticipant(id)
        require(!participant.defeated) { "Cannot delay defeated participant '$id'" }
        check(!participant.actedThisRound) { "Participant '$id' already acted this round" }
        check(!participant.delayedThisRound) { "Participant '$id' is already delayed this round" }
        participant.delayedThisRound = true
        record { ParticipantDelayed(it, currentRound, id) }
    }

    /** Alias for [delay]; documents the "delay to end of round" vocabulary. */
    fun delayToEnd() = delay()

    /** Alias for [delay] with an explicit participant. */
    fun delayToEnd(id: ParticipantId) = delay(id)

    /** Moves one phase forward: `START -> ACTION -> END`. */
    fun advancePhase() {
        val id = currentId ?: throw IllegalStateException("No active turn")
        val from = currentPhase ?: throw IllegalStateException("No active turn phase")
        when (from) {
            TurnPhase.START -> {
                currentPhase = TurnPhase.ACTION
                record { PhaseChanged(it, currentRound, id, TurnPhase.START, TurnPhase.ACTION) }
            }

            TurnPhase.ACTION -> {
                currentPhase = TurnPhase.END
                record { PhaseChanged(it, currentRound, id, TurnPhase.ACTION, TurnPhase.END) }
                tickEffects(states.getValue(id), EffectTiming.ON_TURN_END)
            }

            TurnPhase.END -> throw IllegalStateException(
                "Turn is already in END phase; call endTurn() or skip()",
            )
        }
    }

    /**
     * Spends action points of the active participant. Only allowed in [TurnPhase.ACTION].
     * Returns the remaining points.
     */
    fun spendActionPoints(cost: Int): Int {
        val id = currentId ?: throw IllegalStateException("No active turn")
        check(currentPhase == TurnPhase.ACTION) {
            "Action points can only be spent in ACTION phase, current phase is $currentPhase"
        }
        require(cost >= 0) { "Action point cost must be non-negative, got $cost" }
        val participant = states.getValue(id)
        require(cost <= participant.actionPoints) {
            "Participant '$id' has ${participant.actionPoints} action points, cannot spend $cost"
        }
        participant.actionPoints -= cost
        return participant.actionPoints
    }

    /** Ends the battle explicitly. The active turn, if any, is finished first. */
    fun endBattle(reason: BattleEndReason = BattleEndReason.EXPLICIT) {
        if (battleEnded) {
            return
        }
        if (currentId != null) {
            finishTurn(markActed = true)
        }
        battleEnded = true
        record { BattleEnded(it, currentRound, reason) }
    }

    /** Stable diagnostics snapshot. */
    fun snapshot(): TurnSnapshot = TurnSnapshot(
        round = currentRound,
        current = currentId,
        phase = currentPhase,
        order = effectiveOrder(),
        participants = states.values.map { it.toState() },
        ended = battleEnded,
    )

    /** Returns queued events FIFO and clears the queue. It never mutates scheduler state. */
    fun drainEvents(): List<TurnEvent> {
        if (eventLog.isEmpty()) {
            return emptyList()
        }
        val drained = eventLog.toList()
        eventLog.clear()
        return drained
    }

    private fun beginRound() {
        if (currentRound > 0) {
            record { RoundEnded(it, currentRound) }
            tickRoundEffects(EffectTiming.ON_ROUND_END)
        }
        currentRound += 1
        battleStarted = true
        for (participant in states.values) {
            if (participant.defeated) {
                continue
            }
            participant.actedThisRound = false
            participant.delayedThisRound = false
            participant.actionPoints = participant.actionPointBudget
        }
        record { RoundStarted(it, currentRound) }
        tickRoundEffects(EffectTiming.ON_ROUND_START)
    }

    /** Returns true when the turn was auto-skipped and already finished. */
    private fun beginTurn(id: ParticipantId): Boolean {
        val participant = states.getValue(id)
        currentId = id
        currentPhase = TurnPhase.START
        participant.actionPoints = participant.actionPointBudget
        record { TurnStarted(it, currentRound, id) }
        tickEffects(participant, EffectTiming.ON_TURN_START)

        val skipReason = when {
            participant.stunTurns > 0 -> {
                participant.stunTurns -= 1
                SkipReason.STUN
            }

            participant.skipNextTurn -> {
                participant.skipNextTurn = false
                SkipReason.SKIP_NEXT_TURN
            }

            else -> null
        }

        if (skipReason == null) {
            return false
        }
        record { ParticipantSkipped(it, currentRound, id, skipReason) }
        finishTurn(markActed = true)
        return true
    }

    /**
     * Moves the active turn to END (once), ticks end-of-turn effects, emits TurnEnded and clears
     * the active turn. [markActed] is false only when the turn is delayed to the end of the round.
     */
    private fun finishTurn(markActed: Boolean) {
        val id = currentId ?: return
        val participant = states.getValue(id)
        val phase = currentPhase
        if (phase != TurnPhase.END) {
            currentPhase = TurnPhase.END
            if (phase != null) {
                record { PhaseChanged(it, currentRound, id, phase, TurnPhase.END) }
            }
            tickEffects(participant, EffectTiming.ON_TURN_END)
        }
        record { TurnEnded(it, currentRound, id) }
        if (markActed) {
            participant.actedThisRound = true
        }
        currentId = null
        currentPhase = null
    }

    private fun delayCurrent(id: ParticipantId) {
        check(currentPhase != TurnPhase.END) { "Turn is already in END phase; call endTurn()" }
        val participant = requireParticipant(id)
        check(!participant.delayedThisRound) {
            "Participant '$id' is already delayed this round"
        }
        participant.delayedThisRound = true
        record { ParticipantDelayed(it, currentRound, id) }
        finishTurn(markActed = false)
    }

    private fun selectCandidate(): ParticipantId? {
        while (interrupts.isNotEmpty()) {
            val id = interrupts.removeFirst()
            val participant = states[id]
            if (participant == null || participant.defeated) {
                continue
            }
            return id
        }

        val order = effectiveOrder()
        for (id in order) {
            val participant = states.getValue(id)
            if (!participant.defeated && !participant.actedThisRound && !participant.delayedThisRound) {
                return id
            }
        }
        // Only delayed participants are left: they act at the end of the round.
        for (id in order) {
            val participant = states.getValue(id)
            if (!participant.defeated && !participant.actedThisRound) {
                return id
            }
        }
        return null
    }

    private fun effectiveOrder(): List<ParticipantId> {
        val base = baseOrder()
        if (base.none { states.getValue(it).delayedThisRound }) {
            return base
        }
        val result = ArrayList<ParticipantId>(base.size)
        for (id in base) {
            if (!states.getValue(id).delayedThisRound) {
                result += id
            }
        }
        for (id in base) {
            if (states.getValue(id).delayedThisRound) {
                result += id
            }
        }
        return result
    }

    private fun baseOrder(): List<ParticipantId> {
        val active = states.values.filter { !it.defeated }
        if (active.isEmpty()) {
            return emptyList()
        }
        return when (config.orderMode) {
            TurnOrderMode.INITIATIVE -> active.sortedWith(initiativeComparator).map { it.id }
            TurnOrderMode.SIDE_ALTERNATION -> sideAlternationOrder(active).map { it.id }
        }
    }

    private fun sideAlternationOrder(active: List<MutableParticipant>): List<MutableParticipant> {
        val sorted = active.sortedWith(initiativeComparator)
        val groups = ArrayList<MutableList<MutableParticipant>>()
        val teamGroups = LinkedHashMap<TeamId, Int>()
        for (participant in sorted) {
            val groupIndex = participant.team?.let { team ->
                teamGroups.getOrPut(team) {
                    groups.add(ArrayList())
                    groups.size - 1
                }
            } ?: run {
                groups.add(ArrayList())
                groups.size - 1
            }
            groups[groupIndex].add(participant)
        }

        val result = ArrayList<MutableParticipant>(sorted.size)
        var memberIndex = 0
        while (result.size < sorted.size) {
            for (group in groups) {
                if (memberIndex < group.size) {
                    result += group[memberIndex]
                }
            }
            memberIndex += 1
        }
        return result
    }

    private fun tickRoundEffects(timing: EffectTiming) {
        for (id in baseOrder()) {
            tickEffects(states.getValue(id), timing)
        }
    }

    /**
     * Ticks every effect of [participant] matching [timing], in effect-id order. A tick to `0`
     * emits EffectTicked(0) immediately followed by EffectExpired and removes the effect.
     */
    private fun tickEffects(participant: MutableParticipant, timing: EffectTiming) {
        val effectIds = participant.effects.keys.toList()
        for (effectId in effectIds) {
            val effect = participant.effects[effectId] ?: continue
            if (effect.timing != timing) {
                continue
            }
            val remaining = effect.remainingTurns - 1
            if (remaining <= 0) {
                participant.effects.remove(effectId)
                record { EffectTicked(it, participant.id, effectId, timing, 0) }
                record { EffectExpired(it, participant.id, effectId, timing) }
            } else {
                participant.effects[effectId] = effect.copy(remainingTurns = remaining)
                record { EffectTicked(it, participant.id, effectId, timing, remaining) }
            }
        }
    }

    private fun endWhenNothingCanAct() {
        if (battleEnded || !battleStarted) {
            return
        }
        if (states.values.none { !it.defeated }) {
            endBattle(BattleEndReason.NO_ACTIVE_PARTICIPANTS)
        }
    }

    private fun requireParticipant(id: ParticipantId): MutableParticipant =
        states[id] ?: throw IllegalArgumentException("Unknown participant '$id'")

    private fun record(event: (Long) -> TurnEvent) {
        sequence += 1
        eventLog += event(sequence)
    }

    private class MutableParticipant(participant: TurnParticipant) {
        val id: ParticipantId = participant.id
        var initiative: Int = participant.initiative
        var team: TeamId? = participant.team
        val actionPointBudget: Int = participant.actionPoints
        var defeated: Boolean = participant.defeated
        var actionPoints: Int = participant.actionPoints
        var actedThisRound: Boolean = false
        var delayedThisRound: Boolean = false
        var skipNextTurn: Boolean = false
        var stunTurns: Int = 0
        val effects: TreeMap<String, StatusEffect> = TreeMap()

        fun toState(): TurnParticipantState = TurnParticipantState(
            id = id,
            initiative = initiative,
            team = team,
            actionPoints = actionPoints,
            maxActionPoints = actionPointBudget,
            defeated = defeated,
            actedThisRound = actedThisRound,
            delayedThisRound = delayedThisRound,
            skipNextTurn = skipNextTurn,
            stunTurns = stunTurns,
            effects = effects.values.toList(),
        )
    }

    private companion object {
        /** Initiative descending, then stable id ascending. */
        val initiativeComparator: Comparator<MutableParticipant> =
            compareByDescending<MutableParticipant> { it.initiative }
                .thenBy { it.id }
    }
}
