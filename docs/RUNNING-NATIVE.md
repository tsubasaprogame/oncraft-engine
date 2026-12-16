# Running the native (Rust/wgpu) client

`play-native.bat` is the one-command launcher for the real native client
(`render-client-rs`, package `oncraft-native`). It starts the Kotlin render
bridge, waits until the bridge accepts loopback connections, builds the client
in release mode when needed, opens a 1600×900 window and stops the bridge when
that window closes.

The existing LWJGL launcher (`play.bat` → `scripts/Start-OnCraft.ps1`) is
untouched and remains the reference implementation for that client.

```bat
play-native.bat
```

Logs are printed and written under `.run/logs/<yyyyMMdd-HHmmss>-<launcher pid>/`.

## Prerequisites

- Windows 10/11.
- JDK 17 or newer. The launcher uses `JAVA_HOME`, then `java.exe` from `PATH`,
  then scans `C:\Program Files\Eclipse Adoptium`, `C:\Program Files\Java`,
  `C:\Program Files\Microsoft` and `%LOCALAPPDATA%\Java`.
- Rust stable with `cargo` on `PATH` (or in `%USERPROFILE%\.cargo\bin`).
  The first run compiles wgpu/winit and can take several minutes.
- A GPU driver that exposes at least one of DX12, Vulkan or OpenGL through
  wgpu. No Vulkan SDK is required for a normal run.
- Optional: `content/assets/audio` for sound. When the directory is missing the
  window still starts with a null audio engine.

## What the launcher does

1. Creates the log directory and resolves the JDK and repository root.
2. Refuses to start if loopback port `4747` is already in use (exit code `2`).
3. Builds `:render-bridge:classes` first (hidden, logged) so the timed wait is
   not spent compiling, then starts `:render-bridge:run` hidden with
   `--no-daemon`.
4. Polls `127.0.0.1:4747` for up to 60 seconds. It fails with the bridge log
   tail if the bridge exits or the port does not open in time.
5. Rebuilds `oncraft-native` in release mode only when the executable is
   missing or older than the Rust sources / `Cargo.toml` / `Cargo.lock`.
6. Starts:

   ```text
   render-client-rs\target\release\oncraft-native.exe --window --width 1600 --height 900 --protocol auto --backend auto
   ```

   plus `--audio-dir content/assets/audio` when that directory exists.
7. Waits for the native window to exit, then stops the bridge process tree
   (and any process still holding the bridge port). Ctrl+C runs the same
   cleanup, so no bridge is left behind.

Useful switches:

| Switch | Meaning |
|---|---|
| `-SmokeTest` | Start the bridge, run the client headless with `--connect-seconds 4 --presentation`, assert a state for `system=sol`, print `SMOKE PASS`/`SMOKE FAIL`, stop the bridge, exit `0`/`1`. |
| `-BridgeOnly` | Start the bridge and wait; Ctrl+C stops it. |
| `-ClientOnly` | Do not start a bridge. Connect the client to an already running bridge. |
| `-Port <n>` | Use another loopback port (passed to both bridge and client). |
| `-Backend <auto\|dx12\|vulkan\|gl>` | Force the wgpu backend; default is `auto`. |
| `-Adapter <auto\|warp>` | Force the DX12 WARP software adapter. |
| `-NoVsync` | Disable vertical sync. |
| `-NoAudio` | Start the window with the null audio engine. |

Examples:

```bat
play-native.bat -Backend gl
play-native.bat -BridgeOnly
play-native.bat -ClientOnly -Backend vulkan
play-native.bat -SmokeTest
```

## Controls

The layout is implemented in `render-client-rs/crates/native/src/input.rs` and
mirrors the LWJGL client.

Space screen:

| Input | Action |
|---|---|
| `Space` | Start the turn while the world is in planning phase. |
| `A` | Arm every weapon slot. |
| `1`…`9` | Toggle one weapon slot on/off. |
| `Tab` | Cycle hostile ships. |
| `L` | Request landing on the nearest landable body; completes a pending landing. |
| `C` | Toggle the ship screen. |
| `X` | Clear weapon targets and the local selection. |
| `Esc` | Close market/ship screen, otherwise clear the local selection. |
| Left click | Select a ship; empty space sets an autopilot course there. With armed weapons, a hostile click starts combat or assigns the target. |
| Right click | Context menu on a ship, body or jump point; otherwise sets an autopilot course. |
| Right drag | Orbit the camera. |
| Mouse wheel | Zoom in/out. |

