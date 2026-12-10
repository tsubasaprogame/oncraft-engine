# Net Prediction (client-side prediction and reconciliation)

`:net-prediction` is a deterministic, socket-free foundation for client-side prediction over the
generic host-authoritative `NetworkWorld` from `:net-mode`. A client applies its local input
immediately, keeps a bounded per-tick history, and reconciles against canonical server snapshots by
replaying only the inputs the server has not acknowledged yet.

This is engine foundation, not a production multiplayer stack. It adds no protocol fields, no
renderer code and no wall-clock or thread behaviour. `:net-mode` remains authoritative; the new
module consumes its snapshots.

## Module layout

| Module | Responsibility |
|---|---|
| `:net-mode` | Existing TCP host/client, deterministic `NetworkWorld`, snapshots, additive state export/restore. |
| `:net-prediction` | Prediction config/history, `PredictionEngine`, error metrics, headless simulation demo. |

`:net-prediction` depends on `:net-mode`, `:net-protocol` (for `NetCommand`) and `:core`. It does
not depend on sockets, threads, Jackson, Compose, LWJGL, the render contract, race, physics, ECS or
UI.

Source packages:

```text
org.oncraft.net.prediction
  PredictionConfig      validated history/replay/smoothing settings
  PredictedInput        one local input frame at a predicted tick
  PredictionHistory     bounded per-tick input + predicted local state
  PredictionEngine      prediction world, reconcile/replay, stats, visual pose
  PredictionStats       stable bookkeeping and toText()
  ReconcileOutcome      deterministic result of one snapshot
  demo.PredictionSimulationDemo  headless host + client with scripted latency/loss
```

## Additive state API in `:net-mode`

The protocol `Snapshot.state` is still the unchanged six-decimal canonical JSON. Two additive APIs
sit next to it:

```kotlin
fun NetworkWorld.snapshotState(): NetworkWorldState
fun NetworkWorld.restore(state: NetworkWorldState): Result<Unit>
fun NetworkWorld.validateCommands(commands: List<NetCommand>): Result<Unit>
```

`NetworkWorldState` contains the tick and a canonical list of `PlayerWorldState`:

```kotlin
data class PlayerWorldState(
    val playerId: String,
    val x: Double, val y: Double,
    val vx: Double, val vy: Double,
    val heading: Double,
    val thrust: Double, val turn: Double, val brake: Double,
)
```

- Full-precision doubles and pending controls are preserved, so `snapshotState()` followed by
  `restore()` continues the identical trajectory.
- Players are strictly sorted by `playerId`; order is stable and independent of join order.
- `restore` replaces the whole world. It rejects a negative tick, duplicate or unsorted ids, invalid
  ids, non-finite numbers, headings outside `[-PI, PI)`, controls outside their ranges and a player
  count above the world's `maxPlayers`, without mutating the world.
- `NetworkWorldState.parse` reads the existing snapshot state JSON. The wire format has no controls,
  so absent `thrust`/`turn`/`brake` are parsed as `0.0`. `NetworkWorldState.fromSnapshot` additionally
  checks that the state tick and player ids match the snapshot header.
- `NetworkWorldState.toSnapshot()` writes the same canonical snapshot bytes as
  `NetworkWorld.snapshot()`; prediction can therefore expose a display snapshot without changing
  the wire contract.
- Existing `snapshot()`, `applyCommands()`, `step()` and host/client behaviour are unchanged.

## Tick, history and replay model

The server tick `T` is the state after the step that consumed inputs for ticks `< T`. A local input
recorded at predicted tick `p` is consumed by the step `p -> p + 1`.

```text
predicted tick:   0    1    2    3    4    5
local input:     i0   i1   i2   i3   i4
state:           s0   s1   s2   s3   s4   s5
                           ^
                  server snapshot at T = 2
replay:           i2   i3   i4              -> predicted tick stays 5
```

`PredictionHistory` stores, for each tick, the canonical `PredictedInput` and the local state at that
tick. It keeps at most `PredictionConfig.historyTicks` entries, discards acknowledged entries with
`discardBefore(T)` and rejects repeated or rewound ticks. During replay the stored state at each tick
is refreshed, so later error metrics compare against the trajectory that was actually predicted.

`PredictionEngine.applyLocalInput(commands)`:

1. validates the frame without mutating the world (`NetworkWorld.validateCommands`);
2. applies the commands at the current predicted tick and steps exactly once;
3. records the tick, commands and the state before the step.

An invalid frame leaves both the world and the history untouched. A command frame is applied once;
replay starts from an authoritative snapshot and never re-applies already recorded history in place.

## Reconciliation

`PredictionEngine.reconcile(snapshot)` first parses the snapshot state and validates it. It never
throws for a malformed snapshot; it returns a validation failure and leaves the previous prediction
intact.

