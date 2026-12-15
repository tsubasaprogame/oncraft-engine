# Race rules and AI opponents

`:race-rules` is a pure Kotlin/JVM module for deterministic race bookkeeping and a simple
waypoint-following driver. It has no Jolt, render, Jackson or wall-clock dependency, so the whole
rules model runs in ordinary JVM tests.

`:race-demo` owns a `RaceSession`, feeds it one observation per fixed 60 Hz step and maps the
opt-in `WaypointDriver` output onto extra Jolt cars. Physics, track geometry and vehicle tuning
are unchanged; `:physics-jolt` is not modified by this feature.

## Rules model

```kotlin
val config = RaceRulesConfig(
    lapCount = 2,
    checkpointCount = track.orderedCheckpoints.size,
    countdownTicks = 180, // 3 s at 60 Hz; 0 starts racing immediately
)
val session = RaceSession(config)

val result = session.step(
    tick = 1L,
    progress = listOf(
        RaceCarProgress("car", lapsCompleted = 0, nextCheckpointIndex = 1, progress = 0.25f),
    ),
)
```

| Type | Purpose |
|---|---|
| `RaceRulesConfig` | `lapCount >= 1`, `checkpointCount >= 1`, `countdownTicks >= 0` |
| `RacePhase` | `COUNTDOWN`, `RACING`, `FINISHED`; transitions are one-way |
| `RaceCarProgress` | Per-car `id`, `lapsCompleted`, `nextCheckpointIndex` and optional lap `progress` |
| `RaceSession` | Explicit-tick state machine, lap timing and standings |
| `RaceCarState` / `RaceStanding` | Immutable diagnostics snapshots |
| `RaceEvent` | `PhaseChanged`, `LapCompleted`, `CarFinished` transitions |
| `RaceTicks` | Tick/seconds conversion at `60` ticks per second |

`RaceSession.step(tick, progress)` requires a non-negative, strictly increasing tick. The session
never reads a clock, so tests can fast-forward by passing larger tick values. Progress entries are
validated and processed in id order, which makes finish positions and event order independent of
the caller's list order.

## Tick and countdown semantics

* Tick `0` is the first countdown tick.
* With `countdownTicks = N`, ticks `0..N-1` are `COUNTDOWN`; the first `RACING` tick is `N`.
* The race clock starts at the first tick observed while racing (normally `N`).
* `countdownRemainingTicks` is `N - (currentTick + 1)`, clamped to zero.
* During `COUNTDOWN` the demo forces the player and every bot to `IDLE`; stored player input is
  applied from the first physics step that runs while the session is `RACING`.

Skipping ticks is allowed and deterministic: the phase and countdown are derived from the explicit
tick value, not from the number of `step` calls.

## Laps, lap times and finishing

* A lap completes when `lapsCompleted` increases by exactly one between observations.
* `lapTicks = completionTick - lapStartTick`. The first lap starts at the race-start tick; later
  laps start at the previous completion tick.
* `lastLapTicks` stores the most recent lap; `bestLapTicks` stores the minimum.
* Times are whole ticks. At the demo's fixed 60 Hz rate, `60` ticks = `1.0 s`, `30` ticks =
  `0.5 s`; use `RaceTicks.toSeconds`/`formatSeconds`.
* A car finishes when `lapsCompleted >= lapCount`. Its `finishTick`, `finishPosition` and
  `finished` flag are recorded once.
* The session enters `RacePhase.FINISHED` when every car it has seen has finished. A single-car
  demo therefore finishes as soon as that car completes its final lap. Observations received
  after `FINISHED` keep the classification stable and never emit another lap or finish.

A jump of more than one lap between ticks is rejected (`lapsCompleted may increase by at most one
per tick`). A decrease is treated as a reset/teleport: the car's lap clock is re-baselined without
emitting a lap.

## Standings

`RaceSession.standings()` is deterministic:

1. Finished cars first, ordered by `finishTick`, then by ascending car id.
2. Unfinished cars by `lapsCompleted` descending, `nextCheckpointIndex` descending, lap
   `progress` descending, then ascending car id.

`progress` is the caller's fraction of the current lap in `0..1`. The demo feeds the physics
snapshot's `lapProgress`; a caller can supply a finer within-checkpoint value without changing the
rules module.

## Missing, added and removed cars

Cars omitted from a `step` call keep their last state and do not advance. A car seen for the first
time is registered on that tick; while racing its lap clock starts at the registration tick. A car
that disappears and later reappears continues from its last observed laps and checkpoint. This is
intentional: transports or scene loaders may omit an entity for a frame without erasing its race
history.

## WaypointDriver

