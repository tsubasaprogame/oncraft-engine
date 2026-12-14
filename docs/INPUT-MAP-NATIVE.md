# Native input map (schema v1-v4)

`oncraft-native` resolves player controls through a versioned action/binding
JSON instead of hardcoded key checks. The document is shared with the Kotlin
input layer; the native client implements both the keyboard and the gamepad
parts of it.

This page covers the Rust side only. The control model (`:input-actions`) is
described in [INPUT-ACTIONS.md](INPUT-ACTIONS.md); the shared configuration is
described in [INPUT-MAP.md](INPUT-MAP.md).

## Document

```json
{
  "format": "oncraft.input-map",
  "version": 4,
  "contexts": [
    {"id": "gameplay", "priority": 100, "enabledByDefault": true}
  ],
  "actions": [
    {
      "id": "move_forward",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "W"},
        {"context": "gameplay", "device": "gamepadStick", "name": "Left", "axis": "Y", "deadZone": 0.15, "invert": true}
      ]
    }
  ]
}
```

Rules enforced by `crates/native/src/input_map.rs`:

- `format` must be `oncraft.input-map` and `version` must be `1`, `2`, `3` or
  `4`; anything else is rejected and the embedded defaults stay active. Versions
  2 and 3 add optional `slot`/`kind` binding metadata and a `chordSpecs` array,
  version 4 adds `physicalKey` bindings and an optional `ramp`; the native parser
  ignores metadata it does not resolve and reads the shared core (contexts and
  action bindings).
- Context ids must be non-blank and unique; at least one context must be
  `enabledByDefault`. Contexts are stored sorted by id.
- Action ids must be non-blank and unique. Actions are stored sorted by id, so
  the inspector and diagnostics have a stable order.
- A binding must reference a declared context. `scale` must be finite and
  non-zero, `deadZone` finite and in `0.0..1.0`, and optional `ramp` finite and
  positive. The native vehicle resolver reads `ramp` but applies it only where a
  tick-based held duration is available; the authoritative implementation is
  `:input-actions`.
- `device` may be `key`, `physicalKey`, `mouseButton`, `gamepadButton`,
  `gamepadAxis` or `gamepadStick`. Keyboard, physical-key, mouse-button and
  gamepad bindings resolve into actions. A physical key uses a W3C
  `KeyboardEvent.code` value (`KeyW`, `Space`, …) and wins over a logical `key`
  binding for the same action in the same context. `mouseButton` names are
  `Left`, `Right`, `Middle`, `Back`, `Forward` (aliases `lmb`, `rmb`, `mmb`,
  `primary`, `secondary`, `x1`, `x2` are accepted); an unknown button produces a
  warning and stays inactive.
  Non-key bindings may name their control with `code`, `name` (button/axis) or
  `stick` + `axis` (stick); the shared file uses `name` for sticks. Those
  fields are preserved verbatim so a native rebind does not destroy another
  adapter's bindings.
- A recognized gamepad control is resolved. An unknown gamepad name produces a
  warning and stays inactive without rejecting the rest of the map.
- `code` for a key is canonicalized: `w` → `W`, `arrowup` → `Up`, `esc` →
  `Escape`, `spacebar` → `Space`. Unknown names are a validation error.
- Two identical binding tuples on one action are de-duplicated with a warning.
  Two bindings for the same control with different `scale` values are allowed
  and resolve by the largest absolute contribution.

Missing `scale`, `deadZone`, `invert`, `priority` and `enabledByDefault` fields
fall back to `1.0`, `0.0`, `false`, `100` and `true`.

## Gamepad controls

The adapter uses canonical names from the shared map. `gamepadButton` and
`gamepadAxis` store the control in `name` (or `code`); `gamepadStick` stores the
stick in `name`/`stick` plus `axis` `X` or `Y`.

| Device | Canonical names | Notes |
|---|---|---|
| `gamepadButton` | `South`, `East`, `West`, `North`, `LeftBumper`, `RightBumper`, `Back`, `Start`, `LeftStick`, `RightStick`, `DPadUp`, `DPadDown`, `DPadLeft`, `DPadRight` | `A`, `B`, `X`, `Y`, `LB`, `RB`, `L3`, `R3`, `Select`, `Dpad*` are accepted as hand-edited aliases |
| `gamepadAxis` | `LeftTrigger`, `RightTrigger` (also `LeftX`, `LeftY`, `RightX`, `RightY`) | analog values normalized to `0..1` or `-1..1` |
| `gamepadStick` | `Left`/`Right` + `X`/`Y` | maps to `LeftX`, `LeftY`, `RightX`, `RightY` |

