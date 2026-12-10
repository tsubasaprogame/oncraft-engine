# TURN-SCHEDULER: Deterministic Turn and Round Scheduling

`docs/TURN-SCHEDULER.md` describes `:turn-scheduler`, a pure Kotlin/JVM module for turn order,
rounds, phases, action points and timed status entries. It depends on `:core` only and has no
LWJGL, Compose, JNI, socket, filesystem, RNG or wall-clock dependency.

The module is genre-neutral: tactics, roguelikes, board/card games, 4X and party RPGs can all use
the same scheduling model. It deliberately does **not** implement combat rules. Damage, hit
chances, status modifiers, AI, objectives and victory conditions belong to the caller.

## 1. Goals

- Explicit, deterministic order: initiative descending with a stable id tiebreak.
- Optional team alternation for party-style battles.
- Rounds that increment only when the order wraps, never on interrupts.
- Explicit `START -> ACTION -> END` phases with a per-turn action-point budget.
- Timed status entries that tick and expire at documented boundaries without applying gameplay
  effects.
- Skip, delay, stun and interrupt primitives with deterministic semantics.
- A monotonic event log and a stable snapshot for tests, logs and debug overlays.
- No clock, no randomness and no hash iteration order.

## 2. Module layout

```text
turn-scheduler/src/main/kotlin/org/oncraft/turn/
  TurnIds.kt          ParticipantId, TeamId and identifier validation
  TurnModels.kt       TurnParticipant, TurnSchedulerConfig, StatusEffect
  TurnTypes.kt        TurnOrderMode, TurnPhase, EffectTiming, SkipReason, BattleEndReason
  TurnEvent.kt        sealed TurnEvent hierarchy
  TurnSnapshot.kt     TurnParticipantState, TurnSnapshot and toText()
  TurnScheduler.kt    the scheduler state machine
turn-scheduler/src/test/kotlin/org/oncraft/turn/
  TurnOrderTest.kt
  TurnLifecycleTest.kt
  TurnPhaseTest.kt
  TurnEffectTest.kt
  TurnDeterminismTest.kt
  TurnValidationTest.kt
```

## 3. Participants and identities

```kotlin
val hero = TurnParticipant(
    id = ParticipantId("hero"),
    initiative = 20,
    team = TeamId("party"),
    actionPoints = 2,
)
val scheduler = TurnScheduler(participants = listOf(hero))
```

| Type | Purpose |
|---|---|
| `ParticipantId` | validated, comparable actor id; natural order is lexicographic |
| `TeamId` | optional side used by team alternation |
| `TurnParticipant` | immutable configuration: id, initiative, team, action-point budget, initial defeated flag |
| `TurnSchedulerConfig` | `orderMode`: `INITIATIVE` (default) or `SIDE_ALTERNATION` |
| `StatusEffect` | id, remaining turns and timing boundary; no gameplay payload |

Identifiers are not case-folded or trimmed silently. Blank names, surrounding whitespace and ISO
control characters are rejected. `"Hero"` and `"hero"` are different ids. Duplicate participant ids
are rejected in the constructor and in `add`.

`TurnParticipant.actionPoints` is the per-turn budget, not a live counter. It must be
non-negative; the live counter is visible in `TurnParticipantState.actionPoints`.

## 4. Ordering

### Initiative order

1. Initiative descending.
2. Equal initiative: `ParticipantId` ascending.

The roster is stored in a `TreeMap` keyed by `ParticipantId`, so every snapshot and event that
iterates the roster is independent of insertion order and of hash iteration.

### Side alternation

`TurnOrderMode.SIDE_ALTERNATION` groups participants by `TeamId`:

1. Sort everyone by initiative descending, id ascending.
2. Create groups in first-appearance order. A participant without a team is a singleton side.
3. Sort each group by the same initiative comparator.
4. Interleave groups round-robin: first member of every group, second member of every group, and
   so on. Exhausted groups are skipped.

Example: `a1(red,30)`, `b1(blue,20)`, `solo(25)`, `a2(red,10)`, `b2(blue,5)` produces
`a1, solo, b1, a2, b2`.

