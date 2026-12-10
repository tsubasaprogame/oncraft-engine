# WORLD-STREAMING: Deterministic World Streaming Coordinator

`docs/WORLD-STREAMING.md` describes `:world-streaming`, a pure Kotlin/JVM module that decides which
world cells should be resident around a moving camera. It is content-agnostic: it does not load
files, read OCPK packs, upload meshes to a GPU or talk to the renderer. Those operations live behind
the `CellSource` adapter boundary.

The module depends on `:core` only and has no Compose, LWJGL, JNI, socket, filesystem, RNG, wall
clock or thread dependency. It is the engine-level foundation for a large seamless world; it is not
a renderer integration and not an implementation of the existing 16 km floating-origin terrain
chunk pipeline.

## 1. Goals

- Stable 2D cell coordinates with floor semantics for negative world positions.
- A desired load ring, a larger retain ring and nearest-first load ordering.
- Distance-band LOD with downgrade hysteresis so cells do not thrash at boundaries.
- Per-tick load/unload budgets and a hard resident cap.
- Velocity-based prediction that moves the target ring ahead of the camera.
- Pin/unpin for gameplay-critical cells (player location, cutscene, quest object).
- Deterministic completion, failure, retry, cancellation and LOD reload paths.
- A monotonic event log and a stable diagnostics snapshot.
- No clock, no randomness, no hidden threads and no hash iteration order.

## 2. Module layout

```text
world-streaming/src/main/kotlin/org/oncraft/streaming/
  Vec2.kt             immutable 2D world-plane position/velocity
  CellCoord.kt        CellCoord/CellId/CellKey, rings, disks, floor conversion
  StreamingConfig.kt  validated radii, budgets, LOD bands, hysteresis, prediction, retries
  CellSource.kt       adapter boundary, LoadRequestId, CellHandle, results, ResidentCell
  StreamingEvent.kt   sealed event hierarchy, cancel/unload reasons
  StreamingStats.kt   stable counters and toText()
  WorldStreamer.kt    deterministic coordinator state machine
world-streaming/src/test/kotlin/org/oncraft/streaming/
  CellMathTest.kt
  StreamingConfigTest.kt
  StreamerLoadTest.kt
  StreamerPredictionTest.kt
  StreamerUnloadTest.kt
  StreamerLifecycleTest.kt
  StreamingDeterminismTest.kt
```

## 3. Coordinates and cells

```kotlin
val camera = Vec2(1200.0, -480.0)          // meters on the horizontal world plane
val config = StreamingConfig(cellSizeMeters = 64.0)
val cell = config.cellOf(camera)           // CellCoord(18, -8)
```

`CellCoord(x, z)` is the canonical `CellId` and `CellKey`. Natural ordering is `x` ascending, then
`z` ascending. Rings and disks use Chebyshev (king-move) distance:

| Helper | Meaning |
|---|---|
| `coord.disk(r)` | all cells within `r` steps, including the centre, sorted |
| `coord.ring(r)` | exactly the `8 * r` cells at `r` steps (`ring(0)` is the cell) |
| `coord.neighbors4()` | four orthogonal neighbours |
| `coord.neighbors8()` | same as `ring(1)` |
| `coord.chebyshevDistance(other)` | square-ring distance in cells |
| `coord.manhattanDistance(other)` | diagnostic helper |

World-to-cell conversion uses `floor`, not truncation:

```text
cellSize = 10 m
x = -0.1   -> cell -1
x = -10.0  -> cell -1   (an exact boundary belongs to the lower cell)
x = -10.1  -> cell -2
x =  9.999 -> cell  0
```

The current contract is deliberately 2D. A later 3D/layered world can add a layer field to the cell
identity or introduce a `CellLayer` key without changing the streamer, config or adapter shape.

## 4. Configuration

```kotlin
val config = StreamingConfig(
    cellSizeMeters = 64.0,
    loadRadiusCells = 4,
    retainRadiusCells = 8,
    maxLoadsPerTick = 8,
    maxUnloadsPerTick = 8,
    maxResidentCells = 1024,
    lodDistanceBands = listOf(0, 2, 4, 8),
    hysteresisCells = 1,
    predictionTicks = 4,
    retryLimit = 2,
)
```

