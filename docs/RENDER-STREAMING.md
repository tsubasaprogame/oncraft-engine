# RENDER-STREAMING: OCPK cells to GPU residency

`docs/RENDER-STREAMING.md` describes `oncraft-render-streaming`, the Rust crate that connects the
Kotlin `:world-streaming-ocpk` cell convention to the GPU residency layer
(`oncraft-render-assets`). It loads `cell/<x>/<z>/lod<lod>` entries from an OCPK v1 `AssetStore`,
acquires every asset referenced by the cell payload through `GpuAssetCache`, keeps those leases
while the cell is resident, and releases all leases and handles when the cell unloads.

Crate: `render-client-rs/crates/render-streaming` (`oncraft-render-streaming`).
Binary: `oncraft-cell-stream`.

This is the streaming/residency bridge, not a renderer integration. It does not edit
`RenderSnapshot`, the render protocol, terrain chunks or the Kotlin modules. It has no threads,
wall clock, RNG or hidden IO: the caller owns the tick, the file store and the GPU device.

## 1. Flow

```text
update(camera, tick, &mut AssetStore, &mut GpuAssetCache)
  1. apply the optional GPU budget to the cache
  2. desired disk(load_radius) + pinned cells -> (cell, target LOD)
     retain disk(retain_radius) + pinned cells -> protected set
  3. cancel queued loads outside retain / with a changed LOD
  4. unload residents outside retain, farthest-first, bounded by max_unloads_per_tick
  5. enforce max_resident_cells on non-pinned residents
  6. reload residents whose desired LOD changed (LodChanged -> Unloaded -> load)
  7. queue desired cells and attempt at most max_loads_per_tick loads
```

A load attempt is all-or-nothing:

```text
cell/<x>/<z>/lod<lod>          AssetStore::load -> JSON entry handle
  CellPayload v1               parse + validate coordinate/LOD + asset ids
  assets: [id, ...]            sort/deduplicate
  for each id:                 AssetStore::load(id) + GpuAssetCache::acquire(store, handle)
  resident                     keep entry handle + store handles + GPU leases
```

If the entry is missing, malformed, mismatched, references a missing asset or fails GPU
acquisition, every handle/lease acquired so far by that attempt is released and the cell records a
failure. Other cells in the same update still load.

`update_cell(cell, tick, ...)` takes an already converted cell; `update(position, tick, ...)`
converts a world-plane position in meters with floor semantics
(`-0.1 m` with a 10 m cell is cell `-1`).

## 2. Cell convention v1

The Rust side matches `docs/WORLD-STREAMING-OCPK.md` exactly.

Entry id:

```text
cell/<x>/<z>/lod<lod>
```

- Decimal `i64` coordinates and a non-negative LOD that fits Kotlin `Int` (`0..=2147483647`).
- Negative coordinates use one leading `-`; `-0`, `01`, `+1`, ` 1`, uppercase `Cell`/`LOD`, extra
  path segments and overflow are invalid.
- ASCII ids mean OCPK's unsigned UTF-8 index order is also the natural id order.

Payload JSON v1 (`CellPayload`):

```json
{
  "format": "oncraft-cell-payload",
  "version": 1,
  "cellX": -1,
  "cellZ": 2,
  "lod": 1,
  "assets": ["textures/checker", "data/cell-mesh"],
  "bytes": "AQID",
  "metadata": {"source": "demo"}
}
```

| Field | Rule |
|---|---|
| `format` | required, exactly `oncraft-cell-payload` |
| `version` | required, exactly `1` |
| `cellX`, `cellZ` | required integral `i64` |
| `lod` | required non-negative Kotlin `Int` |
| `assets` | required string array; ids must be non-blank valid OCPK ids |
| `bytes` | optional canonical padded Base64; decoded by `inline_bytes()` |
| `metadata` | optional object with string values; serialized with sorted keys |

Unknown JSON fields are ignored, matching the Kotlin reader. Missing required fields, wrong JSON
types and non-canonical Base64 are rejected. `validate_for(coord, lod)` rejects a payload stored
under the wrong entry id. `CellPayload::to_json`/`to_bytes` produce the canonical compact form.

## 3. Configuration

`CellStreamingConfig` (validated by `CellStreamingManager::new`):