Defeated and removed participants never appear in the order and never receive a turn. The exposed
`order` is the full current-round order: non-delayed participants first, delayed participants at the
end, defeated participants excluded.

### Initiative changes

`setInitiative(id, value)` updates the roster immediately. The active turn is **not** interrupted;
the next selection uses the new order. This keeps the scheduler deterministic without allowing a
mid-turn surprise reorder of the actor that is already acting. No event is emitted for a pure order
change; `snapshot()` and `order` expose it.

## 5. Rounds and wrap semantics

- `round` starts at `0`: no battle has started.
- The first `next()` creates round `1` and emits `RoundStarted(1)`.
- A round ends only when **every eligible participant has acted** (including delayed and skipped
  turns) and `next()` needs to wrap. Then:
  1. `RoundEnded(round)` is emitted.
  2. `ON_ROUND_END` effects tick for every eligible participant.
  3. `round` increments, acted/delayed flags reset and action points refresh.
  4. `RoundStarted(newRound)` is emitted.
  5. `ON_ROUND_START` effects tick.
- `insertNext` interrupts never increment the round. They are consumed before the normal order and
  the battle continues in the same round afterwards.
- Empty roster: `next()` returns `null`, `round` stays `0` and no events are emitted. Participants
  can be added later.
- If a battle has started and no non-defeated participant remains (for example the last actor was
  defeated or removed), the scheduler emits `BattleEnded(NO_ACTIVE_PARTICIPANTS)` and further
  `next()` calls return `null`.
- `endBattle()` stops scheduling explicitly and emits `BattleEnded(EXPLICIT)`.

A participant added mid-battle joins the current round as unacted and may act before the round
wraps. Adding after the battle ended is rejected.

## 6. Turns, phases and action points

A normal turn is:

```text
START -> ACTION -> END
```

- `next()` ends any active turn, advances past auto-skipped turns, starts the next actionable turn
  and returns its id (or `null`).
- A turn starts in `START`. `TurnStarted` is emitted, action points refresh to the participant's
  budget, then `ON_TURN_START` effects tick.
- `advancePhase()` moves one step and emits `PhaseChanged`.
- Entering `END` ticks `ON_TURN_END` effects exactly once.
- `endTurn()` marks the participant as acted and clears the active turn. If the turn is still in
  `START` or `ACTION`, it moves directly to `END` first.
- `skip()` emits `ParticipantSkipped(MANUAL)` and then ends the turn normally.
- `delay()` ends the turn without marking the participant as acted and places it at the end of the
  current round.

Action points are refreshed at **round start** and again at **turn start** to the participant's
`TurnParticipant.actionPoints` budget. `spendActionPoints(cost)` is allowed only in
`TurnPhase.ACTION`; negative costs and overspending are rejected. A zero budget is legal and still
allows a turn (with free actions only).

## 7. Status effects and timing

Effects contain only `id`, `remainingTurns` and `timing`. They never mutate combat values; the
caller observes `EffectTicked` and applies its own rules outside the scheduler.

| Timing | Ticks when |
|---|---|
| `ON_TURN_START` | after `TurnStarted` for that participant, before the skip/stun decision |
| `ON_TURN_END` | when the turn enters `END`, including skipped and delayed turns |
| `ON_ROUND_START` | after `RoundStarted`, for every eligible participant |
| `ON_ROUND_END` | after `RoundEnded`, for every eligible participant |

Rules:

- Effects tick in effect-id order. Round effects tick participants in the current base order
  (initiative/side order, independent of delay).
- A tick reduces `remainingTurns` by one and emits `EffectTicked` with the new value.
- A tick to `0` removes the effect and emits `EffectTicked(0)` immediately followed by
  `EffectExpired`.
- A skipped turn still ticks turn-start and turn-end effects, so stuns and timed effects always
  progress.
- Duplicate effect ids for one participant are rejected. Effects on a participant that has never
  received a turn still tick at round boundaries.

## 8. Skip, delay, stun and interrupts

