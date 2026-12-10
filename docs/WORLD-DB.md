# WORLD-DB: persistent pocket-world storage over SQLite

`docs/WORLD-DB.md` describes `:world-db`, a Kotlin/JVM persistence module for large and streamed
pocket worlds. It stores caller-owned world metadata, versioned full-ECS snapshots, cell payloads,
per-entity records and an optional deterministic command log in one SQLite database.

The repository layer on top of this storage lives in [POCKET-WORLDS.md](POCKET-WORLDS.md).

The module depends on `:core` and `org.xerial:sqlite-jdbc` only. `sqlite-jdbc` is Apache-2.0; SQLite
itself is public domain. There is no Compose, LWJGL, renderer, network, streaming-policy or clock
dependency.

This is **not** a replacement for `GameSave` v1, replay-autosave or the deterministic simulation.
The database is a storage edge: the simulation computes state and ticks; this module records and
returns exactly what the caller supplied.

## 1. Module layout

```text
world-db/src/main/kotlin/org/oncraft/world/db/
  WorldDbException.kt   stable WorldDbErrorCode + exception
  WorldModels.kt        PocketWorldMeta, WorldSnapshotRecord, CellRecord, EntityRecord, CommandRecord
  WorldDbSchema.kt      schema v1/v2 DDL and migration list
  WorldDatabase.kt      open/close, migrations, CRUD, ordered queries, transactions
world-db/src/test/kotlin/org/oncraft/world/db/
  WorldDbSchemaTest.kt
  WorldDbWorldTest.kt
  WorldDbCellTest.kt
  WorldDbEntityTest.kt
  WorldDbCommandTest.kt
  WorldDbLifecycleTest.kt
  WorldDbDeterminismTest.kt
```

Tests keep scratch databases under `world-db/build/.run/world-db-tests/`; they do not use `%TEMP%`.

## 2. Schema v2

`schema_version` holds exactly one current version row. `schema_migrations` records each applied
version and a human-readable description. The current version is `2`.

Version history:

- **v1** — worlds, cells, entities and commands.
- **v2** — additive `world_snapshots` table for one versioned full-ECS snapshot per
  `(world_id, tick)`. Existing v1 tables and rows are unchanged; opening a v1 file applies v2 in
  one transaction.

```sql
CREATE TABLE schema_version (
    version INTEGER NOT NULL
);

CREATE TABLE schema_migrations (
    version INTEGER PRIMARY KEY NOT NULL,
    description TEXT NOT NULL
);

CREATE TABLE pocket_worlds (
    id TEXT PRIMARY KEY NOT NULL,
    name TEXT NOT NULL,
    seed INTEGER NOT NULL,
    created_tick INTEGER NOT NULL CHECK (created_tick >= 0),
    metadata_json TEXT NOT NULL
);

CREATE TABLE cells (
    world_id TEXT NOT NULL,
    cell_x INTEGER NOT NULL,
    cell_z INTEGER NOT NULL,
    lod INTEGER NOT NULL CHECK (lod >= 0),
    payload BLOB NOT NULL,
    updated_tick INTEGER NOT NULL CHECK (updated_tick >= 0),
    PRIMARY KEY (world_id, cell_x, cell_z, lod),
    FOREIGN KEY (world_id) REFERENCES pocket_worlds(id) ON DELETE CASCADE
);

CREATE TABLE entities (
    world_id TEXT NOT NULL,
    entity_index INTEGER NOT NULL CHECK (entity_index >= 0),
    generation INTEGER NOT NULL CHECK (generation >= 0),
    components_json TEXT NOT NULL,
    PRIMARY KEY (world_id, entity_index, generation),
    FOREIGN KEY (world_id) REFERENCES pocket_worlds(id) ON DELETE CASCADE
);

CREATE TABLE commands (
    world_id TEXT NOT NULL,
    tick INTEGER NOT NULL CHECK (tick >= 0),
    sequence INTEGER NOT NULL CHECK (sequence >= 0),
    payload BLOB NOT NULL,
    PRIMARY KEY (world_id, tick, sequence),
    FOREIGN KEY (world_id) REFERENCES pocket_worlds(id) ON DELETE CASCADE
);

-- Migration v2
CREATE TABLE world_snapshots (
    world_id TEXT NOT NULL,
    tick INTEGER NOT NULL CHECK (tick >= 0),
    format TEXT NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY (world_id, tick),
    FOREIGN KEY (world_id) REFERENCES pocket_worlds(id) ON DELETE CASCADE
);
```