| Field | Meaning |
|---|---|
| `cellSizeMeters` | world-plane size of one cell; must be finite and positive |
| `loadRadiusCells` | radius of the desired set; `0` means only the camera cell |
| `retainRadiusCells` | outer radius that protects residents; must be `>= loadRadiusCells` |
| `maxLoadsPerTick` | maximum new requests issued by one `update` |
| `maxUnloadsPerTick` | maximum resident unloads (including LOD reloads) per `update` |
| `maxResidentCells` | cap on resident + in-flight cells |
| `lodDistanceBands` | strictly increasing upper distances for LOD `0`, `1`, ... |
| `hysteresisCells` | extra distance a resident may keep before downgrading |
| `predictionTicks` | projection horizon in ticks; `0` disables prediction |
| `retryLimit` | maximum retries after the initial failed load |

Validation rejects negative radii/budgets, `retainRadiusCells < loadRadiusCells`, an empty or
non-increasing LOD band list, a last band smaller than the load radius, `maxResidentCells < 1`, and
non-finite or non-positive cell sizes.

## 5. Rings, LOD and hysteresis

The desired region is the union of two square disks:

- the disk of `loadRadiusCells` around the actual camera cell;
- the disk of `loadRadiusCells` around the predicted cell
  (`cameraPosition + velocity * predictionTicks`).

The retain region is the same union with `retainRadiusCells`. The union means the current area is
never dropped just because prediction points elsewhere, while the area ahead is prefetched.

LOD is based on the distance to the **actual** camera cell:

```text
bands = [0, 2, 4, 8]
distance 0..0 -> LOD 0
distance 1..2 -> LOD 1
distance 3..4 -> LOD 2
distance 5..8 -> LOD 3
```

The last band must cover the load radius, so every desired cell has a defined LOD. LOD `0` is always
the nearest band.

Hysteresis delays only **downgrades**. A new or loading cell gets the exact band LOD. A resident cell:

- upgrades immediately when it enters a finer band;
- keeps its current LOD while `distance <= bands[currentLod] + hysteresisCells`;
- downgrades to the exact band LOD once it moves farther than that.

For example, with `bands = [0, 1, 3]` and `hysteresisCells = 1`, a LOD `0` cell stays LOD `0` at
distance `1`, and becomes LOD `2` at distance `2`. This removes oscillation at the boundary without
adding detail latency.

## 6. Update model, budgets and ordering

`WorldStreamer.update(cameraPosition, velocity, tick)` runs the same phases in a fixed order:

1. Apply completed/failed results from `CellSource.pollResults()`.
2. Convert the camera and predicted positions to cells and build the load/retain regions.
3. Prune retry/terminal-failure records that left the retain region.
4. Cancel in-flight requests that left the retain region or whose target LOD changed.
5. Unload residents outside the retain region, farthest-first.
6. Enforce `maxResidentCells` by unloading non-desired residents, farthest-first.
7. Apply LOD changes to residents inside the desired region.
8. Issue new loads, nearest-first, up to the load budget.

New loads are ordered by:

1. Chebyshev distance to the camera cell ascending (nearest first);
2. target LOD ascending (finer first);
3. `CellCoord` natural order ascending (stable tiebreak).

No load is issued if `resident + loading` would exceed `maxResidentCells`. Cancellations caused by
stale in-flight requests are not resident unloads and do not consume the unload budget; all resident
removals, including LOD reloads, do.

`tick` is a caller-owned, non-decreasing simulation tick. It is used for diagnostics and retry
records only; the module never uses wall-clock time.

## 7. Adapter boundary

```kotlin
interface CellSource {
    fun requestLoad(coord: CellCoord, lod: Int): LoadRequestId
    fun pollResults(): List<CellSourceResult>
    fun cancel(requestId: LoadRequestId)
    fun unload(cell: ResidentCell)
}

sealed class CellSourceResult {
    data class Completed(val requestId: LoadRequestId, val handle: CellHandle) : ...
    data class Failed(val requestId: LoadRequestId, val reason: String) : ...
}
```

`requestLoad` is synchronous and only returns a token; real work may happen on caller-owned threads.
`pollResults` is called once per update; the streamer sorts results by cell before applying them, so
adapter return order does not affect engine state. `cancel` stops a request that is no longer needed
and `unload` releases the resource behind a `CellHandle`.

`CellHandle` and the source's payload are opaque to the streamer. A later adapter can map a handle to
an OCPK entry, a terrain chunk mesh, a GPU buffer or a decoded JSON payload. After `cancel` an
adapter should not report a result; a late result for an unknown request is ignored by the streamer.
The adapter remains responsible for releasing any resource it created.

## 8. Prediction and pinning

Prediction expands the desired and retain regions toward
`cameraPosition + velocity * predictionTicks`. Velocity is measured in meters per tick. Prediction
prefetches ahead of the camera and does not remove the current camera ring.