### gilrs mapping

`gilrs` 0.11 exposes a unified Xbox-style layout. `crates/native/src/gamepad.rs`
maps:

| gilrs | Native input map |
|---|---|
| `Button::South/East/North/West` | `South/East/North/West` |
| `Button::LeftTrigger` (LB) | `LeftBumper` |
| `Button::RightTrigger` (RB) | `RightBumper` |
| `Button::Select` | `Back` |
| `Button::Start` | `Start` |
| `Button::LeftThumb` / `RightThumb` | `LeftStick` / `RightStick` |
| `Button::DPad*` | `DPad*` |
| `Axis::LeftStickX/Y` | `LeftX` / `LeftY` |
| `Axis::RightStickX/Y` | `RightX` / `RightY` |
| `Axis::LeftZ` / `RightZ` | `LeftTrigger` / `RightTrigger` |

`Button::LeftTrigger2`/`RightTrigger2` (digital trigger buttons), `C`, `Z` and
`Mode` stay unmapped because the canonical model uses the analog trigger axes.
gilrs normalizes stick Y so up is negative on the supported backends; the
shared map already inverts left-stick Y for forward movement.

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

The repository `config/input-map.json` adds the gamepad defaults documented in
[INPUT-MAP.md](INPUT-MAP.md): left stick throttle/steer, `LeftTrigger` forward,
`South` handbrake, `West` brake, `North` reset, `East` interact. This is what a
controller-enabled Godot port receives without extra work.

## Gamepad lifecycle

`GamepadAdapter` tries to initialize `gilrs` once. If the backend is
unavailable it logs one line and stays disabled; the client is keyboard-only
and nothing else changes. With a backend but no device it logs once and keeps
polling, so plugging a controller in later works without a restart.

Every frame the window:

1. drains pending gilrs events without blocking;
2. reads the first connected gamepad (gilrs connection order);
3. builds a complete `GamepadSnapshot` for all canonical buttons/axes;
4. hands it to `ActionResolver::on_gamepad`.

A snapshot is a full state, never a delta: missing buttons are released and
missing axes are zero. A disconnect therefore produces a neutral snapshot and
releases held actions; reconnecting starts from the current physical state.
Focus loss calls `clear_held()` for both keyboard and gamepad state.

## Resolution

`ActionResolver` keeps the set of held canonical keys plus the current gamepad
snapshot. Every key press/release or changed snapshot recomputes every action:

```text
button contribution = held ? (invert ? -scale : scale) : 0
axis raw            = clamp(gamepad axis, -1..1)
axis dead           = |raw| <= deadZone ? 0 : sign(raw) * (|raw| - deadZone) / (1 - deadZone)
axis contribution   = clamp((invert ? -dead : dead) * scale, -1..1)

value  = contribution with the largest absolute value (first binding wins on ties)
isDown = any contributing binding is active (buttons OR)
```

The keyboard and gamepad use the same contribution rules, so combining them is
order-independent: the largest absolute wins regardless of device, and equal
magnitudes keep the first binding in file order. Bindings from contexts with
`enabledByDefault = false` are ignored in this pass.
`wasPressed`/`wasReleased` are derived from the previous update, and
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

## Event routing

For `--race` and `--net-input`:

1. `F1` toggles the debug inspector first, as before. It is therefore reserved
   and cannot be rebound; there is no gamepad toggle.
2. An armed rebind capture consumes the next keyboard key press, updates the
   map, saves the file and never sends vehicle input. Capture is keyboard-only;
   a gamepad press cannot become a binding.
3. All other keyboard input and every frame's gamepad snapshot go to the input
   map. A mapped control updates action state and may send vehicle input; an
   unmapped control is ignored. Vehicle modes never fall through to space HUD
   actions.
4. Focus loss clears held keyboard and gamepad controls so nothing stays stuck.