Migration v1 creates explicit ordered-scan indexes:

```sql
CREATE INDEX idx_cells_world_order    ON cells(world_id, cell_x, cell_z, lod);
CREATE INDEX idx_entities_world_order ON entities(world_id, entity_index, generation);
CREATE INDEX idx_commands_world_order ON commands(world_id, tick, sequence);
```

Migration v2 adds:

```sql
CREATE INDEX idx_world_snapshots_world_order ON world_snapshots(world_id, tick);
```

| Table | Meaning | Natural order |
|---|---|---|
| `pocket_worlds` | One pocket world: stable id, display name, seed, creation tick, opaque metadata JSON | `id` |
| `world_snapshots` | Versioned full-ECS payload per `(world_id, tick)`; `format` names the payload contract | `tick` |
| `cells` | Streamed cell payload per `(world_id, cell_x, cell_z, lod)` | `(cell_x, cell_z, lod)` |
| `entities` | ECS snapshot entry per `(world_id, entity_index, generation)` | `(entity_index, generation)` |
| `commands` | Optional caller-owned command log per `(world_id, tick, sequence)` | `(tick, sequence)` |

All child tables reach `pocket_worlds` through `ON DELETE CASCADE`; deleting a world removes its
snapshots, cells, entities and commands. There is no auto-increment key, created-at column or
implicit timestamp anywhere.

`world_snapshots` is the lossless full-world path: `payload` holds canonical `:ecs-save` JSON v1,
including entities, component values and free slots. `entities.components_json` remains a
lower-level per-entity record and is not used by the snapshot API. See
[POCKET-WORLDS.md](POCKET-WORLDS.md).

## 3. API

```kotlin
val db = WorldDatabase.open(Path.of("saves/pocket-world.db")) // file-backed
val memory = WorldDatabase.openInMemory()                    // private, lost on close

db.createWorld(PocketWorldMeta(id = "alpha", name = "Alpha", seed = 42L, createdTick = 0L))
db.getWorld("alpha")          // PocketWorldMeta? (null when absent)
db.listWorlds()               // sorted by id
db.deleteWorld("alpha")       // Boolean; cascades to children

db.putSnapshot(WorldSnapshotRecord("alpha", tick = 10, format = "oncraft.ecs", payload = json))
db.getSnapshot("alpha", 10)   // WorldSnapshotRecord?
db.listSnapshots("alpha")     // sorted by tick
db.latestSnapshot("alpha")    // highest tick, or null
db.deleteSnapshot("alpha", 10)
db.createWorldWithSnapshot(world, snapshot)      // world + one snapshot, one transaction
db.createWorldWithSnapshots(world, snapshots)    // world + ordered snapshots, one transaction

db.putCell(CellRecord("alpha", cellX = -1, cellZ = 2, lod = 0, payload = bytes, updatedTick = 10))
db.getCell("alpha", -1, 2, 0) // CellRecord?
db.listCells("alpha")         // sorted by (cellX, cellZ, lod)
db.deleteCell("alpha", -1, 2, 0)
db.replaceCells("alpha", cells) // one transaction, ordered, rollback on failure

db.putEntity(EntityRecord("alpha", entityIndex = 3, generation = 7, componentsJson = json))
db.getEntity("alpha", 3, 7)
db.listEntities("alpha")      // sorted by (entityIndex, generation)
db.replaceEntities("alpha", entities) // one transaction, ordered, rollback on failure

db.appendCommand(CommandRecord("alpha", tick = 100, sequence = 0, payload = bytes))
db.listCommands("alpha")      // sorted by (tick, sequence)

db.schemaVersion()            // 2
db.appliedMigrations()        // [1, 2]
db.close()
```

