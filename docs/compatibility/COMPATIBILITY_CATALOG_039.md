# Compatibility Catalog (ARCH039)

Public baseline: `b3f445bf66d91780cff02d3bda0c7be6d0e9ec08`. Immutable fixture baseline; tests run through each owning module.

## Modules pinned (3)

| Module | Loader/API | Fixture coverage |
|---|---|---|
| `input-actions` | `InputMapConfig.fromJson` / `InputMapJson.read/write` / `toInputMap().toConfig()` | v1 historical, v2 secondary slot, v3 nonempty `chordSpecs`, v4 physicalKey+ramp, shipped v4 baseline, bad unknown field, unsupported v5 |
| `scene-model` | `SceneDocumentService.decode/load/save` (`SceneMigrator`) | v1 canonical meaningful data (parent/transform/assets/typed component/properties/metadata), unknown-field additive load, bad future version, malformed |
| `save-model` | `GameSaveService.load/save`, `SaveMigrator.migrate` | v1 with metadata + unknown opaque section + nested integers, future version reject (migrator), bad shape, real save/load path |

## Actual loader policies / limitations (evidenced)

### input-actions
- Parser: Jackson + `FAIL_ON_UNKNOWN_PROPERTIES = true`; unknown fields fail (`INVALID_CONFIG`).
- Supported versions: `1,2,3,4` (`SUPPORTED_VERSIONS`). Unsupported (e.g. 5) fails (`UNSUPPORTED_VERSION`).
- v1 loads with default `slot=PRIMARY`, `kind=ASSIGNABLE` (missing fields).
- v2 carries slot/kind metadata; v3 carries optional `chordSpecs`; v4 adds `physicalKey` and optional `ramp`.
- `InputMapJson.write` preserves the config's version field and canonicalizes order; it does **not** force-upgrade v1/v2/v3 documents to v4.
- `InputMapConfig.from(map)` / runtime `map.toConfig()` produces current v4 config intentionally (not a file-format preservation path).
- Regression fixed: `toInputMap()` now forwards `binding.ramp`; physical buttons reach full scale over held ticks and reset on release. Axis ramp metadata survives the runtime round trip but does not scale analog resolution. Missing ramp retains instant historical behavior.
- Canonical writer: stable pretty JSON (`DefaultPrettyPrinter`, 2-space, newline-terminated).

### scene-model
- Parser: Jackson with `FAIL_ON_UNKNOWN_PROPERTIES = false`; unknown fields are tolerated at top/entity/component/property levels (additive behavior).
- `SceneMigrator`: missing version treated as current; future version rejected; older version without migration rejected.
- `SceneDocumentService.save` rejects `version > CURRENT` before write; writes atomically (`.tmp` then move). Invalid docs fail before temp write.
- Unknown fields are ignored by loader/model and therefore not preserved on re-encode; canonical meaningful data is preserved. Prefab compatibility validates known `lighting.sunIntensity` and a typed stored property on unknown plugin component `compat.marker`; the authored fixture is independent, not a released historical asset.

### save-model
- Parser: Jackson with `FAIL_ON_UNKNOWN_PROPERTIES = false`; unknown opaque sections preserved as `JsonNode`; unknown typed top-level fields are ignored.
- `GameSaveService.load`: applies `migrator` only when provided (`migrator?.migrate(save) ?: Result.Success(save)`).
- `SaveMigrator` (when used): migrates sequentially; missing migration step fails; future `formatVersion > current` fails.
- **Recorded gap (existing behavior, not changed):** default `GameSaveService` without migrator accepts future `formatVersion` payloads (permissive). Future rejection is enforced only when an explicit migrator is configured.
- Atomic save: `.tmp` then move/replace; temp cleaned on failure.

## Fixture provenance / hashing

- `fixture_input_map_v4_shipped_baseline.json` is an exact byte copy of public `config/input-map.json` at the pinned baseline commit. SHA-256 recorded in the table below.
- Other fixtures are authored test fixtures (literal, UTF-8) based on schemas/examples evidenced in accepted refs; they are not claimed as historical release artifacts. SHA-256 recorded in the table below.

## Reproducible Gradle command (standard test resources)

Run the fixture tests from an engine checkout:

```bash
./gradlew :input-actions:test --tests org.oncraft.input.InputMapCompatibilityTest \
  --tests org.oncraft.input.InputRampRegressionTest \
  :scene-model:test --tests org.oncraft.scene.model.SceneDocumentCompatibilityTest \
  :scene-model:test --tests org.oncraft.scene.prefab.ScenePrefabCompatibilityTest \
  :save-model:test --tests org.oncraft.save.model.GameSaveCompatibilityTest
```