| Field | Default | Meaning |
|---|---:|---|
| `cell_size` | `64.0` | world-plane cell size in meters; finite and positive |
| `load_radius` | `1` | desired disk radius (`0` = camera cell only) |
| `retain_radius` | `2` | protected outer radius; must be `>= load_radius` |
| `max_loads_per_tick` | `4` | load attempts per `update`; at least `1` |
| `max_unloads_per_tick` | `4` | resident unloads per `update`, including LOD reloads |
| `max_resident_cells` | `256` | hard cap for non-pinned residents; at least `1` |
| `lod_bands` | `[0, 2, 4, 8]` | strictly increasing upper distances for LOD `0, 1, ...`; last covers `load_radius` |
| `retry_limit` | `0` | retries after the initial failure; `0` means terminal at once |
| `gpu_budget_bytes` | `None` | optional `GpuAssetCache::set_budget` value applied by `update` |

LOD is computed from the distance to the **actual** camera cell. There is no hysteresis in this
layer: if the target LOD changes, the resident is reloaded. A single band `[load_radius]` makes
every desired cell LOD `0`.

## 4. Ordering and determinism

- Load queue order: `(Chebyshev distance to camera, target LOD, CellCoord)` ascending.
- Unload order: distance descending, then `CellCoord` ascending (farthest first, stable tie).
- LOD changes: distance ascending, then `CellCoord` ascending.
- Residents, queued loads and failure records live in `BTreeMap`/`BTreeSet`/sorted `Vec`; no hash
  iteration order reaches events or statistics.
- Ticks must be non-decreasing; `update` rejects a backwards tick.
- No wall clock, RNG, threads or async IO. The same pack, config and camera path produce identical
  event strings, residents, stats and checksums.

`event_checksum` and `resident_checksum` are FNV-1a helpers over the stable text forms.

## 5. Leases and lifetime

- One resident cell owns:
  - the OCPK cell JSON `AssetHandle`;
  - one `AssetStore` handle per unique payload asset id;
  - one `Resident<GpuAsset>` lease per unique payload asset id.
- Duplicate ids inside a payload are deduplicated before acquisition, so they produce one lease.
- Shared assets across cells share the same GPU resource and cost one lease per resident cell;
  `GpuAssetCache` reports cache hits instead of re-uploading.
- Unload order is deterministic: release GPU leases, release asset store handles, release the cell
  entry handle, then emit `Unloaded`.
- A failed attempt rolls back in reverse acquisition order.
- `shutdown(tick, store, cache)` releases every resident, every lease/handle, queued loads and
  failure records; pins are cleared and the unload budget is ignored. Call it before dropping the
  store/cache. There is no `Drop`-based cleanup because `Drop` cannot access the caller-owned
  store and cache.
- A release that hits an entry already retired by a pack swap is counted in
  `release_failures`; it is not treated as a panic.

## 6. Pin, LOD and lifecycle

- `pin(coord)` makes a cell permanently desired and protected from unload. A pinned non-resident is
  loaded at LOD `0`; a pinned resident keeps its current LOD and is never reloaded for LOD changes.
- `unpin(coord)` restores normal retain/load rules.
- `retry(coord)` clears a terminal failure record so the next update may request the cell again.
- Failure records are dropped when the cell leaves the retain region, so re-entering the area
  retries it.
- Resident LOD changes reload the cell and consume both an unload and a load slot. If the unload
  budget is exhausted the old resident stays in place and the change is retried on a later update.
- Queued loads that remain inside retain but leave the desired ring are allowed to complete, then
  unload normally when retain moves away. Queued loads outside retain are cancelled.

## 7. Failure and retry

| Situation | Result |
|---|---|
| entry id absent from the pack | `Failed("missing cell entry ...")` |
| store cannot read the entry | `Failed("cannot read/load cell entry ...")` |
| JSON malformed / format or version mismatch | `Failed("malformed cell payload ...")` |
| payload coordinate/LOD differs from the entry id | `Failed("... does not match the request ...")` |
| payload references a missing asset | `Failed("... references missing asset ...")` |
| GPU upload/decode/limit rejects an asset | `Failed("... cannot be acquired on the GPU ...")` |

Attempt numbers start at `0` for the initial request. After a failure the manager emits `Failed`;
if `attempt + 1 <= retry_limit` it also emits `Retried` with `retry_at_tick = tick + 1`. The retry is
attempted on the next update, subject to the load budget. Once the limit is exhausted the failure is
terminal (`failed_cells` in stats) until the cell leaves retain or `retry(coord)` is called.

Bad content never aborts an update and never leaks a handle or lease.

## 8. Budgets

- `max_loads_per_tick`, `max_unloads_per_tick` and `max_resident_cells` are hard policy limits.
  Pinned cells are exempt from the resident cap and are never unloaded, so a pinned set larger than
  the cap is possible and visible in stats.
