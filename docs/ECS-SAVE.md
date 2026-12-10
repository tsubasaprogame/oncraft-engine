# ECS snapshots (`:ecs-save`)

Status: new additive module, 2026-12-10. Versioned JSON persistence for any world built on
`:ecs-core`. It is a **snapshot bridge**, not a full save-game system: no systems, schedules,
services, files, compression, encryption or network replication are involved.

The module depends on `:core`, `:ecs-core`, `jackson-databind` and `jackson-module-kotlin`.
`:ecs-core` stays Jackson-free; only this module knows how to turn typed components into JSON.

## 1. Module layout

```text
ecs-save/src/main/kotlin/org/oncraft/ecs/save/
  EcsSnapshotException.kt   stable EcsSnapshotErrorCode + exception
  EcsSnapshotFormat.kt      FORMAT = "oncraft.ecs", CURRENT_VERSION = 1
  ComponentCodec.kt         ComponentCodec<T>, EcsCodecRegistry, UnknownComponentPolicy
  EcsSnapshotJson.kt        canonical ObjectMapper
  JacksonComponentCodec.kt  generic Jackson data-class codec
  EntityIdJson.kt           literal EntityId reference helper + component codec
  EcsSnapshotCodec.kt       save/load/loadInto, validation and ordering
```

## 2. Format v1

The writer emits compact JSON with a fixed field order. The example is indented for readability.

```json
{
  "format": "oncraft.ecs",
  "version": 1,
  "entities": [
    { "index": 0, "generation": 0 },
    { "index": 2, "generation": 4 }
  ],
  "components": [
    {
      "key": "org.example.Position",
      "entries": [
        {
          "entityIndex": 0,
          "entityGeneration": 0,
          "value": { "x": 1.0, "y": 2.0 }
        }
      ]
    }
  ],
  "freeSlots": [
    { "index": 1, "generation": 3 }
  ]
}
```

| Field | Required | Meaning |
|---|---|---|
| `format` | yes | Always `oncraft.ecs`. |
| `version` | yes | Snapshot schema version. This module reads and writes `1`. |
| `entities` | yes | Committed alive entities, sorted by index. Empty entities are included. |
| `components` | yes | Component sections sorted by stable `ComponentKey.name`. Empty storages are omitted. |
| `components[].key` | yes | `ComponentKey.name`: binary class name plus optional `#qualifier`. |
| `components[].entries` | yes | One entry per entity, sorted by `entityIndex`. |
| `entries[].entityIndex` | yes | Entity slot index; must match an entity in `entities`. |
| `entries[].entityGeneration` | yes | Exact generation of that entity; must match. |
| `entries[].value` | yes | Codec-owned JSON value. Its shape is not interpreted by this module. |
| `freeSlots` | no | Destroyed slots waiting for reuse, sorted by index. Omitted when empty. |

`value` may be any JSON value (object, array, string, number, boolean or null); the registered
codec owns its schema and validation.

## 3. Codec registry

```kotlin
val positionKey = ComponentKey.of<Position>()
val healthKey = ComponentKey.of<Health>()

val registry = EcsCodecRegistry.of(
    JacksonComponentCodec.of(positionKey),
    JacksonComponentCodec.of(healthKey),
)

val snapshots = EcsSnapshotCodec(registry)
val json = snapshots.saveToString(world)
val restored = snapshots.load(json)
```

A codec is typed by its key:

```kotlin
interface ComponentCodec<T : Any> {
    val key: ComponentKey<T>
    fun encode(value: T): JsonNode
    fun decode(node: JsonNode): T
}
```

- The registry is keyed by `ComponentKey.name`; duplicate registration fails with
  `DUPLICATE_COMPONENT`, independent of map/hash order.
- `JacksonComponentCodec` is sufficient for immutable data classes. `JacksonComponentCodec.of(key)`
  derives the class from the reified key type. A `Class<T>` constructor is available when no
  reified type is convenient.
- For ranges, dangling-reference checks, non-finite rejection or custom enums, write a
  `ComponentCodec` by hand. Codec failures are reported as `CODEC_FAILED` with the component key
  and entity.