| Situation | Outcome | State effect |
|---|---|---|
| First valid snapshot | `INITIALIZED` | Replace the world, clear history, no replay. |
| Same server tick as last applied | `IGNORED_DUPLICATE` | No state or stat change; idempotent. |
| Older server tick | `IGNORED_OLD` | No state or stat change. |
| Snapshot tick ahead of predicted tick | `RESYNC_AHEAD` | Install authority, clear history, no replay. |
| Snapshot lacks the local player | `MISSING_LOCAL_PLAYER` | Apply remote players, clear history; local input fails until a later snapshot contains the player. |
| Lag `<= maxReplayTicks` and history contiguous | `RECONCILED` | Install authority at `T`, replay `[T, predictedTick)`. |
| Lag `> maxReplayTicks`, gap or trimmed history | `RESYNC_HISTORY` | Install authority at `T`, clear history, report zero replay. |

After a successful replay the predicted tick is unchanged. Remote players are copied from the
snapshot and are **not** put into the prediction world; they stay frozen at authoritative values
until the next snapshot. Local physics is player-independent in `NetworkWorld`, so replaying only
the local player is exact.

The engine requires the same `stepSeconds` as the host. The wire snapshot does not carry the
simulation step, so a mismatch cannot be detected from a snapshot alone.

## Error metrics

At an applied server tick `T`, before replacing the state, the engine compares the local state it had
predicted at `T` with the authoritative state:

```text
positionError = sqrt((predicted.x - authoritative.x)^2 + (predicted.y - authoritative.y)^2)
headingError  = abs(normalizeAngle(predicted.heading - authoritative.heading))   // 0..PI
```

Both values use `StrictMath` and are stable across platforms. `errorAvailable` is false when the
snapshot initialised the engine, lacked the local player, was ahead of prediction or the retained
history no longer covers `T`.

`PredictionStats` exposes the predicted tick, last server tick, replay count for the last reconcile,
total replay count, both errors, cumulative corrections, history size, last outcome and local-player
presence. `toText()` is a stable single line with six-decimal `Locale.ROOT` numbers.

## Correction smoothing

`PredictionConfig.correctionSmoothing` is presentation-only:

- `0.0` (default) snaps the visual pose to the corrected state;
- values in `(0, 1)` keep `previous predicted pose - new predicted pose` as a temporary visual
  offset and decay it by `1 - correctionSmoothing` on every subsequent `applyLocalInput` step.

`PredictionEngine.visualPose()` returns `localPlayerState() + offset`. The simulated state, replay
and error metrics are never modified by smoothing. Use `localPlayerState()` for gameplay and
`visualPose()` only for drawing.

## Headless demo

```powershell
.\gradlew.bat :net-prediction:run --console=plain
.\gradlew.bat :net-prediction:run --args="--ticks 240 --input-delay 2 --snapshot-delay 2 --drop-every 9" --console=plain
```

`PredictionSimulationDemo` runs a plain `NetworkWorld` as host and a `PredictionEngine` as client.
Local input reaches the host after `inputDelayTicks`; snapshots reach the client after
`snapshotDelayTicks`; every `dropEveryNthSnapshot`th snapshot is lost. There are no sockets or
threads; the loop is the clock.

Example output:

```text
net-prediction-demo: ticks=240 hostTick=240 predictedTick=240 snapshotsProduced=240 snapshotsDelivered=214 snapshotsDropped=26 reconciliations=214 maxLivePositionError=0.083241 maxReconcilePositionError=0.050208 finalLivePositionError=0.000000 finalReconcilePositionError=0.000000 corrections=214 historySize=0 passed=true
net-prediction-demo: stats predictedTick=240 lastServerTick=240 replayCount=0 totalReplayCount=213 positionError=0.000000 headingError=0.000000 corrections=214 historySize=0 lastOutcome=RECONCILED localPlayerPresent=true errorAvailable=true
```

The report is deterministic for a given configuration. `passed` requires produced/delivered
snapshots, the configured loss, applied reconciliations, bounded live and reconciliation error and a
history within `historyTicks`. With zero delay and zero loss the same report measures only
six-decimal wire quantisation.

## Wire-up in `:net-render-demo`

The engine is integrated behind the opt-in `--prediction` flag documented in
[NET-RENDER.md](NET-RENDER.md); the default demo path is unchanged.

```powershell
.\gradlew.bat :net-render-demo:run --args="--solo --bots 1 --prediction" --console=plain
.\gradlew.bat :net-render-demo:run --args="--solo --bots 1 --prediction --prediction-delay-ticks 3" --console=plain
.\gradlew.bat :net-render-demo:run --args="--solo --smoke --prediction --prediction-delay-ticks 2 --bots 1" --console=plain
```

`NetPredictionSession` in `:net-render-demo` is the thin caller:

