# Native debug UI (`--debug-ui`)

`oncraft-native` can open an optional egui inspector next to the renderer. It is
off by default; the normal `play-native.bat`, `-SmokeTest`, headless client,
`--presentation`, `--race` and `--net-input` paths are unchanged.

The inspector is presentation-only. It reads the snapshot, frame timings and
connection state that the window already owns, and it never calls the bridge,
the simulation or a render-command mutator.

## Enabling it

```bat
render-client-rs\target\release\oncraft-native.exe --window --debug-ui
render-client-rs\target\release\oncraft-native.exe --window --demo --debug-ui
render-client-rs\target\release\oncraft-native.exe --window --race --debug-ui
render-client-rs\target\release\oncraft-native.exe --window --net-input --debug-ui
```

| Flag | Meaning |
|---|---|
| `--debug-ui` | Open the inspector when the window starts. Requires `--window`. |
| `--hidden` | With `--demo`, no main window is shown; the inspector is skipped too. |
| `--connect-seconds N` | Still bounds the run, including the inspector. |

`--debug-ui` works with any snapshot source (space, race, net render,
destruction), because it only reads the decoded `SnapshotState` and the public
`BridgeSummary` fields. It is rejected in the headless client
(`--debug-ui` without `--window`), matching the existing rule that window-only
flags are not silently ignored.

## Hotkeys

| Input | Action |
|---|---|
| `F1` | Toggle the inspector from the main window, or hide it from the inspector. |
| `Esc` | Hide the inspector when the inspector has focus and egui did not consume the key. |
| `×` / `Clear overlay` | Hide the inspector and forget the opened file. |

`F1` is the only key the main window gives up. Space, `W`/`S`/`A`/`D`, mouse,
wheel and every HUD key still follow the normal layout.

## Panels

### Performance

- smoothed FPS and frame time, frame counter;
- CPU submit time, GPU frame time (encoder total, or the sum of pass times);
- backend, adapter, device type, surface size, renderer frame index;
- GPU timestamp availability;
- FXAA/TAA pixel counts, particle count, motion-vector pixel count;
- collapsible per-pass GPU timings when the adapter exposes timestamps.

Missing timestamps are shown as `n/a (no timestamps)`, not as a fake `0 ms`.

### Snapshot

- sequence, tick, system, phase, location, planet/facility;
- ship, body, generic entity and skinned-entity counts;
- camera mode (`ORBIT` is also shown as `ORBIT (legacy)` when the snapshot has
  no camera block);
- the same counters for a JSON file opened from disk, clearly separated from
  the live feed.

### Connection

- connected / reconnecting / demo (offline);
- host, port and render protocol (`json`, `binary`, `auto`);
- connection generation, received message count, last error.

### Controls

- `Open scene JSON…` uses a native file dialog (`rfd`);
- `Reload last file` re-reads the same path;
- `Clear overlay` hides the inspector and drops the inspected file;
- panel visibility checkboxes;
- watch status for the opened file.

## Event routing

The inspector has its own winit window. The main window keeps receiving its own
keyboard, mouse and wheel events exactly as before, except `F1`, which is
checked before the gameplay layout. The inspector's events are passed to
`egui-winit`; when egui reports the event as consumed, it stops there. There is
no code path that forwards inspector events to `SET_VEHICLE_INPUT` or to the
space HUD.

The inspector is created without taking focus, so opening it with `F1` does not
interrupt driving. Clicking the inspector moves OS focus to it; the main window
then receives no keys until focus returns. That is normal window focus, not the
debug UI stealing individual vehicle keys. Click the main window (or press `F1`
there) to continue driving.

## Hot reload

`Open scene JSON…` parses the first non-empty line with the regular
`oncraft_protocol::decode_server_line` path, so it accepts the same fixture
format as `--snapshot`/`--demo`.

`notify` watches the **parent directory** of the opened file, not the file
handle, so editors that write a temporary file and rename it still trigger a
reload. Events are forwarded to the UI thread over a channel and applied there
on the next frame. Read-only access events are ignored, which prevents the
reload itself from causing an endless loop.

Reloading only refreshes the inspector copy used by the Snapshot panel. It does
not replace the live session, send a command, or mutate the renderer. An invalid
JSON file leaves the previous inspected copy in place and shows the parse error.

`notify` is released under CC0-1.0 (public domain), not MIT/Apache-2.0 as
sometimes assumed; CC0 is more permissive. `egui`, `egui-wgpu`, `egui-winit` and
`rfd` are MIT/Apache-2.0.

## Render toggles

The inspector does not change FXAA, TAA, particles, CSM, vegetation or culling
at runtime. The public `oncraft-wgpu-renderer` API exposes counters and support
flags but no safe runtime setters, and this change deliberately does not alter
the renderer contract. The panel reports the values that were actually
rendered. Turning these features on remains a launch/build option.

## Window composition limitation

This work stayed inside `render-client-rs/crates/native`; the renderer sources
were not changed. `WgpuRenderer` owns its `wgpu::Device`, `Queue` and surface
privately and exposes no accessor, so an egui render pass cannot be appended to
the renderer's surface without changing that crate. The inspector therefore
runs in a second winit window with its own `egui-wgpu` surface and draws the
same live values. It is an inspector window, not an in-surface overlay.

If the renderer later grows a supported overlay hook, the state/formatting half
of this module can be reused unchanged; only `debug_ui/window.rs` needs to be
replaced with an in-surface pass.

## Other limitations

- The inspector creates a second wgpu instance/device. It needs a working
  adapter of its own and may choose a different adapter than the main renderer.
- `--debug-ui` with `--hidden` is accepted but creates no visible UI; this keeps
  automatic hidden-demo runs unchanged.
- The benchmark path is not debug-UI aware: do not combine `--debug-ui` with
  `--benchmark-seconds` when collecting comparable numbers.
- There is no built-in screenshot button. Use the OS capture tool.
- The native file dialog is modal for the process; the main render loop pauses
  while the dialog is open.
- The inspector is read-only: no entity selection, no scene editing, no
  simulation mutation.

## Screenshots

For a reproducible inspector screenshot, run the bundled demo and capture the
area with the OS tool:

```bat
render-client-rs\target\release\oncraft-native.exe --window --demo --debug-ui --connect-seconds 20
```

Then use `Win+Shift+S` (or the GPU vendor capture tool) to capture the inspector
and the scene. The frame/GPU values are live, so two runs on WARP and on a
hardware adapter will differ; record the backend/adapter line shown in the
Performance panel with any screenshot.

## Verification

```bat
cd render-client-rs
cargo test -p oncraft-native
cargo fmt --check
cargo clippy -p oncraft-native --all-targets --no-deps -- -D warnings
```

Unit tests cover CLI parsing (`--debug-ui` default/conflict/help), panel toggles,
frame-metric formatting, snapshot rows, connection labels, scene parsing,
reload counting and watch event matching. No test creates a GPU device or a
window.