`--presentation`, `--demo`, headless runs and the smoke test keep their old
behavior. Space HUD keys (`Space`, `A`, `1`:`9`, `Tab`, …) are still the
hardcoded layout in `input.rs`. `interact`, `ui_accept`, `ui_cancel` and `pause`
exist in the shared map but are not consumed by the vehicle intent or the HUD
in this pass.

## Mouse selection

The default map binds two mouse actions in the `gameplay` context:

- `select` — left button;
- `context_menu` — right button.

`--model-scene` and snapshot `--model` runs feed every mouse button transition
to the resolver. A press of `select` ray-picks the imported draw or named model
instance under the cursor. The selected object gets a screen-space marker and a
panel with mesh/material/clip information; `Close` in the panel or `Esc` clears
it. A click on the panel is consumed and never falls through to 3D picking.
Right-button drag orbits (yaw and pitch); middle-button drag pans; the wheel
remains raw zoom. `F` frames the selected draw and `Home` restores the initial
model-scene view. With a static draw selected, `←`/`→` nudge X, `↓`/`↑` nudge
Z and `PageDown`/`PageUp` nudge Y; `Shift` is ×10 and `Alt` is ×0.1. Digits
`1`/`2`/`3` switch translate/rotate/scale. Dragging a gizmo axis or ring with
the left mouse button moves, rotates or scales the draw (the default `select`
binding). `Ctrl+S` writes the version 2 scene-edit document with the base asset
SHA-256; `--export-scene` changes the target and `--ignore-scene-hash` opens a
stale edit with a warning. `--bake-scene` turns the edit into a standalone
cooked JSON/OCPK asset.

The panel is a versioned `oncraft.ui-document` v1 screen; see
[UI-DOCUMENT.md](UI-DOCUMENT.md) for the schema, `--ui-document` and the data
keys. Picking uses the last rendered camera, so the click and the image always
agree. Static draws are tested against their world AABBs; named instances use
the snapshot transform and the registered model bounds. Skinned characters use
the bind-pose AABB as a conservative approximation.

## Rebinding and saving

With `--debug-ui`, the **Input Map** panel lists every action, its current
bindings and the live state. It also shows whether a gamepad is connected, its
OS-reported name and the held buttons / non-zero axes. The panel opens without
a controller; without hardware it simply reports `not connected
(keyboard-only)`.

`Rebind` arms a capture; the next key press becomes the action's only keyboard
binding (gamepad and mouse bindings are preserved). `Cancel capture` disarms it,
and `Reload from disk` re-reads the file without losing the active map on a
parse error.

Saving writes `<path>.tmp` and renames it over the target. On Windows, where
renaming over an existing file can be refused, the client falls back to
copy + remove. The parent directory is created on demand, so a user-requested
`config/input-map.json` can be written even when `config/` did not exist. The
client never writes a file at startup.

The debug UI queues `BeginRebind`/`CancelRebind`/`Reload` intents; the window
applies them to the store. The panel itself never mutates the map, the bridge
or the simulation.

## Limitations

- One gamepad only: the first connected device in gilrs order. Multiple pads
  are not merged and there is no per-player assignment.
- Device names come from the OS/driver and differ between platforms.
- The unified layout is Xbox-style; exotic controllers or a missing SDL
  mapping may expose different physical buttons.
- No rumble, force feedback, LED or battery APIs.
- Rebind capture is keyboard-only; gamepad bindings are listed and resolved but
  cannot be edited from the panel yet. Edit the JSON for now.
- `F1` is reserved for the debug toggle. A `Back` gamepad binding resolves to
  `toggle_debug_ui` as an action, but does not toggle the inspector.
- Mouse **wheel** bindings are not part of the shared schema yet; the native
  window keeps raw wheel zoom. Mouse buttons are resolved and can be rebound.
  Rebind capture is still keyboard-only, so editing a mouse binding requires the
  JSON file.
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

Tests are hardware-free: synthetic `GamepadSnapshot`s cover button→action
resolution, stick/trigger dead zones, inversion and scale, keyboard+gamepad
precedence and OR semantics, disconnect neutral, one-shot reset and focus-loss
clearing. Mouse tests cover aliases, press/release edges, focus-loss release and
unknown-button warnings. Parser tests cover schema defaults, unknown
context/action, invalid keys, duplicate actions/bindings, stable action order,
gamepad names without ignored warnings, rebind capture and file round-trip,
invalid-file fallback, reload error handling and the CLI flag conflicts.
