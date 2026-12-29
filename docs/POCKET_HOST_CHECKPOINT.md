# Pocket Host Checkpoint

Public engine-only persistence pattern for accepted authoritative pocket-host checkpoint state through the existing `:save-model` (`GameSaveService` / `SaveRegistry`).

## Scope

- Uses existing engine only: `PocketHostCheckpoint` + `PocketHostCheckpointCodec` + `NetworkHost.captureCheckpoint()` / `NetworkHost.bindFromCheckpoint(...)`.
- No new production storage engine. No mandatory runtime dependency. No global ECS.
- Application-owned integration (copyable): the game/app decides slot naming, when to save, and where to store files.
- Optional authoritative server may be local or dedicated; this does not promise live host transfer/migration.

## Save section envelope (explicit)

`SaveRegistry` does **not** persist `SaveSection.sectionVersion`. The envelope version is stored explicitly in section payload.

- Section id: `pocket-host` (fixed literal)
- Section payload (exact schema): `{"version": 1, "checkpointJson": "<strict checkpoint JSON string>"}`

```kotlin
class PocketHostSaveSection(
    private val checkpointJson: String,
) : org.oncraft.save.model.SaveSection {
    override val sectionId: String = "pocket-host"
    override val sectionVersion: Int = 1 // not persisted by SaveRegistry
    override fun serialize(): Any = mapOf(
        "version" to 1,
        "checkpointJson" to checkpointJson, // strict PocketHostCheckpointCodec JSON string
    )
}
```

Why string: `checkpointJson` is the strict `PocketHostCheckpointCodec` JSON string, preserving full-precision doubles / signed zero / Unicode and checkpoint codec validation independently of outer save-mapper normalization.

## Save (strict order)

1. Capture at a committed, quiescent tick: `host.captureCheckpoint()` (fails for unsupported attached runtime/director/pending work etc.).
2. Encode/prevalidate: `PocketHostCheckpointCodec.encode(checkpoint).getOrThrow()`.
3. Only then register section and save: `registry.register(PocketHostSaveSection(checkpointJson)); service.save(slot)`.
4. Use a fixed trusted literal slot. Use a temp dir / controlled save dir.

If capture/encode fails: do **not** register, do **not** save, do **not** overwrite an existing good slot.

## Load (strict fail-closed order)

Load with a fresh `GameSaveService`/`SaveRegistry` from disk, then validate before bind:

1. Require section `pocket-host` exists.
2. Require section node is an object with **exactly** fields `version`, `checkpointJson`.
3. Require `version` is integral `1` (reject string/float/coercion).
4. Require `checkpointJson` is textual and bounded (`<= PocketHostCheckpoint.MAX_JSON_BYTES` UTF-8 bytes).
5. Decode with `PocketHostCheckpointCodec.decode(checkpointJson)` (strict checkpoint validation).
6. Only after validation call `NetworkHost.bindFromCheckpoint(checkpoint, ...)`. For inner v2, pass explicit `runtimeFactories` registered by stable type ID. The outer envelope remains version 1.

Missing/invalid section/version/type/unknown field/malformed/oversize/inner-invalid checkpoint must fail closed before any listener bind.

```kotlin
// Imports: org.oncraft.core.errors.Result, org.oncraft.core.errors.OnCraftError,
// org.oncraft.net.mode.PocketHostCheckpoint, org.oncraft.net.mode.PocketHostCheckpointCodec.
fun fail(message: String): Result.Failure = Result.Failure(OnCraftError.ValidationError(message))

fun loadPocketHostCheckpoint(sectionNode: com.fasterxml.jackson.databind.JsonNode?): Result<PocketHostCheckpoint> {
    if (sectionNode == null || sectionNode.isNull) return fail("Missing save section 'pocket-host'")
    if (!sectionNode.isObject) return fail("Section 'pocket-host' must be an object")
    val obj = sectionNode as com.fasterxml.jackson.databind.node.ObjectNode
    val names = linkedSetOf<String>(); val it = obj.fieldNames(); while (it.hasNext()) names += it.next()
    if (names != setOf("version", "checkpointJson")) return fail("Section 'pocket-host' must contain exactly fields [version, checkpointJson]")

    val v = obj.get("version")
    if (v == null || !v.isIntegralNumber || v.isFloatingPointNumber || !v.canConvertToInt() || v.intValue() != 1)
        return fail("Section 'pocket-host' version must be integral 1")

    val cj = obj.get("checkpointJson")
    if (cj == null || !cj.isTextual) return fail("Section 'pocket-host' checkpointJson must be a string")
    val json = cj.textValue()
    if (json.length > PocketHostCheckpoint.MAX_JSON_BYTES || json.toByteArray(Charsets.UTF_8).size > PocketHostCheckpoint.MAX_JSON_BYTES)
        return fail("Section 'pocket-host' checkpointJson exceeds strict bound")

    return PocketHostCheckpointCodec.decode(json) // strict
}
```

## Optional ModeHost/ECS adapter example (test-side, narrow)

`PocketRuntimeModeCheckpointTest` shows an application-owned `CheckpointablePocketRuntime` adapter pattern (not a generic ModeHost serializer):

- Separate `ModeHost` per pocket, own bus, headless config.
- Cadence 1 inside the mode host; pocket pause/cadence is controlled by net-mode scheduling.
- ECS mode: deterministic component mutated by an actual ECS system; capture uses `EcsSnapshotCodec.saveToString(world)`; restore creates a fresh ModeHost/mode/world and uses `EcsSnapshotCodec.loadInto(freshWorld, payload)` (preserves entity IDs/generations), then re-registers system logic.
- Non-ECS mode: app-owned typed scalar counter mutated by actual `onTick`; strict small JSON payload.
- On factory/restore failure close the partially created ModeHost.