| Primitive | Semantics |
|---|---|
| `skipNextTurn(id)` | One-shot flag; the participant's next turn is started, emits `ParticipantSkipped(SKIP_NEXT_TURN)`, and ends immediately. Re-arming is idempotent. |
| `stun(id, turns)` | Stores `max(existing, turns)` future auto-skipped turns. Each consumes one counter and emits `ParticipantSkipped(STUN)`. A turn already active is not interrupted. |
| `skip()` | Forfeits the active turn and emits `ParticipantSkipped(MANUAL)`. Counts as acted for the round. |
| `delay()` / `delayToEnd()` | Moves the active turn to the end of the current round; the participant does not count as acted yet. |
| `delay(id)` / `delayToEnd(id)` | Moves an upcoming participant to the end of the current round. |
| `insertNext(id)` | Queues an interrupt before the normal order. It does not increment the round. An already-acted participant gets an extra interrupt turn. |

A skipped or delayed turn still emits `TurnStarted`, ticks `ON_TURN_START`, enters `END`, ticks
`ON_TURN_END` and emits `TurnEnded`. This is what makes stun counters and timed effects
deterministically expire. If both a stun counter and the skip-next flag are armed, stun is consumed
first and the flag stays armed for the following turn.

`delay` is allowed only for an upcoming participant that has not acted and has not already been
delayed this round. This prevents an infinite delay loop.

## 9. Event log

Mutating calls append `TurnEvent`s with a strictly increasing `sequence` starting at `1`.
`drainEvents()` returns queued events FIFO and clears the queue; it never mutates scheduler state or
rewinds sequence numbers.

| Event | Emitted when |
|---|---|
| `RoundStarted` / `RoundEnded` | round boundaries |
| `TurnStarted` / `TurnEnded` | any turn, including auto-skipped turns |
| `PhaseChanged` | `advancePhase` or a direct move to `END` |
| `EffectTicked` / `EffectExpired` | an effect loses a turn / reaches zero |
| `ParticipantAdded` / `ParticipantRemoved` | roster changes |
| `ParticipantDefeated` | a participant leaves the active order |
| `ParticipantSkipped` | manual skip, skip-next flag or stun |
| `ParticipantDelayed` | delay primitive |
| `TurnInserted` | interrupt scheduled |
| `BattleEnded` | explicit end or no active participants |

Initial roster entries do not emit `ParticipantAdded`; constructor participants are the baseline.
Later `add` calls do emit it.

## 10. Snapshot and diagnostics

`snapshot()` returns `TurnSnapshot`:

- `round`, `current`, `phase`, `order`, `ended`.
- `participants` sorted by `ParticipantId`, each with initiative, team, current/max action points,
  defeated/acted/delayed flags, pending skip/stun counters and effects.

`toText()` is intended for tests and logs. Its layout is stable but it is not a machine format.

## 11. Determinism

- No wall clock: turns advance only through explicit calls.
- No RNG: all timing and ordering derive from caller-provided configuration and counters.
- Stable iteration: `TreeMap` by `ParticipantId`; explicit comparators for initiative and side
  order; effects sorted by id.
- Event sequences are monotonic per scheduler.
- Repeating the same operation sequence on a fresh scheduler produces an equal snapshot and an
  equal event list (covered by `TurnDeterminismTest`).

The scheduler is not thread-safe. Drive it from one simulation thread.

## 12. Limits and non-goals

- No damage, healing, hit chance, resistances or combat resolution.
- No gameplay effect application: status entries are timers only.
- No AI, target selection, pathfinding or action validation beyond the action-point budget.
- No wall clock, tick rate or real-time scheduling.
- No networking, persistence, serialization or replay format in this module.
- No victory/defeat rules. The scheduler only ends when the caller says so or nobody can act.
- Stun counters are consumed one turn at a time; very large stun values imply proportionally many
  auto-skipped turns. Prefer values in the encounter's expected range.

## 13. Verification

```bash
./gradlew :turn-scheduler:test :turn-scheduler:check --console=plain
```

Tests cover initiative ordering and tiebreak, side alternation, add/remove/reorder, defeated skips,
delay/skip/stun, round wrap versus interrupts, phase transitions, action-point spend/refresh,
empty and single-participant rosters, effect timing/expiry/event order, deterministic replay,
snapshot text and invalid configuration.
