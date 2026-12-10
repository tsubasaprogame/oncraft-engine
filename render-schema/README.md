# Render schema v2 — prototype

Status: **wired opt-in binary transport**, 2026-12-08. Schema v1 JSON Lines
remains the default for the live bridge and the native client. The binary
transport is additive and selected explicitly (`oncraft.render.protocol` /
`--protocol`), so old clients see exactly the v1 bytes.

## Decision: Protobuf (proto3)

The canonical IDL is
[`proto/oncraft/render/v2/render_contract.proto`](proto/oncraft/render/v2/render_contract.proto),
package `oncraft.render.v2`, schema version **2**.

### Why not FlatBuffers

FlatBuffers was evaluated first and the tool was obtainable and clean:

* `flatc 25.12.19` from the official GitHub release.
* ZIP SHA-256 `68d51916873a3dbdaf7997ddfbbbfd6472b5907ffc62ccc9a88d146bbc0db87d`,
  matching the digest in the release's SLSA provenance.
* Windows Defender custom scan: no detections.

It was rejected for this prototype for two concrete reasons:

1. **No map type.** v1 `RenderPlayer.reputation` and `RenderReward.reputation`
   are JSON objects (`{"traders":-1}`). FlatBuffers has no map, so the fixture
   cannot be fed to `flatc --binary`: it stops at
   `expecting: [ instead got: {` on the first reputation object.
2. **No JSON DTO codegen.** `flatc` generates binary accessors, not types that
   parse the v1 JSON fixture. The acceptance test for this wave is explicitly
   "the JSON fixture is parsed by the generated Kotlin and Rust types".
   Converting the fixture to a FlatBuffer first would test `flatc`, not the
   generated types.

Protobuf's canonical JSON mapping matches v1 directly:

* snake_case proto fields → lowerCamelCase JSON (`schemaVersion`, `hullHp`, …);
* `map<string, int32>` → JSON object;
* enum values serialize by name (`PLANET`, `SET_AUTOPILOT`, …);
* 64-bit integers accept both JSON numbers and strings.

FlatBuffers remains a reasonable candidate for the **binary** wire in a later
wave, but the JSON-compatible contract is the current bottleneck.

### Toolchain verification

`protoc` 3.25.5 (`libprotoc 25.5`), Windows x86_64, from Maven Central:

```text
https://repo1.maven.org/maven2/com/google/protobuf/protoc/3.25.5/protoc-3.25.5-windows-x86_64.exe
SHA-1   bd818ec54b74d5e7a2413f0b41159cf6adb4e83a   (matches the .sha1 published by Maven Central)
SHA-256 b0a77918138b42de5692c94ad5c099c203cede89b1132acc614ddffc82672da9
```

Windows Defender custom scan of the downloaded executable: no detections.
`render-schema/generate.ps1` pins the SHA-256 and refuses a mismatching binary.

Rust codegen uses `prost-build 0.14.6` + `pbjson-build 0.9.0`; the runtime crate
uses `prost 0.14.6` + `pbjson 0.9.0`. Kotlin codegen uses protoc's built-in
`--kotlin_out` and `--java_out`; the test module uses
`protobuf-java/-kotlin/-java-util 3.25.5`.

## Layout

```text
render-schema/
  proto/oncraft/render/v2/render_contract.proto   canonical IDL
  generated/kotlin/org/oncraft/render/schema/v2/  committed protoc Kotlin + Java
  generated/rust/oncraft.render.v2.rs             committed prost types
  generated/rust/oncraft.render.v2.serde.rs       committed pbjson JSON impls
  codegen/                                        prost/pbjson regeneration tool
  rust/                                           standalone crate + round-trip tests
  kotlin/                                         standalone Gradle project + JUnit tests
  generate.ps1                                    Windows regeneration
  generate.sh                                     POSIX regeneration (PROTOC=...)
```

Generated sources are committed deliberately so a reviewer can inspect the
prototype without installing protoc. Do not hand-edit files under
`generated/`.

## Regeneration

Windows (downloads and checksum-verifies protoc if `PROTOC` is not set):

```powershell
.\render-schema\generate.ps1
```