Not claimed/supported by this example: generic ModeHost serialization, arbitrary cadence, suspend/role state, diagnostic `tickCount`/`lastTick` continuity, or arbitrary payload schemas. Those need an app-owned adapter.

## Optional SQLite pocket repository bridge (test-side, narrow)

`NetworkHostRepositoryCheckpointTest` (pocket-worlds test) shows a caller-owned bridge using the existing generic `TypedPocketWorldRepository<PocketHostCheckpoint>` + `PocketSnapshotCodec<PocketHostCheckpoint>` (no new storage engine):

- **Aggregate consistency boundary:** one campaign-root host checkpoint is stored as one repository snapshot record (one world row / one snapshot row atomicity as provided by existing `WorldDatabase`). This is the cross-pocket coherence boundary.
- **Adapter:** narrow `oncraft.authoritative-pocket-host.v1` codec delegates to strict `PocketHostCheckpointCodec.encode/decode` and throws on `Result.Failure` (so invalid inner checkpoints are rejected before write/transaction by existing repo behavior).
- The example loads the highest-tick aggregate record, verifies outer tick and seed match the decoded host checkpoint, and rejects malformed/foreign-format/mismatched snapshots before opening a listener. Failed capture or invalid encode preserves the known-good aggregate.
- **Supports v1/v2 inner checkpoints** (no mandatory ECS). Runtime restore remains opt-in via explicit `runtimeFactories` passed to `NetworkHost.bindFromCheckpoint`.
- **Separate per-pocket SQLite records** may store unrelated streamed content, but are **not** a substitute for aggregate host coherence.

Not claimed/supported: cross-world multi-row atomic commit, fsync durability, live host migration, or production dependency from net-mode/ECS to pocket-worlds.

## Optional v3 application-command persistence wrapper (opt-in, bounded pilot)

This is a separate explicit path; it does not change default v1/v2 capture/bind behavior.

- **DTO/ABI split:** legacy `PocketHostCheckpoint` remains the v1/v2 DTO (no application snapshot property). v3 uses `ApplicationPocketHostCheckpoint(base: PocketHostCheckpoint, applicationCommandSnapshot: ApplicationCommandCheckpointSnapshot)`.
- **Codec:** legacy `PocketHostCheckpointCodec.encode/decode/validate` remain v1/v2. Legacy `decode()` rejects v3 (fail closed; cannot silently omit application state). v3 uses `encodeApplication/decodeApplication/validateApplication`.
- **Wire shape (v3):** flat legacy base fields plus `applicationCommandSnapshot` (`handlerTypeId`, `handlerSchemaVersion`, canonical `rules`, bounded `appStatePayload`, canonical bounded `acceptedReceipts`). v3 may also include v2 runtime snapshots.
- **Version convention (current code):** `base.version == 3` for v3 wrapper checkpoints encoded/validated by the wrapper codec. Legacy v1/v2 remain versions 1/2.
- **Capture:** legacy `captureCheckpoint()` fails closed when an application-command handler is attached/quarantined/pending/unsettled (before callbacks). Use `captureApplicationCheckpoint()` only with an attached persistent adapter at a quiescent committed tick.
- **Restore:** legacy `bindFromCheckpoint(...)` / `bindFromCheckpointWithApplicationPersistence(...)` signatures/defaults remain unchanged for v1/v2 base restore (legacy decode rejects v3). Use `bindFromApplicationCheckpoint(wrapper, ..., applicationCommandPersistenceFactory = ...)` for v3. Factory type/schema/canonical rules are validated before listener bind; adapter app state is restored once; staged adapter is closed on failure.
- **Receipt/idempotency limits:** bounded fail-closed ledger (global cap, 64 receipts/player pilot cap, serialized ledger byte budget). No silent eviction/reapply. Existing accepted replay is allowed when full (no mutation). This is a bounded pilot contract, not a production durability design.
- **Not claimed:** crash-safe exactly-once when external app commits persist independently before checkpoint capture (use explicit atomic app-owned contract), per-player transport authentication beyond narrow bound `playerId` demo identity, live migration, or production durability beyond tested bounded behavior.

## Limits / security caveats

- No fsync/durability guarantee beyond existing save-model atomic file replacement behavior.
- Existing outer save parser is permissive and reads the whole file; the strict inner validation is not a general untrusted-file size or duplicate-field defense. Keep the save directory controlled.
- Checkpoint does not save auth secrets / network identity secrets. Restored host/network identity is not strong authentication; caller must configure appropriate auth/TLS. No host transfer promise. No live host migration.
- An optional `CheckpointablePocketRuntime` captures opaque, bounded, versioned state at a quiescent host tick. Non-checkpointable runtimes and unsupported director state fail closed. Capture implementations must be read-only; plugin mutation is not rolled back.
- A `PocketRuntimeCheckpointFactory` restores fresh instances before listener binding. Missing type IDs, mismatched type/schema, duplicate returned instances and failed binding reject the restore. No mandatory ECS or mode-runtime dependency.
- v2 disk round trip is validated through the existing save-model path (`GameSaveService`/`SaveRegistry`, explicit outer envelope version 1, inner strict v2 checkpoint JSON string): save -> fresh load/decode -> `bindFromCheckpoint(..., runtimeFactories=...)` with real TCP reconnect. This validates persistence/restore wiring, not live migration.
- Application-specific runtime adapters remain application-owned; they must keep payload schemas versioned and fail closed on unknown/wrong schema.
- v3 application-command persistence (when explicitly used) is bounded/fail-closed and opt-in; it does not make legacy v1/v2 paths depend on an app-command handler.
