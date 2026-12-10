# Native input map (schema v1)

`oncraft-native` resolves player controls through a versioned action/binding
JSON instead of hardcoded key checks. The document is shared with the Kotlin
input layer; the native client implements the keyboard part of it.

This page covers the Rust side only. The control model (`:input-actions`) is
described in [INPUT-ACTIONS.md](INPUT-ACTIONS.md).

## Document

```json
{
  "format": "oncraft.input-map",
  "version": 1,
  "contexts": [
    {"id": "gameplay", "priority": 100, "enabledByDefault": true}
  ],
  "actions": [
    {
      "id": "move_forward",
      "bindings": [
        {
          "context": "gameplay",
          "device": "key",
          "code": "W",
          "scale": 1.0,
          "deadZone": 0.0,
          "invert": false
        }
      ]
    }
  ]
}
```

Rules enforced by `crates/native/src/input_map.rs`:

- `format` must be `oncraft.input-map` and `version` must be `1`; anything
  else is rejected and the embedded defaults stay active.
- Context ids must be non-blank and unique; at least one context must be
  `enabledByDefault`. Contexts are stored sorted by id.
- Action ids must be non-blank and unique. Actions are stored sorted by id, so
  the inspector and diagnostics have a stable order.
- A binding must reference a declared context. `scale` must be finite and
  non-zero, `deadZone` finite and in `0.0..1.0`.
- `device` may be `key`, `mouseButton`, `gamepadButton`, `gamepadAxis` or
  `gamepadStick`. Only `key` is resolved in this pass; the rest are kept on
  save and reported once as ignored. Non-key bindings may name their control
  with `code`, `name` (button/axis) or `stick` + `axis` (stick); those fields
  are preserved verbatim so a native rebind does not destroy another adapter's
  bindings.
- `code` for a key is canonicalized: `w` → `W`, `arrowup` → `Up`, `esc` →
  `Escape`, `spacebar` → `Space`. Unknown names are a validation error.
- Two identical binding tuples on one action are de-duplicated with a warning.
  Two bindings for the same control with different `scale` values are allowed
  and resolve by the largest absolute contribution.

Missing `scale`, `deadZone`, `invert`, `priority` and `enabledByDefault` fields
fall back to `1.0`, `0.0`, `false`, `100` and `true`.

## Embedded defaults

When no file exists or the file is invalid, the client uses this map:

| Action | Keyboard |
|---|---|
| `move_forward` | `W`, `Up` |
| `move_backward` | `S`, `Down` |
| `steer_left` | `A`, `Left` |
| `steer_right` | `D`, `Right` |
| `handbrake` | `Space` |
| `brake` | `Shift` |
| `reset` | `R` |
| `interact` | `E` |
| `ui_accept` | `Enter` |
| `ui_cancel` | `Escape` |
| `toggle_debug_ui` | `F1` |

The embedded JSON is parsed by the same validator as a user file, so a broken
constant cannot bypass validation. A missing or invalid file logs one line and
never panics; an explicitly requested file that cannot be read is also shown as
an error in the inspector.

## Loading

```bat
oncraft-native.exe --window --race
oncraft-native.exe --window --race --input-map config\my-input-map.json
oncraft-native.exe --window --net-input --input-map config\my-input-map.json
```

- Without `--input-map`, the client reads `config/input-map.json` when that
  file exists in the working directory.
- `--input-map <FILE>` is window-only and rejected by the headless client,
  matching the existing rule that window flags are not silently ignored.
- The file is optional for `--demo`, `--race`, `--net-input` and smoke runs.
  No map file is required for `-SmokeTest`, which stays headless.

## Resolution

`ActionResolver` keeps the set of held canonical key names. Every key
press/release recomputes every action:

```text
contribution = held ? (invert ? -scale : scale) : 0
value        = contribution with the largest absolute value (first wins on ties)
isDown       = any contributing binding is held
```

Bindings from contexts with `enabledByDefault = false` are ignored in this
pass. `wasPressed`/`wasReleased` are derived from the previous update, and
`pressedTicks`/`releasedTicks` count consecutive updates. No clock, hash order
or thread is involved.

Vehicle intent:

```text
throttle  = clamp(move_forward - move_backward, -1..1)
steer     = clamp(steer_right - steer_left,       -1..1)
brake     = clamp(brake,                           0..1)
handbrake = handbrake.isDown
reset     = reset.wasPressed (one-shot, drained after a successful send)
```

`brake`, `handbrake` and `reset` are separate actions; the window sends
`SET_VEHICLE_INPUT` on a change, on a reset edge and on its 15 Hz heartbeat.
The bridge still clamps and applies the intent on its own tick; the native
client stores no simulation state.

## Event routing

For `--race` and `--net-input`:

1. `F1` toggles the debug inspector first, as before. It is therefore reserved
   and cannot be rebound.
2. An armed rebind capture consumes the next key press, updates the map, saves
   the file and never sends vehicle input.
3. All other keys go to the input map. A mapped key updates action state and
   may send vehicle input; an unmapped key is ignored, exactly like the old
   hardcoded race keys. Vehicle modes never fall through to space HUD actions.
4. Focus loss clears held controls so a key cannot stay stuck.

`--presentation`, `--demo`, headless runs and the smoke test keep their old
behavior. Space HUD keys (`Space`, `A`, `1`…`9`, `Tab`, …) are still the
hardcoded layout in `input.rs`. `interact`, `ui_accept` and `ui_cancel` exist in
the shared map but are not consumed by the vehicle intent or the HUD in this
pass.

## Rebinding and saving

With `--debug-ui`, the **Input Map** panel lists every action, its current
bindings and the live state. `Rebind` arms a capture; the next key press becomes
the action's only keyboard binding (mouse/gamepad bindings are preserved).
`Cancel capture` disarms it, and `Reload from disk` re-reads the file without
losing the active map on a parse error.

Saving writes `<path>.tmp` and renames it over the target. On Windows, where
renaming over an existing file can be refused, the client falls back to
copy + remove. The parent directory is created on demand, so a user-requested
`config/input-map.json` can be written even when `config/` did not exist. The
client never writes a file at startup.

The debug UI queues `BeginRebind`/`CancelRebind`/`Reload` intents; the window
applies them to the store. The panel itself never mutates the map, the bridge
or the simulation.

## Limitations

- Keyboard only. Mouse and gamepad entries parse, survive a save, and warn as
  ignored; no device polling exists yet.
- `F1` is reserved for the debug toggle and cannot be rebound. `ui_accept`,
  `ui_cancel` and `interact` are not yet consumed by the space/planet/facility
  HUD.
- Context priority is parsed and stored, but only `enabledByDefault` matters in
  this pass; there is no modal/menu context switching yet.
- The map is loaded from the process working directory. The native launcher
  runs from the repository root, so the default path is
  `<repo>/config/input-map.json`.
- A rebind replaces all keyboard bindings of the action with one binding; it
  does not edit `scale`, `invert` or `deadZone`.

## Verification

```bat
cd render-client-rs
cargo test -p oncraft-native
cargo fmt --check
cargo clippy -p oncraft-native --all-targets --no-deps -- -D warnings
```

Tests cover schema parsing, defaults, unknown context/action, invalid keys,
duplicate actions/bindings, stable action order, press/release → action state →
throttle/steer/brake/reset, F1 not reaching the vehicle intent, rebind capture
and file round-trip, invalid-file fallback, reload error handling and the CLI
flag conflicts.