POSIX (supply a verified protoc):

```bash
PROTOC=/path/to/protoc-25.5 ./render-schema/generate.sh
```

The script rewrites only `generated/kotlin/org/oncraft/render/schema/v2/` and
`generated/rust/`, then runs the Rust codegen crate. It does not touch any live
module.

## Contract coverage

The schema covers every v1 wire type:

| v1 Kotlin | v2 proto |
|---|---|
| `RenderSnapshot` | `RenderSnapshot` |
| `RenderShip` | `RenderShip` |
| `RenderBody` / `RenderBodyKind` | `RenderBody` / `RenderBody.Kind` |
| `RenderLocation` / `RenderLocationKind` | `RenderLocation` / `RenderLocation.Kind` |
| `RenderInteraction` | `RenderInteraction` |
| `RenderPlayer`, `RenderDialogue`, `RenderChoice` | same names |
| `RenderActivitySummary`, `RenderReward`, `RenderItemReward` | same names |
| `RenderMarket`, `RenderMarketOffer`, `RenderFuel`, `RenderCargo` | same names |
| `RenderCombat`, `RenderWeaponTarget`, `RenderShot`, `RenderWeapon` | same names |
| `RenderCommand` + all 21 `RenderCommandKind` values | `RenderCommand` + `RenderCommandKind` |
| `CommandAck` | `CommandAck` |
| `RenderProtocolError` | `RenderProtocolError` |
| `RenderSnapshotDelta`, `RenderShipDelta` | same names |
| `RenderVector3`, `RenderColor` | same names |
| `RenderSkinnedEntity` / `RenderSkinnedMeshKind` | same names (`BAR`, `CAPSULE`) |
| `RenderModelInstance` | `RenderModelInstance` (fields 1..8) |
| `RenderServerMessage` (Kotlin sealed interface) | no wire type; the `type` discriminator plus the per-message types |

`RenderMessageType` keeps `SNAPSHOT = 0`, `COMMAND = 1`, `COMMAND_ACK = 2`,
`PROTOCOL_ERROR = 3`, `SNAPSHOT_DELTA = 4`.

## Schema notes and v1 compatibility

* **Enums with colliding values.** Proto enum values share the package scope,
  so `RenderBodyKind.PLANET` and `RenderLocationKind.PLANET` cannot both be
  top-level. Both are nested (`RenderBody.Kind`, `RenderLocation.Kind`); the
  JSON values stay `PLANET`, `MOON`, `STATION`, `SPACE`, `FACILITY`. Generated
  type names therefore differ from v1; the wire does not.
* **Optional presence.** Fields that are nullable in v1 are `optional` in
  proto3: `orbit_radius`, `orbit_parent_id`, `hub_*`, `stock`, `image_id`,
  `objective`, `shared_target_id`, command arguments, delta fields. This
  preserves "absent" versus zero/empty.
* **`from` / `to`.** Proto fields are `from_point` / `to_point` with
  `json_name = "from"` / `"to"`; JSON is unchanged.
* **`RenderChoice.enabled`.** v1 defaults to `true`. Proto3 cannot express a
  non-zero default, so the field is `optional bool`; omit it for enabled and
  use `enabled_or_default` (Kotlin/Rust helper in the test layer) for the v1
  semantics.
* **`type` discriminator.** It is `optional RenderMessageType` on every wire
  message. Absent means the message-specific v1 default (`SNAPSHOT`,
  `COMMAND`, `COMMAND_ACK`, `PROTOCOL_ERROR`, `SNAPSHOT_DELTA`). The Rust
  prototype exposes `message_type::*` helpers; Kotlin uses `hasType()`.
* **`schemaVersion`.** Plain `int32`; proto3 cannot default it to 2. Writers
  MUST set 2. `schema_version_or_default(0) == 2` in the Rust helper; the
  Kotlin compatibility layer should do the same when it is wired.
* **Skinned entities.** `RenderSnapshot.skinned_entities` is field `102` in
  the v2 additive range. It mirrors the v1 JSON channel one-to-one
  (`id`, `mesh`, `position`, `rotation`, `scale`, `baseColor`, `metallic`,
  `roughness`, 16 `Double` palette values per bone). `BAR` is value 0 and
  `CAPSULE` is value 1. An empty list is not encoded, so existing v2 payloads
  re-encode byte-identically.