(Windows: `gradlew.bat ...`)

## Acceptance

The resources are pinned by SHA-256 in the corresponding test classes; fixture changes require an explicit compatibility review. Passing tests do not imply all engine APIs or wire formats are covered. Clean baseline review: 147 input-actions, 65 scene-model and 38 save-model tests passed, including 22 compatibility/regression tests (250 total; zero failures, errors or skips).

## Fixture hashes

| Resource | SHA-256 | Provenance |
|---|---|---|
| `input-actions/src/test/resources/compat/input/fixture_input_map_bad_unknown_field.json` | `f0fe92f9489d009bdf8867480c6f40c12e0687c6f4e49ab2ebf6d9fa18c9eb5d` | authored fixture |
| `input-actions/src/test/resources/compat/input/fixture_input_map_v1_historical.json` | `935382c0ca556728f6251707e1f064ebd1ef854aaca5f39d6253ef1ae78a5b5d` | authored fixture |
| `input-actions/src/test/resources/compat/input/fixture_input_map_v2_secondary_slot.json` | `287d6f2be033dbc4721485ce5cc5a8a8eb5f30c7537eca186f7b87716ddcfcfe` | authored fixture |
| `input-actions/src/test/resources/compat/input/fixture_input_map_v3_nonempty_chordspecs.json` | `dc3cf53daaa47d40c794ec92ba99b26852194543fe1b0c8dc0834cddec7c1429` | authored fixture |
| `input-actions/src/test/resources/compat/input/fixture_input_map_v4_physicalkey_ramp.json` | `1df845ce49fcf17048eafafab5e31856815e73776f4e36d055208e8efa7c73c9` | authored fixture |
| `input-actions/src/test/resources/compat/input/fixture_input_map_v4_shipped_baseline.json` | `ec6189f59a32a176e24d3e2e458b3ad87383a5be33e342c9472ed8283c0c7bbc` | **source baseline copy** (`config/input-map.json` at pinned commit) |
| `input-actions/src/test/resources/compat/input/fixture_input_map_v5_unsupported.json` | `4c07dda666e18a6f595a1c70b7d153734f379fa68fcce27cde3904696648ed38` | authored fixture |
| `scene-model/src/test/resources/compat/scene/fixture_prefab_bad_future_version.json` | `24b79329e02ddb1d6c41d36a996f3ae1a0c52ba7d0527a8064679e68ea514c30` | authored fixture |
| `scene-model/src/test/resources/compat/scene/fixture_prefab_v1_canonical.json` | `b7891e1db1a231d99104aa1d7443674535bbac8d4be96397386097f5d7e809d3` | authored fixture |
| `scene-model/src/test/resources/compat/scene/fixture_prefab_v1_unknown_fields.json` | `2bcba3a0b357848108a98ad6aea7a09de1ead08494338cb2d1a5b8e84aec4e5f` | authored fixture |
| `save-model/src/test/resources/compat/save/fixture_save_bad_shape.json` | `5273e180b3a8d60076d7b79e73b8960c0f0f94f8dbf4dcc5e4b18bdd047006c2` | authored fixture |
| `save-model/src/test/resources/compat/save/fixture_save_v1_with_unknown_section.json` | `baf2a27af658f4b684b4aad247dfc728ce19acfaf91512f9851e48d0f53a2aee` | authored fixture |
| `save-model/src/test/resources/compat/save/fixture_save_v2_future.json` | `e7ccc277a6affdf507d644ba1290fd314d78e1714650a9d4ba421bb64bc4b948` | authored fixture |
| `scene-model/src/test/resources/compat/scene/fixture_scene_bad_future_version.json` | `4560f88cead3fdb6289bdb9be04e9a0fb0d12fbcf0704ebd2cf72ce674ebb847` | authored fixture |
| `scene-model/src/test/resources/compat/scene/fixture_scene_v1_canonical.json` | `911f6e6698570ea371f1df03015c45d7ef386f21eac938a35712c4c193d95669` | authored fixture |
| `scene-model/src/test/resources/compat/scene/fixture_scene_v1_unknown_fields.json` | `47a9b42b48637e9c5e9b7a87425cb783e6f6972f648ede637a1eb102fb41ced3` | authored fixture |