Planet and facility:

| Scene | Input | Action |
|---|---|---|
| Planet | `1`…`9` | Enter the listed facility. |
| Planet/facility | `T` | Take off. |
| Facility | `J` | Start the facility hub dialogue (when available). |
| Facility | `M` | Toggle the market. |
| Facility | `Tab` / `↓` / `→` | Next activity. |
| Facility | `↑` / `←` | Previous activity. |
| Facility | `Enter` | Accept or turn in the selected activity. |
| Facility | `1`…`9` | Pick the numbered activity choice. |
| Facility | `Esc` | Close market/ship screen, otherwise leave the facility. |
| Facility | `C` | Toggle the ship screen. |

Dialogue:

| Input | Action |
|---|---|
| `↑` / `↓` | Move the choice focus. |
| `Enter` / `1`…`9` | Choose an enabled answer. |
| `Esc` | Close the dialogue. |

HUD overlays (ship screen, market, activities, dialogue) are clickable; on the
ship screen a click selects the slot under the cursor. In the market
`Shift`+click buys five units instead of one. Every command is applied by
the Kotlin bridge on the next game-loop pass; the client never simulates game
rules locally.

## Vehicle input (`--race` / `--net-input`)

Vehicle modes resolve keys through the action/binding JSON instead of the
hardcoded space layout. Defaults:

| Action | Keyboard | Intent |
|---|---|---|
| `move_forward` | `W`, `Up` | throttle `+1` |
| `move_backward` | `S`, `Down` | throttle `-1` |
| `steer_left` | `A`, `Left` | steer `-1` |
| `steer_right` | `D`, `Right` | steer `+1` |
| `handbrake` | `Space` | handbrake on |
| `brake` | `Shift` | brake `1` |
| `reset` | `R` | one-shot reset edge |
| `interact` | `E` | parsed; not sent as vehicle input |
| `ui_accept` | `Enter` | parsed; not sent as vehicle input |
| `ui_cancel` | `Escape` | parsed; not sent as vehicle input |
| `toggle_debug_ui` | `F1` | debug toggle; reserved |

The client reads `config/input-map.json` when it exists, or an explicit
`--input-map <FILE>`. Missing or invalid files fall back to the embedded map
with one log line, so `--race`, `--net-input`, `--demo` and smoke runs do not
require a file. Opposite actions cancel (`W` + `S` → throttle `0`), the values
are clamped and finite, and only an explicit reset adds `reset: true` to
`SET_VEHICLE_INPUT`.

Rebind from the debug inspector (F1 → Input Map panel), or edit the JSON and
press `Reload from disk`. The full schema, resolution rules and limitations are
in [INPUT-MAP-NATIVE.md](INPUT-MAP-NATIVE.md).

## FPS input (`--fps`)

`--fps` is a window-only mode for the `:fps-demo` arena. It locks the cursor,
reads raw mouse motion and sends `SET_FPS_INPUT` at 15 Hz plus immediately on a
key/button change:

| Action | Input |
|---|---|
| move | `W`/`A`/`S`/`D` |
| look | mouse motion (raw counts; the server applies sensitivity) |
| jump | `Space` |
| sprint | `Shift` |
| crouch | `Ctrl` |
| fire | left mouse button (held) |
| reload | `F` |
| reset | `R` |

`--fps` conflicts with `--race`, `--net-input`, `--demo` and `--snapshot`; it
requires `--window`. The server owns movement, look sensitivity and the fixed
60 Hz tick; the client only sends intent. The first-person camera comes from
the snapshot (`FIRST_PERSON`, `eyePosition`, `yaw`, `pitch`), and the viewmodel
is a client-local PBR placeholder. See [FPS.md](FPS.md).

## RPG input (`--rpg`)

`--rpg` is a window-only mode for the original `:rpg-demo` slice. It locks the
cursor, reads raw mouse motion, sends `SET_RPG_INPUT` (WASD, mouse look, Space
jump, Shift sprint, LMB sword, RMB/Q spell, E interact, R reset), shows only the
additive `rpgHud` overlay, defaults to the Atmosphere sky and draws an original
client-local sword/focus viewmodel. It conflicts with `--race`, `--fps`,
`--net-input`, `--demo`, `--snapshot` and bridge-free model modes. See
[RPG.md](RPG.md).

## Debug inspector

The launcher does not pass debug switches, but the built executable can be run
directly against an already running bridge (or with the embedded demo):