* **Model instances.** `RenderSnapshot.model_instances` is field `103` in the
  v2 additive range. It mirrors the v1 `modelInstances` channel one-to-one
  (`id`, `modelId`, `position`, `rotation`, `scale`, optional `tint`,
  optional `emissive`, optional `layer`). Positions stay `Double`; rotation is
  Euler YXZ radians. An empty list is not encoded, so existing v2 payloads
  re-encode byte-identically. The `modelId` names a client-side registered
  asset (`--model <id>=<path>`), not a field on the wire snapshot.
* **Maps are deterministic in Rust.** `RenderPlayer.reputation` and
  `RenderReward.reputation` are generated as `BTreeMap` (prost/pbjson config).
  Kotlin must build/sort maps before serialising a snapshot if byte-stable
  output matters.
* **Unknown fields.** v1 Jackson uses `FAIL_ON_UNKNOWN_PROPERTIES=false` and
  the Rust protocol ignores unknown fields. The prototype matches this:
  Kotlin uses `JsonFormat.parser().ignoringUnknownFields()`; Rust is generated
  with `pbjson-build`'s `ignore_unknown_fields()`. Unknown **enum values** are
  still rejected, which is the safe default for commands.
* **Field numbers.** Existing v1 fields use 1..N. `100..199` is reserved for
  v2 minor additions and `200..299` for v3 in the top-level messages. Never
  reuse a number; remove fields with `reserved`.

### Protobuf JSON and int64

Canonical proto JSON emits 64-bit integers as strings (`"sequence":"1"`).
Both test parsers accept numbers and strings, so the v1 fixture (numbers)
parses unchanged. If v2 JSON is diffed byte-for-byte against v1 output, expect
that difference; compare decoded values instead.

## Tests

Rust (standalone crate, real v1 fixture embedded at compile time):

```text
cargo test --manifest-path render-schema/rust/Cargo.toml
5 passed; 0 failed
```

Kotlin (standalone Gradle project, real v1 fixture read from the repository):

```text
.\gradlew.bat -p render-schema/kotlin test --console=plain
BUILD SUCCESSFUL
SnapshotV1RoundTripTest: tests=6 failures=0 errors=0 skipped=0
```

Both suites cover:

* `render-client-rs/fixtures/snapshot-v1.json` parsed by the generated types;
* key fields: `schemaVersion == 1`, `sequence`, `tick`, `systemId`,
  `worldPhase`, ship hull/model/modules/weapons, body kinds, interaction
  credits/player/reputation/activity/reward, jump points, location;
* re-serialisation and re-parse (round-trip) through proto JSON;
* unknown JSON field tolerance;
* inline `SNAPSHOT_DELTA`, `COMMAND`, `COMMAND_ACK`, `PROTOCOL_ERROR` shapes;
* `RenderChoice.enabled` presence/default;
* the generated Kotlin DSL (`renderPoint { ... }`).

## Binary transport (opt-in)

`:render-protocol-v2` and `oncraft-protocol` implement the same frozen frame:

```text
frame   := "OC2\0" | payload_len u32 big-endian | payload[payload_len]
payload := protobuf RenderEnvelope (schema_version = 2)
```

* Max payload 8 MiB; zero length, oversize, bad magic and truncated frames are
  rejected.
* Kotlin server modes: `json` (default, byte-identical to v1), `binary`, and
  `dual` (starts JSON, switches the connection on its first binary frame).
* Rust client modes: `json` (default), `binary` (hello on connect), and `auto`
  (first byte `{` = JSON, OC2 magic = binary; hello only after detection).
* Per-connection counters (messages/bytes in/out, decode/encode errors, mode,
  last message type) are logged on disconnect and exposed read-only.
* The cross-language fixture is `render-client-rs/fixtures/envelope-v2.bin`
  (Kotlin-produced frame) with its canonical JSON source
  `envelope-v2.json`; both Kotlin and Rust tests decode it.
