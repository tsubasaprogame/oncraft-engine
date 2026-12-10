# Pocket worlds (`:pocket-worlds`)

Status: additive module, 2026-12-10.

`:pocket-worlds` makes the SQLite store in `:world-db` usable end to end: world metadata, versioned
ECS snapshots, streamed cells and a deterministic command journal are written, reopened and restored
through one repository. The package is `org.oncraft.world.pocket`.

The module depends on `:world-db`, `:ecs-save`, `:ecs-core` and `:core`. It does not import the
renderer, networking, UI, streaming policy or the simulation clock. It is a persistence edge, not a
new `GameSave` version and not a replay format.

## 1. Module layout

```text
pocket-worlds/src/main/kotlin/org/oncraft/world/pocket/
  PocketWorldModels.kt       PocketWorldId, PocketWorldMeta, PocketWorldSnapshotRef, PocketWorldInfo
  PocketWorldException.kt    stable PocketWorldErrorCode + PocketWorldException
  PocketWorldChecksums.kt    deterministic logical SHA-256 digests
  PocketWorldRepository.kt   metadata/snapshot/cell/command repository over WorldDatabase
  PocketDemoWorld.kt         deterministic demo ECS world and component codecs
  PocketWorldsCli.kt         headless CLI demo and smoke checks
  PocketWorldsMain.kt        process entry point
pocket-worlds/src/test/kotlin/org/oncraft/world/pocket/
  PocketWorldRepositoryTest.kt
  PocketWorldsCliTest.kt
  TestDirs.kt
```

Tests and the CLI write scratch files under `pocket-worlds/build/.run/`, never under `%TEMP%`.

## 2. Schema v2

`world-db` schema v2 adds one additive table; v1 tables keep their exact shape and data:

```sql
CREATE TABLE world_snapshots (
    world_id TEXT NOT NULL,
    tick INTEGER NOT NULL CHECK (tick >= 0),
    format TEXT NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY (world_id, tick),
    FOREIGN KEY (world_id) REFERENCES pocket_worlds(id) ON DELETE CASCADE
);

CREATE INDEX idx_world_snapshots_world_order ON world_snapshots(world_id, tick);
```

`format` identifies the payload contract and is `oncraft.ecs` for this module. `payload` is the
canonical `:ecs-save` JSON v1 document, including its own `format` and `version` fields. The table is
versioned at both levels: the SQLite schema is `schema_version = 2`, and each payload carries the ECS
snapshot version. See [WORLD-DB.md](WORLD-DB.md) for the complete schema and migration chain.

Opening a v1 file applies migration v2 in one transaction. Existing worlds, cells, entity records and
commands are preserved; snapshots become available immediately after the upgrade.

`world_snapshots` is deliberately separate from `entities`. `entities` is a lower-level per-row
record keyed by `(entity_index, generation)`; it cannot represent free slots, the exact slot table,
or one atomic versioned document. `world_snapshots` preserves a complete `EcsWorld` exactly, which is
why the repository uses it instead of reconstructing a world from `entities`.

## 3. Repository API

```kotlin
val database = WorldDatabase.open(path)
val repository = PocketWorldRepository(database, EcsSnapshotCodec(registry))

// Worlds
repository.create(meta)
repository.createWithSnapshot(meta, tick = 0, world = world) // world + snapshot atomically
repository.world(id)                 // PocketWorldMeta?
repository.listWorlds()              // sorted by id
repository.deleteWorld(id)           // cascades snapshots, cells, entities, commands

// Snapshots
repository.saveSnapshot(id, tick, world)   // encode + upsert at (id, tick)
repository.loadSnapshot(id, tick)          // EcsWorld
repository.loadSnapshot(id, ref)           // EcsWorld, rejects a foreign ref
repository.latestSnapshot(id)              // PocketWorldSnapshotRef?
repository.listSnapshots(id)               // sorted by tick

// Cells
repository.putCell(id, cellX, cellZ, lod, payload, updatedTick)
repository.getCell(id, cellX, cellZ, lod)  // CellRecord?
repository.listCells(id)                   // sorted by (cellX, cellZ, lod)

// Commands
repository.appendCommand(id, tick, sequence, payload)
repository.listCommands(id)                // sorted by (tick, sequence)

// Diagnostics
repository.info(id)                        // PocketWorldInfo
repository.checksums(id)                   // PocketWorldChecksums
```

