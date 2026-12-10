# WORLD-STREAMING-OCPK: OCPK-backed cell source

`docs/WORLD-STREAMING-OCPK.md` describes `:world-streaming-ocpk`, the adapter that connects the
content-agnostic `:world-streaming` coordinator to real cell payloads stored in an OCPK v1 pack.
It also documents the deterministic headless demo/CLI.

The module depends on `:world-streaming`, `:asset-pipeline` and `:core`. It has no Compose, LWJGL,
JNI, renderer, network or GPU dependency. This is content streaming, not rendering: a later render
bridge can consume the resident set, but this module never uploads a texture or mesh.

## 1. Module layout

```text
world-streaming-ocpk/src/main/kotlin/org/oncraft/streaming/ocpk/
  CellEntryId.kt          cell/<x>/<z>/lod<lod> parse/format and validation
  CellPayload.kt          CellPayload v1 model + canonical Jackson reader/writer
  OcpkCellPackWriter.kt   deterministic pack builder over AssetPackWriter
  OcpkCellSource.kt       caller-driven CellSource over AssetPackReader + demo fixture
  demo/CellPackFixture.kt deterministic 9x9/LOD 0..1 demo content
  demo/StreamingDemo.kt   scripted camera, WorldStreamer and stable report
  demo/StreamingDemoCli.kt CLI parsing/printing
world-streaming-ocpk/src/test/kotlin/org/oncraft/streaming/ocpk/
  CellEntryIdTest.kt
  CellPayloadTest.kt
  OcpkCellPackWriterTest.kt
  OcpkCellSourceTest.kt
  demo/StreamingDemoIntegrationTest.kt
```

## 2. Entry id convention v1

Every cell payload is an OCPK entry with this exact ASCII id:

```text
cell/<x>/<z>/lod<lod>
```

- `<x>` and `<z>` are decimal `Long` cell coordinates.
- `<lod>` is a non-negative decimal `Int`.
- Negative coordinates use one leading `-` (`cell/-12/7/lod1`).
- Only zero may begin with `0`; `01`, `+1`, `-0` and `-01` are invalid.
- The id has exactly four `/`-separated parts; extra suffixes, whitespace, uppercase `Cell`/`LOD`
  and overflowed numbers are invalid.

Examples:

```text
cell/0/0/lod0
cell/-1/-2/lod0
cell/12/-4/lod1
cell/-9223372036854775808/9223372036854775807/lod2147483647
```

`CellEntryId.format(coord, lod)` writes the canonical form, `CellEntryId.parse(id)` returns
`null` for an invalid id and `CellEntryId.requireParse(id)` throws `CellPackFormatException`.
Because the convention is ASCII, the OCPK index order (unsigned UTF-8 bytes) is also the natural
id order.

## 3. CellPayload JSON v1

The payload is a small deterministic JSON document:

```json
{
  "format": "oncraft-cell-payload",
  "version": 1,
  "cellX": -1,
  "cellZ": 2,
  "lod": 1,
  "assets": [
    "cells/-1/2/lod1/terrain",
    "cells/-1/2/lod1/props"
  ],
  "bytes": "AQID",
  "metadata": { "source": "demo" }
}
```

Rules:

| Field | Required | Meaning |
|---|---|---|
| `format` | yes | exactly `oncraft-cell-payload` |
| `version` | yes | exactly `1` |
| `cellX`, `cellZ` | yes | coordinate this payload belongs to |
| `lod` | yes | non-negative LOD |
| `assets` | yes | list of valid OCPK asset ids, order preserved |
| `bytes` | no | optional canonical Base64 string for small inline data |
| `metadata` | no | optional string map; canonical writer sorts keys |

`CellPayloadJson.toJson(...)` / `toBytes(...)` writes compact JSON in declaration order, omits
`null` optional fields and sorts metadata keys. `fromJson(...)` / `fromBytes(...)` require the
required fields with the correct JSON types, so a missing `cellX` cannot silently become `0`.
Format/version mismatches, non-canonical Base64, invalid asset ids and negative LOD are rejected
with `CellPackFormatException`.

`CellPayload.requireMatches(coord, lod)` rejects a payload whose coordinate or LOD differs from
the entry/request that references it. `OcpkCellPackWriter` and `OcpkCellSource` both call it.

## 4. Pack generation

```kotlin
val entries = listOf(
    CellPackEntry(CellCoord(-1, 2), 1, payload),
)
OcpkCellPackWriter(entries).write(Path.of("build/cells.ocpk"))
```

- `CellPackEntry(coord, lod, payload)` validates the payload against its coordinate/LOD.
- `OcpkCellPackWriter` rejects duplicate `cell/<x>/<z>/lod<lod>` ids.
- Entries are sorted by their OCPK id; the underlying `AssetPackWriter` sorts again by unsigned
  UTF-8 bytes and computes SHA-256.
- Payloads are stored as OCPK `RAW` entries; no compression, encryption or re-encoding is added.
- The same logical entries always produce identical pack bytes and the same file SHA-256.
- `toByteArray()` returns canonical bytes; `write(path)` uses the existing atomic tmp+move path.

`CellPackFixture.gridEntries(cells, lods)` builds an odd `cells x cells` grid centred on `(0, 0)`
for LODs `0..1` (configurable). It is deterministic and has no RNG/clock input.

## 5. `OcpkCellSource` semantics

```kotlin
OcpkCellSource.open(path, OcpkCellSourceConfig(loadBudget = 8)).use { source ->
    source.requestLoad(CellCoord(0, 0), 0)
    val results = source.pollResults() // at most loadBudget reads
}
```

