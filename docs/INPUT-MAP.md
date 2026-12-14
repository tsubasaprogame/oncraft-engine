# INPUT-MAP: Versioned Input Map Configuration

`docs/INPUT-MAP.md` describes the engine-level equivalent of Godot's **Input Map** in
`:input-actions`: a versioned, human-editable action/binding configuration, default bindings,
runtime remapping, sparse user overrides and deterministic persistence. It is the Kotlin source of
truth that UI and native adapters consume; it does not poll devices or change the tick resolver.

The runtime resolver ([InputActions](INPUT-ACTIONS.md)) is unchanged. Configuration only decides
which controls feed which actions in which context.

## 1. Relationship to `:input-actions`

| Layer | Type | Responsibility |
|---|---|---|
| Runtime map | `InputMap` | Immutable actions, contexts, bindings, chords and chord specs |
| JSON document | `InputMapConfig` | Canonical `oncraft.input-map` v4 reader/writer |
| User overrides | `InputProfile` | Sparse, versioned action replacements |
| Defaults + overrides | `InputSettings` | Merged config and lazily built `InputMap` |
| Persistence | `InputSettingsStore` | Atomic user-file load/save with safe fallback |
| Resolver | `InputActions` | Per-tick `InputFrame` → `ActionState` |

The default document lives at [`config/input-map.json`](../config/input-map.json). A user profile is
a separate file whose path is supplied by the caller, for example
`Path.of("saves", "input-profile.json")`.

Jackson is used only for these documents (`oncraft.jackson-library` convention); the resolver remains
pure Kotlin/JVM with no platform input dependency.

## 2. Schema v4

```json
{
  "format": "oncraft.input-map",
  "version": 4,
  "contexts": [
    {"id": "gameplay", "priority": 100, "enabledByDefault": true},
    {"id": "menu", "priority": 200, "enabledByDefault": false}
  ],
  "actions": [
    {
      "id": "move_forward",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "W", "scale": 1.0, "deadZone": 0.0, "invert": false},
        {"context": "gameplay", "device": "physicalKey", "code": "KeyW", "ramp": 0.25},
        {"context": "gameplay", "device": "gamepadAxis", "name": "LeftTrigger", "scale": 1.0, "deadZone": 0.1, "invert": false},
        {"context": "gameplay", "device": "gamepadStick", "name": "Left", "axis": "Y", "scale": 1.0, "deadZone": 0.15, "invert": true, "slot": "GAMEPAD"}
      ]
    }
  ]
}
```

Versions 1–3 documents remain readable. V1 documents are treated as v2 with
`slot = PRIMARY` and `kind = ASSIGNABLE` for every binding. V2 documents are treated as v3 with
an empty `chordSpecs` array per action. V3 documents have no `physicalKey` bindings and no `ramp`
fields. Written documents always carry the current version; `slot`/`kind`/`ramp` are omitted when
they hold their defaults and `chordSpecs` is omitted when an action has no spec, so a plain
v4 document without optional extensions stays close to the v1 shape.

### Contexts

| Field | Meaning |
|---|---|
| `id` | Non-blank context id; no surrounding whitespace or control characters |
| `priority` | Higher wins; equal priorities fall back to id order |
| `enabledByDefault` | Seeds `InputActions`; it does not make the context immutable |

Profiles cannot change context priority or enablement. Contexts always come from the default map.

Contexts may carry an optional runtime `predicate: (InputFrame) -> Boolean` that activates a
disabled context when the condition holds on the current frame. Predicates are runtime metadata
only — they are never serialized to JSON, so the `oncraft.input-map` schema is unchanged and no
version bump is needed for them. See [INPUT-ACTIONS.md](INPUT-ACTIONS.md) for the activation rules.

### Actions and bindings