### Types

| Type | Purpose |
|---|---|
| `PocketWorldId` | Non-blank value-class id used verbatim as the SQLite key. |
| `PocketWorldMeta` | `id`, `name`, `seed`, `createdTick` and an opaque `Map<String, String>` metadata bag. |
| `PocketWorldSnapshotRef` | Detached `worldId`, `tick`, `format`, `payload` and `payloadSize`. |
| `PocketWorldInfo` | Snapshot ticks, cell count and command count with stable `toText()`. |
| `PocketWorldChecksums` | Snapshot, cell, command and whole-world SHA-256 logical digests. |
| `PocketWorldException` | Repository failure with a stable `PocketWorldErrorCode`. |

`PocketWorldMeta.metadata` is serialized as JSON with sorted keys. Reading it back gives a sorted
map, so metadata order never affects logical output.

### Error model

Branch on `PocketWorldException.code`:

| Code | Meaning |
|---|---|
| `WORLD_NOT_FOUND` | The world id does not exist. |
| `SNAPSHOT_NOT_FOUND` | The world exists but has no snapshot at that tick. |
| `INVALID` | Inconsistent caller input, for example a tick before `createdTick`. |
| `SNAPSHOT_WORLD_MISMATCH` | A record names a different world than the operation scope. |
| `SNAPSHOT_FORMAT_MISMATCH` | Unknown stored `format` or unsupported payload version. |
| `MISSING_CODEC` | A component has no registered codec on save or load. |
| `INVALID_SNAPSHOT` | Malformed payload or another snapshot-document violation. |

Database failures such as duplicate world ids, duplicate command keys and missing worlds at the SQL
level keep using `org.oncraft.world.db.WorldDbException`; branch on that `code` as well.

## 4. Snapshot, cell and command lifecycle

A typical session:

1. `createWithSnapshot(meta, 0, world)` writes the world row and the first snapshot in one
   transaction.
2. The caller advances its own deterministic simulation and calls `saveSnapshot` at chosen ticks.
3. Cells are persisted with `putCell`; different LODs at the same `(x, z)` coexist.
4. Commands are appended with caller-supplied `(tick, sequence)`; sequence numbers are never
   generated by this module.
5. The database is closed and reopened.
6. `latestSnapshot` finds the highest tick, `loadSnapshot` restores an exact `EcsWorld`, and
   `listCells` / `listCommands` return ordered data.

Saving the same tick again replaces that row atomically. Snapshots at other ticks are untouched.
Deleting a world removes all its snapshots, cells, entity records and commands through the foreign
key cascade.

## 5. Transaction and ordering guarantees

- `createWithSnapshot` encodes the world first and then calls `WorldDatabase.createWorldWithSnapshot`.
  The world row and snapshot row commit together. A codec failure happens before any write. A
  duplicate id, mismatched snapshot or SQL failure rolls back both rows.
- `createWorldWithSnapshots` (storage API) validates ownership and inserts snapshots in tick order.
  A duplicate tick produces `DUPLICATE` and rolls back the world row too.
- `saveSnapshot`, `putCell`, `appendCommand` and `putSnapshot` are single scoped transactions.
- Ordered reads always use SQL `ORDER BY`:
  - worlds by `id`;
  - snapshots by `tick`;
  - cells by `(cell_x, cell_z, lod)`;
  - commands by `(tick, sequence)`.
- One `WorldDatabase` is guarded by one lock: it is a single-writer store, not a pool.

## 6. Determinism boundary

- The repository never reads wall clock, RNG, environment or identity hashes. Ticks, seeds, cell
  payloads and command payloads come from the caller.
- The stored payload is the canonical `:ecs-save` output. The same `EcsWorld` produces identical
  bytes; `save -> load -> save` is byte-identical.