`OcpkCellSource` implements `CellSource` and is entirely caller-driven and single-threaded:

1. `requestLoad(coord, lod)` only records a request and returns a monotonically increasing
   `LoadRequestId` starting at `1`. No I/O happens here.
2. `pollResults()` uses `config.loadBudget` (default `8`). The overload
   `pollResults(loadBudget)` performs at most `N` payload reads per call and leaves the rest
   queued. Cancelled queue entries are dropped without reading.
3. A successful read returns `Completed(requestId, handle)`. The handle maps to a `LoadedCell`
   with the parsed `CellPayload` and the exact payload bytes; handle ids also start at `1`.
4. `cancel(requestId)` removes the pending request. If a stale result is ever encountered, the
   active-request check ignores it instead of creating a handle.
5. `unload(resident)` releases the handle and records the unload. Unknown handles increment
   `ignoredUnloads` rather than throwing.
6. `close()` closes the underlying `AssetPackReader` when the source opened it. A path constructor
   (`OcpkCellSource(path)`) and `open(path)` own the reader; the `AssetPackReader` constructor is
   caller-owned. Closing twice is safe.

Failure behavior:

| Situation | Result |
|---|---|
| entry id missing from the pack | `Failed("missing cell entry ...")` |
| payload bytes unreadable / hash mismatch | `Failed("unreadable cell payload ...")` |
| JSON malformed or version/format mismatch | `Failed("malformed cell payload ...")` |
| payload coordinate/LOD differs from the request | `Failed("... does not match the request ...")` |

`stats()` exposes requested/completed/failed/cancelled/unloaded/ignoredUnloads, pending queue
length and live handle count. Nothing in `pollResults` throws for a bad entry; bad content becomes
a diagnostic `Failed` result. The streamer's own retry policy decides what happens next.

Limits: pack payloads are read through the Kotlin `AssetPackReader` into a `ByteArray`, so a single
payload is limited to `Int.MAX_VALUE` bytes. There is no background worker, watcher or hot reload;
the caller owns the ticks and calls `pollResults` from the simulation thread.

## 6. Deterministic demo / CLI

Run the demo:

```powershell
.\gradlew.bat :world-streaming-ocpk:run --args="--ticks 80 --cells 9 --pack build/world-streaming-ocpk/demo.ocpk"
```

Options:

| Option | Default | Meaning |
|---|---|---|
| `--ticks N` | `60` | number of caller-driven updates |
| `--cells N` | `9` | odd grid side length; LOD 0 and 1 are generated |
| `--pack PATH` | `build/world-streaming-ocpk/demo-cells.ocpk` | output OCPK path |
| `--help` | | print usage |

The demo uses `StreamingConfig(cellSizeMeters = 64, loadRadiusCells = 1, retainRadiusCells = 2,
lodDistanceBands = [0, 1], maxLoadsPerTick = 4, maxUnloadsPerTick = 4, retryLimit = 0)`, moves the
camera along the x axis between `-(radius - 2)` and `+(radius - 2)` cells, holds the destination for
the final two ticks, pumps the source through `WorldStreamer.update`, and prints:

- per-tick samples with resident/visible/loading counts and load/completion/unload counts;
- event counts (`LoadRequested`, `LoadCompleted`, `Unloaded`, `LodChanged`, ...);
- final resident cells and `StreamingStats` / `OcpkCellSourceStats`;
- stable event and resident SHA-256 checksums.

The demo asserts that resident, visible and loading lists are sorted by `CellCoord` and that event
sequence numbers are strictly increasing. Running it twice with the same options produces the same
pack hash, resident set, event sequence, checksums and stats.

## 7. Determinism

- Entry ids, payload JSON and pack bytes are canonical and independent of input order.
- Request ids, handle ids, queue order, result order and statistics are deterministic.
- State uses ordered maps/queues; there is no wall clock, RNG, `HashMap` iteration in an observable
  path or hidden thread.
- The demo path is a pure function of tick/ticks/grid radius.
- Tests create temporary files under the module `build/` tree, not `%TEMP%`.

## 8. Limits and next step

- No GPU upload, renderer integration or `RenderSnapshot` change. `LoadedCell` is decoded content;
  a later render/residency layer decides what to upload.
- OCPK v1 only and no compression (no BC7/KTX2/BC6H). The pack is still the generic OCPK container.
- Kotlin reads a whole payload into memory; no mmap or positional streaming read on this path.
- No hot reload/watcher. Re-opening the source is the current way to pick up a new pack.
- No 3D/layered cells; the streaming contract remains the documented 2D one.
- The demo is headless and does not exercise gameplay, physics or network replication.

The next step toward a Rust/OCPK residency path is to mirror this entry-id/payload convention in the
Rust asset layer, then have a render-side residency cache consume the same `cell/<x>/<z>/lod<lod>`
entries and upload only the assets of resident cells. That work belongs in the renderer/Rust
workstream and is intentionally out of scope here. The render-side half now exists as
`oncraft-render-streaming` in `render-client-rs/crates/render-streaming`; see
[`RENDER-STREAMING.md`](RENDER-STREAMING.md).

## 9. Verification

```powershell
.\gradlew.bat :world-streaming-ocpk:test :world-streaming-ocpk:check --console=plain
.\gradlew.bat :world-streaming:test --console=plain
```

The tests cover canonical and invalid entry ids (including negative coordinates and overflow),
payload round-trip/type/version/coordinate checks, deterministic pack bytes, source success/budget/
missing/malformed/cancel/unload/repeated-cycle behavior, file-handle release, and a fixed-path
`WorldStreamer` integration with identical events, residents and stats across runs.