```kotlin
val driver = WaypointDriver()
val input = driver.drive(
    DriverObservation(
        position = DriverPoint(x = 0f, z = 0f),
        headingRadians = 0f,
        speed = 8f,
        target = DriverPoint(x = 40f, z = 10f),
        nextTarget = DriverPoint(x = 0f, z = 35f),
    ),
)
// input.throttle / steer in -1..1, brake in 0..1, handbrake boolean
```

* Coordinates are world XZ metres. `headingRadians = 0` faces world `+Z`; positive angles turn
  towards world `+X`. This matches the car's local `+Z` forward and the mathematical yaw returned
  by the demo's Euler conversion.
* Steering uses `normalizeAngle(bearing - heading)` with wrap-safe normalization, so a target just
  across the `-pi`/`+pi` boundary does not produce a full-lock turn.
* Target speed falls from `maxSpeed` to `minSpeed` as the heading error grows between
  `sharpAngleRadians` and `slowAngleRadians`. At or beyond the slow angle the car brakes instead
  of accelerating.
* A target beyond `behindAngleRadians` at low speed starts a reverse burst. A car that stays below
  `stuckSpeedThreshold` for `stuckTicks` consecutive observations also reverses for
  `reverseTicks`, then resumes forward driving. Reverse uses `-reverseThrottle` and opposite
  steering.
* `nextTarget` blends the aim point towards the following checkpoint when the current target is
  within `lookAheadDistance`, which smooths corner entry.
* All outputs are finite and clamped. The controller uses no RNG and no clock; the same observation
  sequence from `reset()` always produces the same input sequence. The only internal state is the
  stuck counter and the remaining reverse burst.

The demo negates the driver's steer at the Jolt boundary because this wheel-controller wrapper
turns left for positive native steer input. The rules module keeps world-positive steering so its
tests and callers are not coupled to that quirk.

## Demo integration and ghost cars

`:race-demo` builds a `RaceSession` with `lapCount = 1` and `countdownTicks = 0` by default, so the
existing launcher behaviour is unchanged. Bots are opt-in:

```bat
gradlew.bat :race-demo:run -Doncraft.race.bots=2
rem or, for the launcher:
set JAVA_TOOL_OPTIONS=-Doncraft.race.bots=2
play-race.bat
```

`oncraft.race.bots` accepts `0..3`; the default is `0`. Invalid values make the demo exit with code
`2`. Each bot owns an independent `RaceSimulation` on the same track, starting from a fixed grid
offset. The race car collision layer deliberately excludes other cars, so opponents are **ghost
cars**: they neither push, block nor draft each other. They are rendered as distinct `bot-N`
entities with stable blue/amber/green colours; the player keeps the existing red `car` entity and
the chase camera stays on the player.

Pressing `R` restarts the demo race: the player and every bot simulation are reset to their grid
poses with zeroed checkpoints, laps, accumulator and physics tick, the `RaceSession` is restarted
to a fresh countdown (pending race events are cleared), and the grid is re-registered at tick zero.
The demo logs race events (`phase`, `lap`, `finish`, standings), the player's last/best lap and the
current phase at the usual 300-tick diagnostic line. `RaceDemoSimulation` also exposes `racePhase`,
`countdownRemainingTicks`, `lastLapTicks`, `bestLapTicks`, `playerFinished`, `standings`,
`botIds`, `botRaceSnapshots()` and `drainRaceEvents()` for tests and future HUD work.

## Determinism

The rules and driver are pure JVM code with no clock, RNG, hash-order iteration or parallel work.
Identical tick/progress feeds produce identical state, events and standings. The Jolt cars retain
the physics layer's existing platform caveats (same native binary, CPU features and worker count);
the rules module itself adds no new nondeterminism.

## Non-goals

* No Jolt vehicle, track or physics tuning changes.
* No car-vs-car collisions, damage, drafting or race contact.
* No render contract or protocol change.
* No HUD, menus, sound, save/replay or network integration.
* No path planner: the driver only follows the next checkpoint (plus one look-ahead target).

## Tests

```bash
./gradlew :race-rules:test :race-rules:check
./gradlew :race-demo:test :race-demo:check
```

`race-rules` tests cover countdown transitions, lap/best-lap/finish timing, standings and tie
breaks, missing/added cars, duplicate ids, invalid config/ticks/checkpoints, tick determinism,
steering sign and wrap safety, speed limiting, reverse/stuck recovery and driver determinism.
`race-demo` tests cover countdown input gating, bot forward progress, ghost-car entity ids/colours
and existing race snapshot behaviour. Jolt-dependent demo tests use `Assumptions` and skip with a
clear message on hosts where the native library is unavailable.
