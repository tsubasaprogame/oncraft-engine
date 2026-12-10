# Deterministic card foundation (`:card-core`)

`:card-core` is a pure Kotlin/JVM state and zone engine for card games, deckbuilders, board games
and roguelike card combat. It models cards, decks, per-player zones, seeded library operations,
events and viewer-filtered snapshots. It is **not** a rules engine: card effects, costs, targeting,
combat resolution and win conditions belong to higher-level modules.

```kotlin
val table = CardTable.create(listOf("alice", "bob"))
val ids = table.addDeck(
    "alice",
    listOf(
        CardDefinition(CardDefinitionId("strike"), "Strike", tags = setOf("attack")),
        CardDefinition(CardDefinitionId("guard"), "Guard", tags = setOf("defense")),
    ),
)

table.shuffleLibrary("alice", SeededRandom(0xC0FFEEL))
val hand = table.draw("alice", 1)
val view = table.snapshot("alice")
println(view.toText())
```

The module depends on `:core` and `:procgen` only. It has no Jackson, Compose, render, native,
network, UI or wall-clock dependency and never calls a platform random source.

## Model

| Type | Responsibility |
|---|---|
| `CardDefinitionId` | Stable typed definition id; lexicographic order |
| `CardInstanceId` | Stable typed instance id; non-negative `Long` |
| `CardDefinition` | Rules-agnostic definition: id, name, tags, string metadata |
| `CardInstance` | One card: instance id, definition id, current owner, face-down hint |
| `CardDeck` | Detached definition lookup plus ordered instances |
| `DuplicatePolicy` | `ALLOW_COPIES` or `REJECT_COPIES` for deck input |
| `CardTable` | Players, zones, cards, operations, events and snapshots |
| `CardPlayerState` / `CardZoneState` | Read-only per-player zone view |
| `CardPlacement` | Current `(player, zone, index)` of a card |
| `CardCore.VERSION` | Version of the card state contract |

### Deck construction

`CardDeck.of(definitions, policy, owner, firstInstanceId)` turns every list entry into one
instance. Instance ids are allocated sequentially from `firstInstanceId` in list order, so the same
input always produces the same ids. `CardDeck.ofInstances(...)` accepts explicit instances and
requires that every instance references a known definition and that instance ids are unique.

* `DuplicatePolicy.ALLOW_COPIES` (default) allows repeated definition ids and creates separate
  instances.
* `DuplicatePolicy.REJECT_COPIES` fails with `DUPLICATE_DEFINITION` on a repeated definition id.
* Two entries with the same definition id but different names, tags or metadata always fail with
  `INCONSISTENT_DEFINITION`.
* Duplicate **instance** ids always fail with `DUPLICATE_CARD`, regardless of policy.

`CardTable.addDeck(player, definitions, ...)` uses table-allocated ids and continues the table id
sequence, so adding several decks can never collide. `CardTable.addDeck(player, deck, ...)` accepts
an explicit deck; deck instances must be unowned or owned by the target player.

## Zones and visibility

Standard zones are represented by `CardZone` and the `ZoneId` companion constants:

| Zone | Default visibility | Notes |
|---|---|---|
| `LIBRARY` | `HIDDEN` | Count only for every viewer; full debug sees all |
| `HAND` | `OWNER_ONLY` | Owner sees cards; other viewers see the count |
| `DISCARD` | `PUBLIC` | Cards and order are visible to everyone |
| `EXILE` | `PUBLIC` | Cards and order are visible to everyone |
| `PLAY` | `PUBLIC` | Cards and order are visible to everyone |

Custom zones are ordinary `ZoneId` values registered in `CardTableConfig.zones`, for example
`ZoneId("STACK")`. Each `ZoneConfig` carries a visibility and an optional `maxSize`. The configured
zone order is the stable order used by snapshots and diagnostics.

Index `0` is the **top** of every zone and `size - 1` is the **bottom**. The table maintains the
card order in each zone.

### One-zone invariant