| Field | Meaning |
|---|---|
| `actions[].id` | Non-blank action id, validated by `ActionId` |
| `actions[].bindings` | Ordered binding list; may be empty to declare an unbound action |
| `bindings[].context` | Must name a declared context |
| `bindings[].device` | One of the five devices below |
| `bindings[].scale` | Finite, non-zero; defaults to `1.0` |
| `bindings[].deadZone` | Finite, `0.0 <= deadZone < 1.0`; defaults to `0.0` |
| `bindings[].invert` | Applied after the dead zone and before scale; defaults to `false` |
| `bindings[].ramp` | Optional finite positive attack rate for button bindings; omitted when `null` |
| `bindings[].slot` | Optional role label: `PRIMARY` (default), `SECONDARY` or `GAMEPAD`; omitted when `PRIMARY` |
| `bindings[].kind` | Optional reassignment policy: `ASSIGNABLE` (default), `FIXED` or `HIDDEN`; omitted when `ASSIGNABLE` |

`slot` and `kind` are binding metadata introduced in v2. They do not change how a binding
contributes to its action and are not part of duplicate detection. `FIXED` bindings ignore
profile overrides and cannot be reassigned or removed (see [Conflict resolution during
merge](#conflict-resolution-during-merge)); `HIDDEN` bindings are runtime-equivalent to
`ASSIGNABLE` and only tell settings UIs not to list them. Chords carry no `slot`/`kind`.

| `device` | Required fields | Runtime control |
|---|---|---|
| `key` | `code` | `InputControl.Key(code)` |
| `physicalKey` | `code` (W3C `KeyboardEvent.code`) | `InputControl.PhysicalKey(code)` |
| `mouseButton` | `name` | `InputControl.MouseButton(name)` |
| `gamepadButton` | `name` | `InputControl.GamepadButton(name)` |
| `gamepadAxis` | `name` | `InputControl.GamepadAxis(name)` |
| `gamepadStick` | `name`, `axis` (`X` or `Y`) | `InputControl.GamepadStick(name, axis)` |

Fields that do not belong to a device are rejected instead of ignored: a key binding may not carry
`name`, a physical key may not carry `axis`, a gamepad button may not carry `code`, and a stick
requires `axis`. Unknown devices fail with `UNSUPPORTED_DEVICE`; malformed controls, scale, ramp or
dead zones fail with `INVALID_BINDING`.

Bindings are flattened into the shared shape. Scale/dead-zone/ramp semantics are exactly
`ActionBinding` semantics from [INPUT-ACTIONS.md](INPUT-ACTIONS.md): dead zones rescale outside the
threshold, inversion happens before scaling, ramp multiplies button contributions by held ticks, and
the result is clamped to `-1..1`.

### Chords

The shared schema carries bindings only. Chords are represented by an optional per-action
extension that is emitted only when an action actually has a chord:

```json
{
  "id": "dash",
  "bindings": [{"context": "gameplay", "device": "key", "code": "A"}],
  "chords": [
    {
      "context": "gameplay",
      "first": {"device": "key", "code": "A"},
      "second": {"device": "key", "code": "D"},
      "scale": 1.0,
      "invert": false
    }
  ]
}
```

A chord contains two different button controls and is canonicalized by `stableId`. Documents
without chords are exactly the shared schema, so adapters that reject unknown fields work with
them. An adapter that does not implement chords can reject documents that contain the optional
field; document that limitation rather than silently dropping chords.

### Chord specs

Version 3 adds an optional per-action `chordSpecs` array for N-ary combos with an optional primary
trigger:

```json
{
  "id": "grapple",
  "bindings": [{"context": "gameplay", "device": "key", "code": "E"}],
  "chordSpecs": [
    {
      "context": "gameplay",
      "controls": [
        {"device": "key", "code": "Shift"},
        {"device": "key", "code": "Space"}
      ],
      "primary": {"device": "key", "code": "Space"},
      "scale": 1.0,
      "invert": false
    }
  ]
}
```

`controls` is an ordered array of at least two distinct button controls (the same five devices as
`bindings[].device`, axis controls rejected with `INVALID_CHORD`); `primary` is optional and must be
one of `controls`; it selects which control produces the fresh press edge while the spec is held.
Duplicate detection is unified with chords: the key is the sorted control set plus the primary, so a
binary chord and an equal two-control spec without a primary collide with `DUPLICATE_BINDING`.
Runtime semantics (suppression, primary edge) are described in
[INPUT-ACTIONS.md §9](INPUT-ACTIONS.md). Like `chords`, `chordSpecs` is emitted only when an action
actually has a spec.

### Canonical order and validation

`InputMapJson.write` canonicalizes before serializing:

1. contexts by descending priority, then id;
2. actions by id;
3. bindings by control `stableId`, context, scale, dead zone, inversion;
4. chords by both control `stableId`s, context, scale, inversion;
5. chord specs by sorted control `stableId`s, context, primary, scale, inversion.

`InputMapJson.read` and `InputMapConfig.fromJson` reject unknown JSON fields. Validation fails with a
stable `InputException` code for:

- wrong `format` (`INVALID_CONFIG`) or unsupported `version` (`UNSUPPORTED_VERSION`);
- blank/duplicate contexts (`INVALID_CONTEXT`, `DUPLICATE_CONTEXT`);
- blank/duplicate actions (`INVALID_ACTION`, `DUPLICATE_ACTION`);
- bindings, chords or chord specs in unknown contexts (`UNKNOWN_CONTEXT`);
- duplicate exact binding/chord tuples or chord-spec keys (`DUPLICATE_BINDING`);
- unsupported devices (`UNSUPPORTED_DEVICE`);
- invalid controls, scale or dead zones (`INVALID_BINDING`);
- invalid chords such as two identical or non-button controls, or invalid chord specs such as fewer
  than two button controls, duplicate controls or a primary outside the control set
  (`INVALID_CHORD`);
- a profile merge that cannot resolve an override conflict (`CONFLICT`, with the `REJECT`
  strategy or two overridden actions involved);
- a rebind or removal that targets a fixed binding (`FIXED_BINDING`).

Action and context duplicates are rejected even when they would otherwise be harmless, so a typo is
always visible in the source document.

## 3. Default bindings

`config/input-map.json` declares two contexts:

| Context | Priority | Enabled by default |
|---|---|---|
| `menu` | 200 | no |
| `gameplay` | 100 | yes |

Default actions:

| Action | Keyboard | Gamepad |
|---|---|---|
| `move_forward` | `W`, `Up` | Left stick `Y` (inverted, dead zone `0.15`), `LeftTrigger` (dead zone `0.1`) |
| `move_backward` | `S`, `Down` | Left stick `Y` (dead zone `0.15`) |
| `steer_left` | `A`, `Left` | Left stick `X` (inverted, dead zone `0.15`) |
| `steer_right` | `D`, `Right` | Left stick `X` (dead zone `0.15`) |
| `handbrake` | `Space` | `South` |
| `brake` | `Shift` | `West` |
| `reset` | `R` | `North` |
| `interact` | `E` | `East` |
| `pause` | `Escape` | `Start` |
| `toggle_debug_ui` | `F1` | `Back` |
| `ui_accept` (menu) | `Enter` | `South` |
| `ui_cancel` (menu) | `Escape` | `East` |

`pause` and `ui_cancel` both use physical `Escape`, but in different contexts. When `menu` is
enabled its higher priority owns `Escape`, so `pause` does not fire; the standard context
consumption rule handles this without duplicate-binding exceptions.

The file is canonical, contains no secrets and is safe to edit by hand. Run
`:input-actions:test` after edits; the default-map test parses and builds it.

## 4. Loading and runtime remapping

```kotlin
val config = InputMapConfig.fromJson(Files.readString(Path.of("config", "input-map.json")))
val map = InputMap.fromConfig(config)
val input = InputActions(map)
```

`map.toConfig()` captures the current map in canonical form.

Remapping is copy-on-write; the receiver is never modified:

```kotlin
val rebound = map.rebind(
    action = ActionId("move_forward"),
    context = "gameplay",
    oldControl = InputControl.Key("W"),
    newControl = InputControl.Key("Z"),
)

val added = rebound.addBinding("gameplay", ActionId("move_forward"), InputControl.Key("I"))
val removed = added.removeBinding("gameplay", ActionId("move_forward"), InputControl.Key("I"))
val replaced = map.withBinding("gameplay", ActionId("interact"), ActionBinding(InputControl.Key("F")))
```

| API | Behavior |
|---|---|
| `addBinding(...)` | Adds a tuple; duplicate exact tuple fails with `DUPLICATE_BINDING` |
| `withBinding(...)` | Copy-on-write alias for adding an `ActionBinding` |
| `rebind(...)` | Replaces one `oldControl` with `newControl` in one action/context |
| `removeBinding(...)` | Removes every sensitivity variant of one control from one action/context |

`rebind` preserves the existing `scale`, `deadZone` and `invert` unless the corresponding nullable
argument is supplied. It rejects an action that has multiple bindings for `oldControl` because
"which sensitivity variant should move" is ambiguous, and it rejects a replacement that would
duplicate an existing tuple. Unknown actions/contexts and missing old bindings fail with
`UNKNOWN_ACTION`, `UNKNOWN_CONTEXT` and `INVALID_BINDING`.

## 5. User overrides and merge semantics

A user profile is sparse. Each override replaces the complete binding/chord/chord-spec set of one
action; actions not listed keep their defaults.

```json
{
  "format": "oncraft.input-profile",
  "version": 1,
  "overrides": [
    {
      "id": "move_forward",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "Z", "scale": 1.0, "deadZone": 0.0, "invert": false}
      ]
    }
  ]
}
```

```kotlin
val defaultConfig = InputMapConfig.fromJson(Files.readString(Path.of("config", "input-map.json")))
val profile = InputProfile.fromJson(Files.readString(Path.of("saves", "input-profile.json")))
val settings = InputSettings(defaultConfig, profile)
val input = InputActions(settings.map)

// After a remap:
val remapped = settings.rebind(
    action = ActionId("move_forward"),
    context = "gameplay",
    oldControl = InputControl.Key("W"),
    newControl = InputControl.Key("Z"),
)
store.save(remapped)
```

Merge rules:

- contexts and action ids come from the default document;
- an override must name an existing action (`UNKNOWN_ACTION` otherwise);
- duplicate overrides fail with `DUPLICATE_ACTION`;
- an override with an empty `bindings` array intentionally unbinds that action;
- profiles never add new actions or change context priorities/enablement;
- `FIXED` bindings of the default map survive an override of their action and are never
  auto-resolved away; an override binding that duplicates a retained fixed binding is
  filtered out instead of failing with `DUPLICATE_BINDING`;
- conflicts introduced by an override are resolved automatically, see below.

### Conflict resolution during merge

If a profile override claims a button control that the default map gives to another action in the
same context, `InputProfile.applyTo` resolves the clash:

- `REPLACE` (default) — the overridden action wins and the other action's bindings on the contested
  controls are dropped in that context; the merge loop recomputes conflicts after each removal, so
  chained clashes resolve in one call.
- `REJECT` — the merge fails with `InputErrorCode.CONFLICT`; pass a `ConflictResolver` to
  `applyTo(defaultConfig, resolver)`.

A conflict between two actions that are both overridden always fails with `CONFLICT`. Conflicts that
exist entirely within the default map (for example a hand-edited document) are left untouched;
inspect them with `InputMapConfig.findConflicts()`. Axis controls are exempt from conflict
detection because dual-rail setups (one stick axis driving several actions with opposite inversion)
are a supported pattern. Details: [INPUT-ACTIONS.md §10](INPUT-ACTIONS.md).

`InputProfile.diff(defaultConfig, currentConfig)` produces the minimal profile for the changed
actions. `InputSettings.withMap(map)` and `InputSettings.rebind(...)` use it automatically, so
persisting a remap writes only the actions the user changed. `InputSettings.reset()` drops all
overrides.

## 6. Persistence and versioning

```kotlin
val store = InputSettingsStore(Path.of("saves", "input-profile.json"))
val settings = store.load(defaultConfig)
```

`InputSettingsStore` is caller-pathed; it does not assume a global save directory.

| Situation | Result |
|---|---|
| File missing | `InputSettingsLoadStatus.MISSING`; default settings; no file is created |
| Valid profile | `LOADED`; merged settings and immutable map |
| Corrupt/outdated/unknown-action file | `INVALID`; default settings; original file left untouched |
| `save(settings)` | Validates the merged map, writes `<name>.tmp`, then `ATOMIC_MOVE + REPLACE_EXISTING` |

If the filesystem does not support `ATOMIC_MOVE` (FAT32/exFAT/network shares), the store falls back
to a normal `REPLACE_EXISTING` move. Failed writes delete the temporary file and rethrow the original
failure.

Both documents carry an explicit `format` and `version`. Unknown versions fail with
`UNSUPPORTED_VERSION`; there is no implicit migration beyond the documented read compatibility
(v1 input maps are read with default `slot`/`kind` values, v2 with an empty `chordSpecs` array, v3
without `physicalKey`/`ramp`; profiles v1 are read as v2 without `ramp`). A future schema bump must
add a migration and a new version rather than reinterpreting earlier fields.

## 7. Determinism

Configuration and persistence follow the same rules as the resolver:

- no wall clock, `Random`, hash iteration order, threads or platform APIs;
- canonical ordering before every write;
- the same logical map/profile produces identical JSON bytes on every JVM run;
- binding registration order comes from canonical JSON order, so equal-magnitude tie-breaks in
  `InputActions` are stable regardless of how the author ordered the file;
- `rebind`/`addBinding`/`removeBinding` rebuild an immutable map and produce stable output;
- profile `diff` compares canonical lists, not insertion order.

Tests compare repeated serialization, reordered input, repeated frame sequences and remapped output
byte-for-byte where relevant.

## 8. Adapter mapping

Adapters still translate platform events into `InputFrame` snapshots. This module adds no platform
input dependency.

| Source | Mapping sketch |
|---|---|
| winit (Rust native client) | `PhysicalKey`/`KeyCode` → canonical `Key` code; cursor button → `MouseButton`; gilrs 0.11 → `GamepadButton`/`GamepadAxis`/`GamepadStick`; normalize to `-1..1` |
| LWJGL/GLFW | `GLFW_KEY_*` → `Key`, `GLFW_MOUSE_BUTTON_*` → `MouseButton`, `GLFW_GAMEPAD_BUTTON_*`/`GLFW_GAMEPAD_AXIS_*` → gamepad controls; one `glfwGetGamepadState` per tick |
| Compose Desktop/editor | key/pointer/controller events → the same control names; one frame per game tick |
| `ui-web` | browser key/pointer state → bridge message → `InputFrame`; keep render/network contracts unchanged |

The native adapter resolves `key`, `gamepadButton`, `gamepadAxis` and
`gamepadStick` bindings with the same scale/dead-zone/invert rules as
`ActionBinding`. It polls gilrs once per frame, keeps a complete snapshot and
combines keyboard and gamepad contributions by largest absolute value (buttons
OR; ties keep file order). `mouseButton` entries remain parsed but inactive.
The full mapping, lifecycle and limitations are in
[INPUT-MAP-NATIVE.md](INPUT-MAP-NATIVE.md).

Adapters read the canonical control names from this configuration; they must
not invent aliases such as lower-casing key names. The native adapter accepts a
small documented alias set for hand-edited gamepad names but serializes the
canonical names. A native rebinding panel is a separate adapter/UI concern; it
should edit profiles through the same `InputSettings`/`InputSettingsStore` API
rather than maintaining a second key table.

## 9. Limits and non-goals

- No device polling, event queue, text/IME, clipboard, OS shortcuts, gesture/touch input or
  timestamped events. The resolver still consumes complete per-tick frames. The native Rust
  adapter is the exception: it polls gilrs and builds frames outside this module.
- No rumble, LED, battery, hot-plug or device-enumeration policy (the native adapter notices
  connect/disconnect only because gilrs reports it).
- No per-device controller slots or player assignment yet; bindings are player-agnostic.
- No context priority/enablement overrides in profiles.
- No new actions in profiles; they only change existing actions.
- Chords and chord specs are optional extensions, not part of the shared binding array schema;
  adapters that reject unknown fields can reject documents that use them.
- Not a GameSave section, replay format, render contract or network authority format.
- No platform input libraries, JNI, Compose or renderer dependency is added to `:input-actions`.

## 10. Verification

```bash
./gradlew :input-actions:test :input-actions:check
./gradlew checkLicense --no-parallel
```

Tests cover JSON round-trip and canonical ordering, byte-identical serialization, default-map
validation, duplicate/unknown/invalid schema failures, chord and chord-spec extension round-trips,
v1/v2/v3/v4 read compatibility, remap/add/remove and conflict behavior, immutable rebuilds, profile
merge/diff/versioning, missing/corrupt files, atomic save/reload and an `InputActions` integration
run across ticks.