1. `NetworkClient` stays the transport. Every new `Snapshot.state` is parsed and fed to the session
   in arrival order; `PredictionEngine.reconcile` does the validation and ignoring.
2. The local input frame is computed once per loop tick (native coalesced input with `--net-input`,
   otherwise the deterministic solo script). That exact list is sent to the host and passed once
   to `applyLocalInput`, which steps the prediction world exactly one fixed tick.
3. `--prediction-delay-ticks N` buffers later snapshots until `N` newer ones have arrived. The first
   snapshot initialises immediately (there is no authoritative state to predict from before it), so
   with `N > 0` the predicted tick runs ahead and reconciliation replays the unacknowledged inputs.
4. The session builds a merged `WorldSnapshot`: predicted local player + remote players from the
   newest authoritative snapshot, sorted by id. It is converted to the existing canonical
   `WorldSnapshot` shape before `NetRenderMapper` sees it, so the schema-v1 render contract and the
   native client are untouched.
5. Publish happens when the merged canonical state changes, so the local box moves between server
   snapshots and a reconciliation correction at an unchanged tick is still visible.

Prediction is accepted only with a local client (`--solo` or `--client`). With `--host` the CLI
rejects it, and `--prediction-delay-ticks` without `--prediction` is a usage error. In `--client`
mode without local input the session still reconciles snapshots, but there is no local input to
predict ahead; combine it with `--net-input` for visible prediction.

### Diagnostics

The demo prints the engine stats plus demo-side error tracking every 120 ticks and in the smoke /
final summary:

```text
net-render-demo: prediction predictedTick=120 lastServerTick=117 replayCount=3 totalReplayCount=348 positionError=0.000001 headingError=0.000000 corrections=116 historySize=3 lastOutcome=RECONCILED localPlayerPresent=true errorAvailable=true maxPositionError=0.000001 finalPositionError=0.000001 maxHeadingError=0.000001 reconciliations=117 delayTicks=3 pendingSnapshots=3
```

`positionError` is the final measured error at the last applied server tick, `maxPositionError` the
largest measured error over the run, `corrections` every applied snapshot after initialisation,
`reconciliations` the applied snapshots excluding ignored duplicates/older ones, and
`pendingSnapshots` the delay buffer depth.

Remote players stay frozen between applied snapshots and will visibly step until interpolation is
added (see limits).

## Tests

```powershell
.\gradlew.bat :net-mode:test :net-prediction:test :net-prediction:check --console=plain
```

Coverage:

- `NetworkWorldStateTest` in `:net-mode` — exact round-trip including controls, exact continuation,
  wire-state parse/re-export, malformed/duplicate/unsorted/missing/non-finite state rejection,
  player bound, snapshot header consistency and canonical snapshot bytes.
- `PredictionEngineTest` — initialization, step parity with a reference world, replay to the
  predicted tick, duplicate/old/ahead snapshots, replay limit and trimmed history, remote sync,
  missing local player, wrapped error metrics, invalid snapshots, smoothing and determinism.
- `PredictionHistoryTest` — trimming, duplicate/rewound ticks, discard, contiguous ranges and state
  refresh.
- `PredictionConfigTest` — config, player-id and step validation.
- `PredictionSimulationDemoTest` — bounded tracking with latency/loss, zero-delay exactness and
  deterministic reports.
- `NetPredictionSessionTest` in `:net-render-demo` — predicted snapshot before the next server
  snapshot, lockstep and delayed reconciliation against a real `NetworkWorld`, duplicate/old
  snapshot handling, remote players from the newest snapshot, stable merged ordering and mapper
  ids/colours/camera.
- `NetRenderSoloSmokeTest` — bounded `--solo --smoke --prediction` run without a native window;
  exits `0` and reports entities, CHASE camera and prediction diagnostics.

## Limits and non-goals

- No rollback or prediction of remote players; they are frozen at the latest snapshot.
- No interpolation, extrapolation or visual smoothing of remote players.
- No anti-cheat, authentication, encryption, rate limiting or server validation beyond the existing
  `NetworkWorld` command checks.
- No input-delay compensation: with a fixed one-way input delay the client is ahead of the server's
  applied input by that delay, so steady-state reconciliation error is bounded by motion over the
  delay rather than zero.
- No history persistence across process restarts and no per-player prediction for multiple local
  players; one `PredictionEngine` owns one local player.
- No protocol, render contract, socket, thread or wall-clock changes. The module is caller-driven
  and deterministic.
- The `--prediction` wire-up is a loopback demo integration, not a gameplay or production
  multiplayer stack. It predicts only the local player, does not predict or interpolate remote
  players, has no rollback, lag compensation, input delay or multiple local players, and is off by
  default in the launcher. `--prediction-delay-ticks` is a deterministic loopback latency model,
  not a network emulator.