Every registered card is in exactly one player zone, its `owner` matches that zone's player, and
its placement entry points at the same zone. `CardTable.checkInvariants()` verifies this explicitly
and throws `INVARIANT_VIOLATION` with a deterministic error list. `invariantsHold()` is the
non-throwing form. All mutating operations preserve the invariant.

### Viewer snapshots

`table.snapshot(viewer)` returns a `CardTableSnapshot`:

* `viewer = "alice"` — a known player. `OWNER_ONLY` zones are visible only to their owner.
* `viewer = null` — a spectator. Only `PUBLIC` zones are visible.
* `table.debugSnapshot()` — full server/referee view with every card visible.

`CardZoneSnapshot.count` is always the full zone size. `cards` contains only visible cards in
top-first order, and `hiddenCount` reports how many cards were filtered out. Hidden cards are
absent from the snapshot entirely, so `toText()` cannot leak their ids, names, tags or metadata.
A partially visible zone (for example one revealed card in a hidden library) exposes only the
revealed card and reports the rest through `hiddenCount`.

A card can be explicitly revealed with `table.reveal(instanceId)`. A revealed card is visible to
every viewer regardless of zone visibility. A face-down card is hidden from every viewer except its
owner and full-debug snapshots; `reveal` clears the face-down flag.

## Operations

All operations are explicit and single-threaded. Negative counts fail with `INVALID_COUNT`.

| Operation | Semantics |
|---|---|
| `shuffleLibrary(player, rng)` | Shuffles only the library with `ProcgenCollections.shuffle`; returns its size |
| `reshuffleDiscard(player, rng)` | Moves discard cards into the library, then shuffles the whole library; returns the number moved |
| `drawToHand(player, count, rng?)` / `draw(...)` | Draws top cards to the bottom of the hand in order |
| `mill(player, count)` | Moves up to `count` top library cards to the discard pile; stops at the library end |
| `discard(player, instanceId)` | Moves a card to the bottom of its owner's discard pile |
| `moveCard(instanceId, toZone, position?)` | Moves within the owner's zones |
| `moveCard(instanceId, toPlayer, toZone, position?)` | Moves across players and transfers ownership |
| `reveal(instanceId)` | Makes a card visible to everyone and clears face-down |
| `searchLibrary(player, predicate)` | Returns matching library ids top-first without mutating or emitting events |

### Positions

`CardPosition` supports:

* `Top` / `CardPosition.TOP` — index `0`.
* `Bottom` / `CardPosition.BOTTOM` — append after the current last card.
* `At(index)` / `CardPosition.at(index)` — zero-based index.

For a move, the index is interpreted **after** the card has been removed from its source zone. This
makes `moveCard(id, sameZone, At(index))` a deterministic reorder. A negative index fails with
`INVALID_POSITION`; an index greater than the destination size fails with
`POSITION_OUT_OF_BOUNDS`. A move into a different full zone fails with `ZONE_FULL` before any
mutation.

### Hand limit

The `HAND` zone's `maxSize` is the hand limit. `drawToHand` checks the limit before each draw. If
the hand is full, it stops, leaves the remaining cards in the library, and emits exactly one
`HandLimitExceeded` event with the limit, requested count and number actually drawn. Cards already
drawn stay in hand. Explicit `moveCard` into a full hand fails with `ZONE_FULL`.

### Empty library

`CardTableConfig.emptyLibraryBehavior` controls a draw that needs a card while the library is empty:

* `DRAW_NOTHING` (default) — stop drawing and return the cards drawn so far. No RNG is required.
* `RESHUFFLE_DISCARD` — move the discard pile into the library, append it below existing library
  cards, shuffle the whole library with the supplied `SeededRandom`, then continue drawing. The
  discard pile must be non-empty; otherwise the draw stops. The operation emits
  `LibraryReshuffled` before the following draw events.