`WorldDatabase` is `AutoCloseable`, so `use { ... }` closes it. `close()` is idempotent; operations
after close fail with `INVALID`.

### Validation

- World, cell, entity, snapshot and command ids are non-blank.
- `createdTick`, `updatedTick`, snapshot `tick`, command `tick` and `sequence` are non-negative.
- `lod`, `entityIndex` and `generation` are non-negative.
- `metadataJson`, `componentsJson`, snapshot `format` and snapshot `payload` are non-blank; their
  JSON is caller-owned and not parsed here.
- Cell/entity/command payload bytes may be empty; snapshot payload text may not be blank.
- `putCell`, `putEntity` and `putSnapshot` are upserts for their exact key. World creation and
  command append are insert-only and reject duplicates.
- `createWorldWithSnapshots` requires every snapshot to name the same world and unique ticks; a
  mismatch or duplicate rolls back the world row too.

### Errors

`WorldDbException` carries a stable `WorldDbErrorCode`:

| Code | Meaning |
|---|---|
| `OPEN` | File/connection cannot be opened, configured or validated |
| `MIGRATION` | Newer/unknown schema version or a failed migration |
| `DUPLICATE` | Duplicate world id, duplicate command `(tick, sequence)` or duplicate snapshot tick |
| `NOT_FOUND` | A scoped operation references a missing world (foreign keys also report this) |
| `INVALID` | Caller input failed validation, or the database is closed |
| `SQL` | Any other SQLite/JDBC failure |

Branch on `code`, not on message text.

## 4. Transactions, ordering and determinism

- Every multi-row write (`replaceCells`, `replaceEntities`, `appendCommand`, `putSnapshot`,
  `createWorldWithSnapshots`) runs with `autoCommit = false`, commits once, and rolls back on any
  validation or SQL failure. A failed replace leaves the previous set exactly intact.
- `createWorldWithSnapshot(s)` inserts the world and all snapshots in one transaction; a duplicate
  tick or mismatched world id leaves no world behind.
- `replaceCells` applies input in `(cellX, cellZ, lod)` order; duplicate keys are `INVALID`.
- `replaceEntities` applies input in `(entityIndex, generation)` order; duplicate keys are `INVALID`.
- `createWorldWithSnapshots` applies snapshots in `tick` order.
- List queries use explicit SQL `ORDER BY`, never insertion order or hash iteration:
  - worlds by `id`;
  - snapshots by `tick`;
  - cells by `(cell_x, cell_z, lod)`;
  - entities by `(entity_index, generation)`;
  - commands by `(tick, sequence)`.
- All writes go through one guarded connection. A single `WorldDatabase` is a single-writer object;
  it is not a concurrent pool.
- The database is never consulted by deterministic simulation calculations. No clock is read, no
  sequence is generated and no timestamp is added. `seed`, `createdTick`, `updatedTick`, command
  `tick`/`sequence` and payloads all come from the caller.
- Logical query results are deterministic for the same inserted content, independent of insertion
  order. SQLite file bytes may differ because of page layout, free pages and WAL checkpoint timing;
  tests compare logical snapshots rather than file hashes.

## 5. Relation to existing formats