- Codecs must be deterministic: the same value must encode to a structurally identical node, and
  decode followed by encode must not reorder or drop fields.

### Entity references

`EntityIdJson.encode/decode` and `EntityIdComponentCodec` provide the canonical reference shape:

```json
{ "index": 1, "generation": 7 }
```

References are **literal**. Restoration preserves exact indices and generations, so there is no
ordinal remapping, no compaction and no lookup table. A reference to an entity outside the snapshot
is not rejected by the snapshot layer; the owning game code validates its own reference graph.
`EntityId` fields inside ordinary data classes can also use `JacksonComponentCodec`; both forms use
the fields `index` and `generation`.

## 4. Save, load and loadInto

```kotlin
fun save(world: EcsWorld): JsonNode
fun saveToString(world: EcsWorld): String

fun load(json: String): EcsWorld
fun load(node: JsonNode): EcsWorld
fun loadWithDiagnostics(json: String): EcsSnapshotLoadResult
fun loadWithDiagnostics(node: JsonNode): EcsSnapshotLoadResult

fun loadInto(world: EcsWorld, json: String): EcsWorld
fun loadInto(world: EcsWorld, node: JsonNode): EcsWorld
```

- `save` performs the codec lookup preflight before building the tree. A non-empty world component
  without a codec fails with `MISSING_CODEC` before any output exists.
- `load` validates the whole document and builds a fresh world. Callers never receive a
  half-restored world.
- `loadInto` parses into a temporary world first. The target must be empty (`aliveCount == 0` and
  `slotCount() == 0`); any used target fails with `INVALID_ENTITY` before mutation. This strict rule
  avoids reconciling leftover free slots or generations with the snapshot.
- `EcsSnapshotLoadResult.skippedComponentKeys` reports keys skipped under
  `UnknownComponentPolicy.SKIP`.

## 5. Exact restoration and `:ecs-core` API

Snapshot v1 preserves entity slot indices, generations and alive count. The following additive
`EcsWorld` methods support it:

| Method | Contract |
|---|---|
| `componentKeys(): List<ComponentKey<*>>` | Keys ever used, sorted by stable name. Empty storages remain listed; snapshot writers skip `componentCount == 0`. |
| `forEachComponent(key) { entity, value -> }` | Components of one key in entity-index order. The pair list is captured before the first callback; add/replace/remove during the walk is safe. Destroyed entities are skipped. |
| `slotCount(): Int` | Number of entity slots ever allocated, including dead, free, reserved and retired slots. |
| `freeSlots(): List<EntityId>` | Detached, index-sorted free set. Reserved and retired slots are not free. |
| `restoreEntity(entity): Boolean` | Makes exactly `index:generation` alive. Returns `false` without mutation for an alive/reserved slot. Removes the index from the free set and increments `aliveCount`. Missing lower slots become dead, non-free gaps. Later `destroy` advances the generation normally. |
| `restoreFreeSlot(entity): Boolean` | Restores a dead/free slot without making it alive. Returns `false` for alive/reserved slots. A normal generation enters the free set; `Int.MAX_VALUE` restores a retired, non-reusable slot. |

A restored world therefore behaves like the saved one: `create()` reuses the same free indices with
the same generations, and stale handles from before a destroy remain stale.

## 6. Fidelity decisions and limits

- **Committed alive entities only.** Pending `EcsCommands` and reserved spawn ids are not saved.
  Flush or clear command buffers before taking a snapshot. A reserved slot is neither alive nor free,
  so it is simply absent from the snapshot; loading gives a world without that reservation.
- **Empty entities are saved** through the `entities` array even when they have no components.
- **Destroyed slots** are preserved through optional `freeSlots`. Without this field a reloaded world
  would reuse the right index with a reset generation.
- **Retired slots** (`Int.MAX_VALUE`) are not in the free set and are not serialized. This boundary is
  unreachable in practice and does not affect normal generation semantics.