```bat
render-client-rs\target\release\oncraft-native.exe --window --debug-ui
render-client-rs\target\release\oncraft-native.exe --window --demo --debug-ui
render-client-rs\target\release\oncraft-native.exe --window --race --debug-ui --input-map config\my-input-map.json
```

`--debug-ui` requires `--window`; it is rejected by the headless smoke path.
The inspector opens in its own window, shows live frame/snapshot/connection
values, opens a snapshot JSON with `rfd`, and hot-reloads it through `notify`.
Its Input Map panel lists actions and bindings, captures a rebind from the next
key press, saves the JSON atomically and reloads it from disk without losing
the active map on a parse error. `F1` toggles it. It is presentation-only for
the simulation and never changes vehicle input except through the input-map
file. See [DEBUG-UI.md](DEBUG-UI.md) for the panels and event routing and
[INPUT-MAP-NATIVE.md](INPUT-MAP-NATIVE.md) for the schema.

## Imported model scenes (`--model-scene`)

An imported glTF/GLB scene can replace the bridge entirely, like `--demo`:

```bat
render-client-rs\target\release\oncraft-native.exe --window ^
  --model-scene render-client-rs\fixtures\model-scene\scene.json ^
  --model-camera orbit --no-audio

render-client-rs\target\release\oncraft-native.exe --window ^
  --model-scene render-client-rs\fixtures\model-scene\skinned-hero.glb ^
  --model-clip wave --no-audio
```

- `--model-scene <FILE>` accepts the `ImportedScene` JSON from
  `oncraft-gltf-import --out`, an OCPK pack from `--ocpk`, or a raw `.gltf`/`.glb`
  imported in memory. Texture blobs resolve next to the JSON or inside the pack.
- Without `--window` the same flag validates the scene headlessly and prints
  node/mesh/draw/triangle/texture/animation counts; add `--presentation` for
  per-draw and per-material rows. This path never opens a GPU device.
- `--model-camera orbit` (default) or `front` selects the initial framing.
  `--camera-yaw` / `--camera-distance` still override it. The model-scene camera
  fits the scene bounds and is not limited by the live space camera's 10–250
  distance range, so millimetre CAD parts and large scenes both frame correctly.
- `--model-clip <name|N|none>` selects the startup clip. In the window `[`/`]`
  switch clips with a short 0.18 s crossfade, Space pauses and R restarts.
- `--attach <bone>=<file>` attaches a model to a named skeleton node; repeatable.
  `--material-overrides <file>` patches full material parameters, alpha modes
  and sidedness on `--model-scene` and named `--model`/attachment assets (scope
  entries with `modelId`, including skinned materials).
- glTF `OPAQUE`/`MASK`/`BLEND` are supported on static and skinned draws;
  `KHR_materials_transmission` is approximated with alpha blending (no
  refraction pass).
- `--hidden --connect-seconds <N>` renders one frame synchronously and exits;
  useful for automated GPU smoke runs. Hidden windows are not guaranteed to
  receive compositor redraws on every host, so the synchronous frame is
  deliberate.
- `--model-scene` conflicts with `--demo`, `--race`, `--net-input` and `--fps`.

The runtime draws static geometry, full PBR materials (base colour,
metallic-roughness, normal, occlusion and emissive textures, `normalScale`,
`occlusionStrength` and `doubleSided`), glTF alpha modes and GPU-skinned clips
with one directional light; opaque/masked skinned draws also cast into the shared
CSM. LOD switching and the wider glTF material graph (clearcoat, sheen,
transmission texture, refraction) remain future work. See
[MODEL-SCENE-RUNTIME.md](MODEL-SCENE-RUNTIME.md).

## Native distribution (dist.ps1)

From the repo root, `.\dist.bat` (or `pwsh -NoProfile -File .\dist.ps1`) builds
the release `oncraft-native.exe` and stages a self-contained folder:

- copies the exe with `content/assets/audio/`, `config/input-map.json`,
  `render-client-rs/fixtures` (as `examples/`), and
  `LICENSE`/`NOTICE`/`docs/THIRD-PARTY.md`/`docs/ASSET-LICENSES.md` (as
  `licenses/`);
- writes `dist/run.bat` and `dist/README.md` from `packaging/README.template.md`.

Flags: `-OutDir <dir>` (default `dist`), `-SkipBuild`, `-Profile <name>`
(default `release`), `-DryRun` (prints the plan, changes nothing). A missing
expected path fails with `missing: <path>`. `dist/` is gitignored.