- `PocketWorldChecksums` hashes ordered logical content only: snapshot ticks/format/payload, cell
  keys/LOD/payloads, command keys/payloads and world metadata. It never hashes SQLite file bytes.
  Different page layouts, free pages or WAL checkpoint timing therefore do not change the result.
- Two databases with the same logical content produce the same checksums regardless of insertion
  order and after reopen.
- Exact restore preserves entity indices, generations, free slots, empty entities and component
  values. A loaded world reuses free indices with their stored generations.

## 7. CLI demo

```powershell
.\gradlew.bat :pocket-worlds:run --args="--world demo --ticks 12 --db pocket-worlds/build/.run/demo.db --smoke" --console=plain
```

Options:

| Option | Meaning |
|---|---|
| `--world <id>` | World id (default `alpha`). |
| `--ticks N` | Deterministic ticks to simulate (default 20). |
| `--db path` | SQLite file; default is `<cwd>/build/.run/pocket-worlds/<id>.db`. |
| `--smoke` | Run reopen and byte-identical round-trip checks; prints `smoke=ok`. |

The demo creates a world with destroyed/reused slots, a free slot and empty entities; snapshots at
ticks `0`, `N/2` and `N`; three ordered cells including two LODs; and two commands per snapshot tick.
It then closes the database, reopens it, loads the latest snapshot and prints entity/component counts
and checksums. The world is recreated on each run, so repeated runs with the same arguments produce
identical output. Example:

```text
pocket-worlds
db=...\pocket-worlds\build\.run\demo-verify.db
world=demo
ticks=12
snapshot-ticks=0,6,12
entities=5
slots=6
free-slots=EntityId(5:1)
components=PocketDemoHealth=3,PocketDemoPosition=3,PocketDemoTag=2
snapshot-sha256=0e18479b...
cell-sha256=908b283b...
command-sha256=4f0a9dd4...
world-sha256=a64179fa...
info:
world=demo
name=Pocket demo
seed=1592594996
createdTick=0
snapshots=0,6,12
cells=3
commands=6
restored=exact
smoke=ok
```

Exit codes: `0` success, `2` invalid arguments or a failed save/load check.

## 8. Limits

- Single writer, one connection, no connection pool or background worker.
- No encryption, compression, access control or retention policy. Filesystem permissions are the
  caller's responsibility.
- No automatic timestamps, generated sequence numbers or cross-database transactions.
- Snapshots are full documents; there is no delta/compaction policy yet.
- Pending `EcsCommands` reservations are not part of a snapshot. Flush or clear command buffers
  before saving, exactly as `:ecs-save` requires.
- The CLI is a demo, not a production world manager; it recreates its world id on each run.

## 9. Relation to existing formats

| System | Relationship |
|---|---|
| `GameSave` v1 | Unchanged. A level/slot save remains the sectioned JSON container in `:save-model`. Pocket worlds are a separate large-world store. |
| Replay autosave | Unchanged. `autosave.json` / `commands.json` remain the replay contract. The `commands` table is a journal stored alongside pocket-world data, not a replay replacement. |
| `:ecs-save` | Unchanged JSON v1 format. The repository wires its codec to `world_snapshots.payload` and restores exact worlds. |
| `:ecs-core` | Unchanged world/restore API. The repository only calls snapshot primitives through `:ecs-save`. |
| `:world-streaming` | Unchanged policy layer. Cell rows mirror the 2D `(x, z)` key plus LOD; streaming decisions remain outside this module. |
| `:world-db` | Storage layer. Schema v2 adds `world_snapshots`; all v1 tables and behaviour remain. |

## 10. Verification

```powershell
.\gradlew.bat :world-db:test :pocket-worlds:test :pocket-worlds:check --console=plain
.\gradlew.bat :ecs-save:test :world-db:test --console=plain
```

Coverage includes exact ECS round-trip with generations/free slots/empty entities/components,
multiple ordered snapshots and latest selection, same-tick overwrite, cell ordering and LOD
coexistence, command journal ordering and duplicate rejection, reopen persistence, transactional
world creation rollback, missing world/snapshot/codec/format errors, metadata round-trip,
insertion-order-independent logical checksums, CLI zero-tick and smoke runs, and repeated-run output
equality.