* The skinned channel has its own pair:
  `skinned-envelope-v2.bin` / `skinned-envelope-v2.json`, generated from
  `skinned-snapshot-v1.json` (one `BAR` and one `CAPSULE` entity). Kotlin and
  Rust assert that the JSON and binary forms decode to the same values and
  that both native render paths produce the same skinned frame.

### What this slice does not do

* No negotiation, default flip or automatic capability-based switch. JSON
  remains the default in both implementations.
* No asset/resource channel and no compression or checksum.
* `RenderSnapshot.renderOrigin` / `spaceUnit` are carried in the v2 additive
  range (`render_origin = 100`, optional `space_unit = 101`) so binary
  transport preserves absent-vs-zero semantics.
* `RenderSnapshot.skinnedEntities` is carried as field `102` and
  `modelInstances` as field `103`. Generic `entities` and `camera` remain JSON
  schema-v1 only, so entity/camera scenes still need JSON Lines.
* The nested message `schemaVersion` stays at the v1 DTO value (1); only the
  envelope writer sets 2. A missing nested value decodes as 2.
* No performance measurement of protobuf encoding versus the JSON Lines path
  yet.
* Regenerate Kotlin/Rust together; the generated sources are committed and
  excluded from line-coverage gates.

## Migration plan to v2

1. **Review this prototype.** Confirm the wire decisions: proto3 JSON,
   `optional` presence, nested body/location enums, `schemaVersion` handling.
2. **Add a v2 adapter in `:render-api`.** Map the existing DTOs to the
   generated v2 types (or replace DTOs behind the same builders). Keep the v1
   JSON writer unchanged behind a feature flag.
3. **Dual-read on the bridge.** Accept `schemaVersion` 1 and 2; emit 1 by
   default. Add a bridge test that runs the v1 fixture through both paths and
   compares the decoded values.
4. **Switch the Rust client.** Replace the hand-written `messages.rs` mirror
   with the generated crate (or re-export it) once dual-read is green. Keep the
   existing fixture tests as the regression gate.
5. **Negotiate.** Let the client advertise v2; the server flips the default
   only after an ACK. Old clients keep receiving v1.
6. **Binary protocol.** Add length-delimited protobuf framing behind the
   negotiated capability; keep JSON Lines as the debug/fallback path. Measure
   snapshot size and encode/decode cost before removing JSON.
7. **Remove v1 DTOs** only after one release of dual support and fresh
   acceptance runs.

Rollback is trivial during steps 1–4: the prototype adds no production code
and no live version change.

## Risks

* **Generated bulk.** Committed protobuf Java/Kotlin is ~1.6 MB and noisy in
  review; generated files should be excluded from line-coverage gates and
  reviewed by regeneration diff, not line-by-line.
* **Toolchain pinning.** protoc, protobuf-java, prost and pbjson versions are
  coupled. Regenerate and test together; do not upgrade one side alone.
* **Proto3 defaults.** `schemaVersion`, `RenderChoice.enabled` and per-message
  `type` need explicit compatibility helpers; forgetting them silently changes
  v1 semantics.
* **JSON representation drift.** int64-as-string, omitted defaults and map key
  order mean proto JSON is not byte-identical to v1 Jackson output. Any
  golden-file tests must decode before comparing.
* **Enum evolution.** Adding enum values is wire-additive, but old clients may
  reject unknown values. Negotiate or keep enum additions behind a version
  bump for commands.
* **Map determinism on the Kotlin side.** Rust uses `BTreeMap`; Kotlin's
  protobuf map is insertion-ordered. The producer must sort keys if stable
  snapshots matter.
* **Nested enum naming.** `RenderBody.Kind` / `RenderLocation.Kind` differ from
  v1 `RenderBodyKind` / `RenderLocationKind`; mapper code must account for it.
* **No throughput data yet.** Binary protobuf is expected to be smaller and
  faster than JSON Lines, but this prototype does not prove it on the 40k-ship
  snapshot.
* **License/provenance.** protoc is fetched from Maven Central and verified by
  checksum; flatc was evaluated from a GitHub release and is not committed.
  Document tool sources in CI if the generator becomes part of the build.