```kotlin
streamer.pin(CellCoord(12, -4))     // protect a player/cutscene cell, load at LOD 0
streamer.unpin(CellCoord(12, -4))
```

Pinned cells are always part of the desired set, are loaded at LOD `0` when not resident, and are
never unloaded. An already resident pinned cell keeps its current LOD; pinning never forces a
reload. Unpinning lets the normal retain/load rules take over again.

## 9. LOD changes

When a resident cell's target LOD changes, the streamer emits `LodChanged(coord, from, to)`, unloads
the old resident (reason `LOD_CHANGED`) and queues a load at the new LOD. This is a reload, so it
consumes both an unload and a load slot. If a budget is exhausted the change is deferred to a later
tick and the old resident stays in place. Pinned residents are not reloaded while pinned.

A load that is still in flight when the target LOD changes is cancelled with
`CancelReason.LOD_CHANGED` and may be reissued in the same update with the new LOD.

## 10. Completion, failure, retry and cancellation

- `Completed` moves a cell from `loading` to `resident` and records its opaque handle.
- `Failed` emits `LoadFailed`; if the attempt is below `retryLimit`, a `RetryScheduled` event is
  emitted and the next update may reissue the request with `attempt + 1`.
- After the retry limit the cell enters a terminal-failure set and is not retried automatically
  until it leaves the retain region or `retry(coord)` is called.
- A request outside the retain region is cancelled and removed from both the loading set and the
  request-id map. A result for that request is ignored, so no stale request or resident leaks.
- A request inside the retain region but outside the desired ring is allowed to finish; it becomes
  resident and is unloaded normally when the retain region moves away.

## 11. Events and statistics

`drainEvents()` returns queued events FIFO. Sequence numbers are strictly increasing and never
rewind after draining. Events are:

`LoadRequested`, `LoadCompleted`, `LoadFailed`, `RetryScheduled`, `LoadCancelled`, `Unloaded`,
`LodChanged`, `Pinned`, `Unpinned`.

`stats()` returns a `StreamingStats` with resident/visible/loading/pinned counts, cumulative
requested/completed/failed/cancelled/unloaded/retried counters, the most recent per-tick budget use,
and the configured budgets. `residentCells()`, `visibleCells()` and `loadingCells()` are always
sorted by `CellCoord`. `visibleCells()` means residents inside the most recent geometric load ring;
pinned residents outside the ring are resident but not visible by that definition.

`stats().toText()` is a stable layout for tests and logs, not a machine format.

## 12. Determinism

The streamer keeps state in `TreeMap`/`TreeSet` keyed by `CellCoord` or `LoadRequestId`. Source
results are resolved and sorted by cell before being applied. There is no wall clock, no RNG, no
`HashMap` iteration in any observable path and no hidden thread. Given the same source outputs and
the same call sequence, resident sets, event sequences and stats are identical on every JVM.

## 13. Limits and non-goals

- No file, pack, network or GPU I/O; everything real belongs to a `CellSource` adapter.
- No renderer integration or `RenderSnapshot` changes yet.
- No collision, physics, navigation, terrain generation, vegetation or asset cooking.
- No multiplayer authority or prediction reconciliation. The module is a local single-player
  coordinator; a networked world would feed it an authoritative camera/cell stream.
- No 3D layers yet; the 2D contract is the documented extension point.
- Not thread-safe. Drive it from one simulation thread, like `GameLoop`.

## 14. Path toward an ATS-like seamless world

The module already provides the policy layer for a huge seamless world: cell identity, desired and
retain rings, distance LOD, prediction, pinning, budgets, retries and an adapter boundary. A later
wave can attach content without changing this contract:

1. An OCPK/terrain adapter implements `CellSource`, maps `CellHandle` to a pack entry or a cooked
   terrain chunk, and performs decode/upload on caller-owned worker threads.
2. A world generator/adapter supplies cells for huge coordinates and feeds them into the same rings.
3. A render bridge consumes `residentCells()`/`visibleCells()` plus LOD as versioned render messages;
   it does not call the streamer directly from the GL thread.
4. Save/replay captures the camera/tick stream and a source fixture so streaming decisions replay
   deterministically.
5. Vertical layers and non-square cell shapes can be added as a new coordinate/config variant once
   terrain and interiors need them.

## 15. Verification

```bash
./gradlew :world-streaming:test :world-streaming:check --console=plain
```

The test suite covers cell math (including negative coordinates), ring/disk selection, LOD bands and
hysteresis, budgets and nearest-first ordering, prediction, retain/unload/pin/cap behavior,
completion/failure/retry/cancel paths, LOD reload semantics and identical-sequence determinism.