- `gpu_budget_bytes` is applied with `set_budget` on the first update. Leases pin resources, so the
  cache cannot evict an in-use resource; the resident set may exceed the budget. `stats()` exposes
  `acquired_asset_bytes`, the last cache snapshot and `over_budget()` instead of silently
  clamping. After unload releases a lease, the cache sweeps idle resources back under the budget.

## 9. Events and statistics

`drain_events()` returns a FIFO `Vec<CellStreamingEvent>`; sequence numbers start at `1` and keep
increasing across drains.

Events: `Requested`, `Completed`, `Failed`, `Retried`, `Cancelled` (`out-of-retain` / `lod-changed`
/ `shutdown`), `Unloaded` (`out-of-retain` / `lod-changed` / `capacity` / `shutdown`),
`LodChanged`, `Pinned`, `Unpinned`.

`stats()` is a stable snapshot:

```text
tick resident loading pinned
acquired_assets acquired_asset_bytes failed_cells
loads_requested loads_completed loads_failed load_retries load_cancels
unloads lod_changes pins unpins release_failures
last_tick_loads last_tick_unloads
max_loads_per_tick max_unloads_per_tick max_resident_cells
gpu_budget_bytes cache{entries,resident_bytes,budget,uploads,cache_hits,evictions,retirements,leases}
over_budget
```

`loading_cells` is the queued load count; in the synchronous model a queued cell is waiting for its
next attempt. Terminal failures are reported separately by `failed_cells`.

## 10. CLI

```powershell
.\target\debug\oncraft-cell-stream --pack cells.ocpk --ticks 20 --radius 1 --cell-size 64 --dry-run
```

| Option | Default | Meaning |
|---|---|---|
| `--pack PATH` | required | OCPK v1 pack with `cell/<x>/<z>/lod<lod>` entries |
| `--ticks N` | `60` | number of deterministic updates (`1..=100000`) |
| `--radius R` | `1` | load radius; retain is `R + 2` (`0..=64`) |
| `--cell-size M` | `64` | cell size in meters |
| `--path x0,z0,dx,dz` | `0,0,1,0` | camera cell path: start plus per-tick delta |
| `--budget BYTES` | `268435456` | GPU residency budget |
| `--dry-run` | off | force the wgpu NOOP backend; no real GPU |
| `-h`, `--help` | | print usage |

The CLI requests LOD `0` only, so the input pack only needs `lod0` entries. It prints per-tick load,
unload, LOD, resident and queue counts, event totals, `stats()`, the resident set and event/resident
checksums, then calls `shutdown` and prints the final cache snapshot. Without `--dry-run` a real
adapter is preferred and NOOP is the fallback; `--dry-run` never touches a real adapter.

## 11. Verification

```powershell
cd render-client-rs
cargo test -p oncraft-render-streaming
cargo fmt --check
cargo clippy -p oncraft-render-streaming --all-targets --no-deps -- -D warnings
cargo test -p oncraft-render-assets -p oncraft-asset
```

Integration tests build a tiny OCPK v1 pack in test code (RAW cell payloads plus a 2x2 RGBA PNG and
a RAW buffer). They cover ring loading, shared/deduplicated asset leases, unload/shutdown release
paths, resident and GPU budgets, missing/malformed/mismatched entries and assets, retries, pin
protection, LOD reloads, negative coordinates, deterministic repeated runs, CLI help and a bounded
dry run. The GPU tests prefer a real adapter and fall back to wgpu NOOP.

## 12. Limits and next steps

- No renderer/frame-graph integration, terrain mesh generation, `RenderSnapshot` change or
  `CommandGate` participation yet. Resident cells and their `Resident<GpuAsset>` leases are exposed
  through the manager; a render bridge still has to consume them.
- No async IO or background worker. `AssetStore::load` and GPU upload run on the caller's thread
  inside `update`.
- No `PackWatcher`/`swap_file` integration yet. On a hot swap, the caller should retire the cache
  and reset/unload cells; the manager does not currently listen to `SwapReport`.
- No hysteresis, prediction or velocity ring. LOD changes reload immediately; prediction belongs to
  the Kotlin coordinator or a later policy layer.
- OCPK v1 only; no compression, KTX2/BC7, mmap or positional streaming read in this layer.
- The 2D cell contract is unchanged; 3D/layered cells need a new convention version.

Practical next steps: feed `resident_cells()` and the GPU leases into the renderer's bind/vertex
resource table, wire `PackWatcher` retirement to unload affected cells, and add optional prediction
or hysteresis if boundary churn becomes measurable.