With `RESHUFFLE_DISCARD`, an RNG is mandatory whenever the requested draws can exceed the current
library and the discard pile is non-empty. The table validates this before mutating, so a missing
RNG fails with `RNG_REQUIRED` and leaves the table unchanged. Drawing exhausts the current library
before the first reshuffle; a later empty library triggers the next reshuffle.

### Shuffle semantics

`shuffleLibrary` calls `ProcgenCollections.shuffle` on the current library list. The Fisher-Yates
loop walks `lastIndex downTo 1` and draws one `nextInt(i + 1)` per step, so the result is part of
the cross-JVM determinism contract. For seed `123`, the six-card order `a..f` becomes
`b, c, f, a, e, d` (instance ids `2, 3, 6, 1, 5, 4` for a freshly built deck). Shuffling does not
touch the hand, discard, exile or play zones.

`reshuffleDiscard` first moves the discard pile to the bottom of the library, then shuffles the
whole library; only the supplied RNG advances. The same seed and input always produce the same
draw sequence.

## Events

`CardTable` records `CardEvent` values in a deterministic log:

| Event | Emitted by |
|---|---|
| `LibraryShuffled` | `shuffleLibrary` |
| `CardDrawn` | each card drawn by `drawToHand` / `draw` |
| `CardMoved` | `moveCard` |
| `CardDiscarded` | `discard` |
| `CardMilled` | each card milled |
| `LibraryReshuffled` | `reshuffleDiscard`, including automatic reshuffles |
| `HandLimitExceeded` | a draw stopped by the hand limit |
| `CardRevealed` | `reveal` |

Sequences start at `1` and strictly increase for the lifetime of the table, including across
`drainEvents()` calls. `peekEvents()` returns a non-draining copy. Events are server/referee data
and are not viewer-filtered; use `snapshot(viewer)` for viewer-safe output.

## Determinism

For the same starting table, the same operations and the same explicit `SeededRandom` seeds, the
result is identical:

* no wall clock, `Random`, thread-local generator, `UUID` or platform RNG;
* no hash-ordered iteration: players, zones, cards and events use insertion/configuration order;
* tags and metadata are sorted before storage and snapshot rendering;
* instance ids are allocated sequentially per table or deck in input order;
* randomness exists only in the `SeededRandom` parameters of `shuffleLibrary`, `reshuffleDiscard`
  and `drawToHand`;
* the algorithm is covered by `CardDeterminismRulesTest`, which scans production sources and
  repeats a whole scenario.

## Save and replay implications

Card state is plain data: ids, definitions, instances, zone order, face-down flags, revealed flags
and the event sequence. No serialization framework is required by this module. Persist
`CardCore.VERSION` next to any saved or replayed card state. Increment it when instance-id
allocation, zone order, shuffle/draw/reshuffle semantics, event order or snapshot visibility rules
change. A replay must pin the same version and the same explicit seeds; a mismatch must not be
assumed to reproduce old draws.

## Limits and non-goals

* No card effects, costs, targeting, combat, scoring, turn structure or win conditions.
* No rules validation beyond ids, zones, ownership, capacities and positions.
* No UI, rendering, audio, animation or input.
* No networking, lobby, hidden-information transport or anti-cheat.
* No serialization format or migration framework.
* No thread safety: a table belongs to one game loop / thread.
* No implicit randomness or shuffling outside the operations listed above.
* No infinite loops: draws, mills and searches are bounded by requested counts and zone sizes.

## Tests

```bash
./gradlew :card-core:test :card-core:check --console=plain
```

The suite covers exact seeded shuffle, non-mutating shuffles, top-order draws, hand limits, both
empty-library behaviours, reshuffle determinism and ordering, missing-RNG validation, mill/discard,
top/bottom/index movement and bounds, zone capacity, card-in-one-zone invariants, custom zones,
player/zone validation, duplicate definitions/instances, ownership transfer, event order and
sequences, viewer visibility, revealed and face-down cards, debug snapshots, stable `toText`
formatting, repeated-scenario determinism and a source scan for platform randomness, clocks and
hash-ordered collections.