## Logs

```
.run/logs/<stamp>-<pid>/
  bridge-build.out.log   :render-bridge:classes output
  bridge-build.err.log   :render-bridge:classes stderr
  bridge.out.log         bridge runtime stdout (systems, snapshot publishing)
  bridge.err.log         bridge runtime stderr (startup failures, stack traces)
  build.out.log          cargo build stdout
  build.err.log          cargo build stderr
  client.out.log         native client stdout (connect/reconnect messages)
  client.err.log         native client stderr (GPU/adapter/audio diagnostics)
  smoke.out.log          smoke-test stdout (render summaries)
  smoke.err.log          smoke-test stderr
```

The launcher prints the log directory at startup and after a failure, and shows
the tail of the relevant log before reporting an error.

## Smoke test

```bat
play-native.bat -SmokeTest
```

The smoke run uses the same bridge and headless client code as a normal session:

1. The bridge is started for `system=sol`.
2. `oncraft-native.exe --connect-seconds 4 --presentation --port 4747` runs
   without a window and prints render summaries.
3. The launcher asserts that at least one `state:`/`final:` line contains
   `system=sol`.
4. `SMOKE PASS` and exit code `0` mean the bridge delivered a real render state.
   Any build, connection or assertion failure prints `SMOKE FAIL` and exits `1`.
5. The bridge is always stopped afterwards.

The smoke test does not open a GPU device, so it validates the protocol and
bridge wiring but not the window, renderer or audio. Run the normal launcher for
that.

## Troubleshooting

**Port already occupied** — the launcher exits with code `2` before starting
anything. Close the previous bridge/client or start on another port
(`play-native.bat -Port 4748`). Check with
`Get-NetTCPConnection -LocalPort 4747 -State Listen`.

**Java 17+ not found / wrong JDK** — set `JAVA_HOME` to a JDK 17+ installation,
or install one under a scanned location. The launcher prints the JDK it chose
(`Using JDK: ...`). `java -version` must report 17 or newer.

**Bridge did not open the port within 60 seconds** — read
`bridge.err.log` and `bridge-build.err.log`. The bridge classes are built before
the timed wait, so a timeout usually means a startup exception (missing content,
port conflict, bad `-Doncraft.*` property), not compilation.

**The window crashes or falls back to a software adapter** — `--backend auto`
may pick DX12 on machines where the DX12 driver is unstable. Force OpenGL with
`play-native.bat -Backend gl`, or Vulkan with `-Backend vulkan`. For DX12
without a hardware adapter use `-Backend dx12 -Adapter warp`. The chosen adapter
and any surface error appear in `client.err.log`.

**No audio** — the client starts with a null audio engine when
`content/assets/audio` is absent or the device cannot be opened; this is not a
startup failure. The reason is recorded in `client.err.log`. Pass `-NoAudio` to
skip device probing, or verify that the audio files exist.

**Ctrl+C / closing the window leaves processes** — Ctrl+C stops the children
through the launcher's `finally` block and runs `taskkill /T /F` on the bridge
tree, then kills the captured JVM listener if it survived. Closing the launcher
console window with the window manager is an OS-level termination and may skip
that cleanup; if a bridge from an older launcher is still running, stop it
explicitly:

```powershell
Get-NetTCPConnection -LocalPort 4747 -State Listen |
    ForEach-Object { Stop-Process -Id $_.OwningProcess -Force }
```

## Limitations

- One local player; the TCP bridge is not a multiplayer implementation.
- There is no main menu or save/load picker: the session starts in the galaxy's
  default system (`sol`) with the default player state.
- The launcher only automates process wiring; it does not automate gameplay.
- The native client is still a renderer/HUD client, not a full game shell. Race
  mode is a separate vertical slice launched with `play-race.bat`; see
  [docs/RUNNING-RACE.md](RUNNING-RACE.md). Menus and save loading belong to the
  next step, not to this launcher.
- The debug inspector is an opt-in second window; the launcher does not expose a
  switch for it. Start `oncraft-native.exe` directly to use it.
- Vehicle input uses the shared input map: keyboard and gamepad bindings are
  resolved, while mouse bindings are parsed, preserved on save and ignored with
  a warning. Without a gamepad backend or device the client stays
  keyboard-only. See [INPUT-MAP-NATIVE.md](INPUT-MAP-NATIVE.md).