- **Trailing non-free gaps** below the highest slot are not serialized unless they are alive or free;
  `slotCount()` may therefore be smaller after a load if a world had retired/gap slots above the last
  live or free slot. Normal create/destroy worlds do not produce such gaps.
- **Component values, not object identity**, are preserved. Value classes/references are re-created
  by their codec.
- **No systems or schedules.** `EcsWorld` state only. Re-register systems and schedules in code.
- **No file I/O.** Callers decide where to write the string/tree. No compression, encryption,
  migration chain or full `GameSave` integration is included.
- **No cross-world reference remapping.** Entity references are literal; a reference to an entity
  outside the snapshot stays exactly as written.

## 7. Error model

`EcsSnapshotException` carries a stable `EcsSnapshotErrorCode`; branch on `code`, never on message
text.

| Code | Typical cause |
|---|---|
| `INVALID_JSON` | Empty input, malformed JSON, or a non-object root. |
| `INVALID_FORMAT` | `format` is not `oncraft.ecs`. |
| `UNSUPPORTED_VERSION` | Missing/non-integral version or a version other than `1`. |
| `INVALID_FIELD` | Wrong JSON type, missing required field, blank component key. |
| `DUPLICATE_ENTITY` | Two records for one entity slot, or a free slot also alive. |
| `DUPLICATE_COMPONENT` | Duplicate component key, duplicate entry for one entity, or duplicate codec. |
| `OUT_OF_ORDER` | Entity, component-key or entry arrays are not in canonical order. |
| `INVALID_ENTITY` | Component entry references a missing entity or a different generation; invalid `loadInto` target. |
| `UNKNOWN_COMPONENT` | Snapshot key has no codec under `UnknownComponentPolicy.FAIL`. |
| `MISSING_CODEC` | A world component has no codec during save. |
| `CODEC_FAILED` | A codec threw, produced an invalid runtime type, or JSON serialization failed. |

Unknown component policy is explicit:

- `UnknownComponentPolicy.FAIL` (default) rejects the snapshot with `UNKNOWN_COMPONENT`.
- `UnknownComponentPolicy.SKIP` skips the whole component section and reports its key through
  `loadWithDiagnostics(...).skippedComponentKeys`. During save it also omits a world component whose
  key has no codec. This is lossy and intended for forward-compatible tooling, not normal game
  loading or saving.

## 8. Determinism and ordering

- `entities` is sorted by index (alive indices are unique).
- `components` is sorted by stable key name; entries are sorted by entity index.
- `freeSlots` is sorted by index and omitted when empty.
- Object fields are written by explicit `format`, `version`, `entities`, `components`, `freeSlots`
  order.
- No wall clock, RNG, JVM identity hash or hash-map iteration affects output.
- Saving the same world twice produces identical bytes. `save -> load -> save` is byte-identical.
- Insertion order of components does not affect the document.

## 9. Jackson notes

- `EcsSnapshotJson.mapper` registers `KotlinModule`, ignores unknown properties, sorts map entries by
  key, omits nulls and writes compact output.
- Data classes should use ordinary constructor properties. Use `@JsonProperty` for explicit wire
  names and safe defaults; unknown future fields are ignored during decode.
- Non-finite numbers (`NaN`, `Infinity`) are **not** globally rejected: the owning codec must validate
  them. A strict codec should throw during `encode`/`decode`, which becomes `CODEC_FAILED`.
- `EntityIdJson` validates non-negative 32-bit coordinates; generic Jackson decoding of an `EntityId`
  also enforces its value-class invariants.

## 10. Verification

```bash
./gradlew :ecs-core:test :ecs-save:test :ecs-save:check
```

Coverage includes full round-trip with empty entities and reused generations, free-slot reuse,
byte-identical `save -> load -> save`, insertion-order independence, empty world, unknown version,
malformed JSON, missing codec, unknown component (fail and skip), duplicate entities/components,
out-of-order arrays, invalid entity references, codec failures, non-finite validation, reserved
commands, `loadInto` behavior, and the additive `ecs-core` snapshot API.