| System | Relationship |
|---|---|
| `GameSave` v1 (`:save-model`) | Unchanged. A level/slot save is still the sectioned JSON container. `:world-db` is an optional large-world store, not a new save version. |
| Replay autosave (`:replay-model`) | Unchanged. `autosave.json` / `commands.json` remain the replay contract. The `commands` table is a caller-owned log stored alongside pocket-world data; it does not replace replay. |
| `:ecs-save` | Unchanged JSON v1 snapshot format. `world_snapshots.payload` stores its canonical output; `:pocket-worlds` wires the codec to this module. `entities.components_json` remains a lower-level per-entity record. |
| `:world-streaming` | Unchanged deterministic policy layer. `cells` mirrors its 2D `(x, z)` key plus LOD; a streaming adapter can persist or restore a `CellPayload` blob. No streaming decision is made here. |
| `:world-streaming-ocpk` | Unchanged OCPK adapter. Encoded `CellPayload` data may be stored in `cells.payload`; pack ids and GPU residency remain outside this module. |

## 6. Migrations

`WorldDatabase` opens the file, creates the metadata tables if needed, reads `schema_version` and
applies missing migrations in ascending version order. Each migration, its `schema_migrations`
record and the version bump commit in one transaction.

- A version newer than `CURRENT_SCHEMA_VERSION` is rejected with `MIGRATION`.
- A gap in the migration chain is rejected with `MIGRATION`.
- A failed statement rolls back and leaves the previous schema version intact.
- Adding a migration means appending a new `WorldDbSchema.Migration`, incrementing the current
  version and testing an old file. Migration v2 is covered by a v1-file upgrade test.

## 7. SQLite pragmas

Set on every connection before migration and use:

| Pragma | Value | Reason |
|---|---|---|
| `foreign_keys` | `ON` | Cascade and orphan prevention. Verified to read back as `1`. |
| `busy_timeout` | `5000` | Bounded wait for a short-lived competing writer. |
| `journal_mode` | `WAL` (file) / `MEMORY` (in-memory) | Better crash recovery/read concurrency for files; no sidecar WAL for private memory DBs. |
| `synchronous` | `NORMAL` | WAL durability/throughput balance; callers needing stronger durability should run their own checkpoint policy. |
| `temp_store` | `MEMORY` | Keep transient sort/index work off disk. |

On open, `PRAGMA quick_check` must return `ok`, otherwise opening fails with `OPEN`.

## 8. Limits

- Single writer; no connection pool, daemon, background worker or network service.
- No encryption, compression or access control. Filesystem permissions are the caller's
  responsibility.
- No schema for arbitrary blobs beyond the five tables; callers own payload and JSON schemas.
- No automatic timestamps, TTL, compaction, vacuum or retention policy.
- No cross-database transactions or replication.
- Not a full save-game system and not a substitute for deterministic replay.

## 9. Backup guidance

- Close the database before copying it, or use SQLite's online backup API from a caller-owned
  connection.
- With WAL enabled, copy the database together with its `-wal` and `-shm` sidecars, or run
  `PRAGMA wal_checkpoint(TRUNCATE)` first.
- Treat the `.db` file as logical state: verify by reopening and querying `schema_version` and
  `quick_check`, not by hashing bytes across machines.

## 10. Next steps

- Pocket-world browser UI backed by `listWorlds` / `listCells`.
- Streaming adapter that persists evicted cells and serves `CellSource` loads from this store.
- Retention/compaction policy owned by the game, not by this persistence layer.

## 11. Verification

```powershell
.\gradlew.bat :world-db:test :world-db:check --console=plain
```

Coverage includes schema v1 creation, v1-to-v2 migration with existing rows, newer-version
rejection, reopen persistence, world CRUD and id ordering, duplicate worlds, cascade deletes and
foreign keys, snapshot ordering/latest/upsert/deletion/reopen, transactional world+snapshot create
rollback and world mismatch rejection, cell ordering/LOD coexistence/binary payloads/upserts,
replace rollback for cells and entities, entity index/generation ordering, command log ordering and
duplicates, in-memory mode, close/reopen, missing-parent opening, validation errors and
insertion-order-independent logical snapshots.
