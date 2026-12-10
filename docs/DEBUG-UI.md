# Native debug UI (`--debug-ui`)

`oncraft-native` can show an optional egui inspector. It is off by default; the
normal `play-native.bat`, `-SmokeTest`, headless client, `--presentation`,
`--race` and `--net-input` paths are unchanged.

The inspector is presentation-only with respect to the game. It reads the
snapshot, frame timings and connection state that the window already owns, and
it never calls the bridge, the simulation or a render-command mutator. Its
Input Map panel is the one exception to "read-only": a user rebind edits the
input-map JSON, never simulation state. See
[INPUT-MAP-NATIVE.md](INPUT-MAP-NATIVE.md).

By default the inspector is **composited into the main wgpu window**: egui runs
on the main window's event loop and its draw commands are recorded into the
renderer's own frame through a narrow overlay hook, on the same device, queue
and swapchain. The older second-window presenter is kept as a fallback, not as
the default.

## Enabling it

```bat
render-client-rs\target\release\oncraft-native.exe --window --debug-ui
render-client-rs\target\release\oncraft-native.exe --window --demo --debug-ui
render-client-rs\target\release\oncraft-native.exe --window --race --debug-ui
render-client-rs\target\release\oncraft-native.exe --window --net-input --debug-ui
render-client-rs\target\release\oncraft-native.exe --window --race --debug-ui --input-map config\my-input-map.json
```

| Flag | Meaning |
|---|---|
| `--debug-ui` | Show the inline inspector when the window starts. Requires `--window`. |
| `--hidden` | With `--demo`, no main window is shown; the inspector is skipped too. |
| `--connect-seconds N` | Still bounds the run, including the inspector. |

`--debug-ui` works with any snapshot source (space, race, net render,
destruction), because it only reads the decoded `SnapshotState` and the public
`BridgeSummary` fields. It is rejected in the headless client
(`--debug-ui` without `--window`), matching the existing rule that window-only
flags are not silently ignored.

## Renderer overlay hook

The only renderer addition is one opt-in callback on `oncraft-wgpu-renderer`:

```rust
pub struct OverlayTarget<'a> {
    pub device: &'a wgpu::Device,
    pub queue: &'a wgpu::Queue,
    pub encoder: &'a mut wgpu::CommandEncoder,
    pub target: &'a wgpu::TextureView, // final LDR frame-color
    pub format: wgpu::TextureFormat,   // format of `target`
    pub width: u32,
    pub height: u32,
}

pub type OverlayCallback<'a> = &'a mut dyn FnMut(OverlayTarget<'_>);

impl WgpuRenderer {
    pub fn render_with_presentation_and_pbr_and_skinned_and_overlay(
        &mut self,
        /* the same arguments as render_with_presentation_and_pbr_and_skinned */
        overlay: Option<OverlayCallback<'_>>,
    ) -> Result<FrameTimings, RenderError>;
}
```

Contract:

- the callback runs **after** every scene pass and after the whole post chain
  (SSAO, bloom, tonemap, TAA, FXAA and the glyph HUD), and **before** the single
  `Queue::submit` of the frame;
- it receives only the device, queue, encoder, final colour target, its format
  and extent. There is no depth view, no swapchain, no history target and no
  mutable renderer state, so it cannot change what the frame already encoded;
- it may open its own render pass on `target` with `LoadOp::Load`
  (`Load`/`Store` keeps the tonemapped scene). It must not submit the encoder,
  present the surface, or bind a depth attachment;
- `None` reproduces the previous call exactly: no callback, no extra pass, no
  extra GPU resource, identical command buffer and pixels. This is covered by
  `crates/wgpu-renderer/tests/overlay_hook_noop.rs`, including a pixel compare
  between a frame without a hook and a frame with an empty overlay pass;
- `WgpuRenderer::target_format()` exposes the final target format so a caller
  can validate support before building a pipeline.

The native side keeps the egui painter (`egui-wgpu::Renderer`) private to
`debug_ui/inline.rs` and builds it lazily on the first callback from the
`device`/`format` the hook supplies. Nothing else in the renderer is exposed.

## Hotkeys

| Input | Action |
|---|---|
| `F1` | Toggle the inline inspector (or the fallback window) from the main window. |
| `Esc` | Hide the inspector when egui did not consume the key. |
| `×` / `Clear overlay` | Hide the inspector and forget the opened file. |

`F1` is the only key the main window gives up. Space, `W`/`S`/`A`/`D`, mouse,
wheel and every HUD key still follow the normal layout. Because `F1` is checked
before the input map, it is reserved and cannot be rebound. While a rebind
capture is armed, the next key press is consumed by the Input Map panel and
never reaches the vehicle path.

## Event routing

Inline mode uses the main window's event stream:

1. `F1` is checked first and toggles the inspector.
2. While a rebind capture is armed, the next key press is consumed by the
   Input Map panel: it updates and saves the map and is never forwarded.
3. While the inspector is visible, every other event is passed to
   `egui-winit`. When egui reports the event as consumed (pointer over a panel,
   text field focus, scroll inside the panel), it stops there and does not reach
   the vehicle/HUD path.
4. Unconsumed events continue exactly as before, so driving, camera orbit,
   wheel zoom and HUD clicks are unaffected when the pointer is outside the
   panel.
5. `Esc` is handled after egui, so it hides the inspector unless a widget
   consumed it.

There is no code path that forwards inspector events to `SET_VEHICLE_INPUT` or
to the space HUD. In fallback mode the inspector has its own window and its own
event stream; the old behaviour (F1 in the main window, focus follows the
clicked window) still applies.

## Inline overlay and fallback

Sequence per frame:

```text
about_to_wait          run watcher, request redraw
draw
  debug.prepare_inline  egui raw input -> run_ui -> tessellate (no GPU)
  renderer frame        scene -> post -> glyph HUD -> overlay hook -> submit
  overlay.paint         update textures/buffers, encode egui pass on frame-color
  present
```

* **Resize**: the overlay reads the renderer's current extent every frame and
  feeds `size_in_pixels` to `egui-wgpu`; the winit event still reaches
  `egui-winit` so pointer mapping stays correct.
* **Scale factor**: `pixels_per_point` is taken from the window and applied to
  the egui context before raw input is produced.
* **Minimized / zero size**: no frame is staged and no zero-width pass is
  encoded.
* **Device loss / surface reconfigure**: the renderer returns the existing
  recoverable errors (`is_surface_recoverable`, `Occluded`, `SurfaceTimeout`,
  `ZeroSize`), the window reconfigures the surface as before, and the next hook
  call paints normally. The egui painter is dropped on every successful
  surface reconfigure and rebuilt lazily from the new device/format, so it never
  keeps pipelines or textures from a lost attachment. A non-recoverable render
  error still terminates the window, exactly as without the inspector.
* **Fallback**: if the inline pass cannot be used — currently when the final
  target is not an 8-bit LDR format, or the egui/winit state cannot be created —
  `DebugUi::failed_inline` logs the reason once and the controller moves to
  `UiMode::FallbackWindow`. The next tick opens the existing second inspector
  window. The flag, panels, hot reload and hotkeys are unchanged in that mode.

The panes, widgets and data are shared by both presenters
(`debug_ui/window.rs` draws them), so a fallback run looks and behaves like an
inline run apart from the window it lives in.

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

### Input Map

- the active file path and whether it came from disk or the embedded defaults;
- gamepad connection status, the OS-reported device name and the held
  buttons / non-zero axes; without hardware the panel opens and reports
  `not connected (keyboard-only)`;
- one row per action in stable (sorted) order, with its current bindings;
- live `isDown`/value colouring for the action;
- `Rebind` arms a capture; the next key press becomes the action's keyboard
  binding, is saved to the loaded/default path and takes effect immediately;
- `Cancel capture` disarms the capture without touching the map;
- `Reload from disk` re-reads the file; a parse error is shown and the active
  map is kept;
- invalid-file and unknown-control warnings are shown without overwriting the
  active map. Recognized gamepad bindings are resolved, not reported as
  ignored; only mouse bindings and unknown names warn.

The panel never touches the session or the renderer. It queues
`BeginRebind`/`CancelRebind`/`Reload` intents; the window applies them to the
input-map store and performs the atomic save. Full schema, resolution rules and
defaults are in [INPUT-MAP-NATIVE.md](INPUT-MAP-NATIVE.md).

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
`rfd` are MIT/Apache-2.0. No new dependency was added for the inline pass.

## Render toggles

The inspector does not change FXAA, TAA, particles, CSM, vegetation or culling
at runtime. The public `oncraft-wgpu-renderer` API exposes counters and support
flags but no safe runtime setters, and this change deliberately does not alter
the render contract. The panel reports the values that were actually
rendered. Turning these features on remains a launch/build option.

## Limitations

- The inline overlay draws last, over the game HUD. It is a single overlay
  layer: it cannot sit between HUD elements, and panel transparency shows the
  tonemapped frame (no depth-aware composition).
- The overlay pass is not included in the per-pass GPU timings; its cost is
  visible in the total frame time only.
- The fallback window is still a separate `wgpu` instance/device and may pick a
  different adapter than the main renderer. It is only used after an inline
  failure.
- `--debug-ui` with `--hidden` is accepted but creates no visible UI; this keeps
  automatic hidden-demo runs unchanged.
- The benchmark path is not debug-UI aware: do not combine `--debug-ui` with
  `--benchmark-seconds` when collecting comparable numbers.
- The debug UI has no screenshot button. For a reproducible frame use the offscreen CLI (`--screenshot <FILE>`); use the OS capture tool only for the inspector itself.
- The native file dialog is modal for the process; the main render loop pauses
  while the dialog is open.
- The inspector does not edit scenes or simulation state. The Input Map panel
  can write the input-map JSON; that is configuration, not simulation.
- `F1` is reserved for the toggle and cannot be rebound through the panel.
  There is no gamepad debug toggle.
- Rebinding captures one key and replaces the action's keyboard bindings; it
  does not edit `scale`, `deadZone`, `invert` or gamepad entries. Gamepad
  bindings are shown and resolved but cannot be captured or changed here yet.
- Gamepad status is diagnostic only: it comes from the native window's gilrs
  poll and never writes the map.

## Screenshots

For a reproducible game frame (no window, no OS capture), render it offscreen:

```bat
render-client-rs\target\release\oncraft-native.exe --screenshot shot.png --backend vulkan --scene target/live-snapshot.json --camera-distance 220 --camera-yaw 2.6
```

The PNG is written by the renderer itself, so it always matches the frame the
GPU drew. For the inspector panel itself, run the bundled demo and capture the
main window with the OS tool:

```bat
render-client-rs\target\release\oncraft-native.exe --window --demo --debug-ui --connect-seconds 20
```

Then use `Win+Shift+S` (or the GPU vendor capture tool) to capture the window.
The frame/GPU values are live, so two runs on WARP and on a hardware adapter
will differ; record the backend/adapter line shown in the Performance panel with
any screenshot.

## Verification

```bat
cd render-client-rs
cargo test -p oncraft-wgpu-renderer -p oncraft-native
cargo fmt --check
cargo clippy -p oncraft-wgpu-renderer -p oncraft-native --all-targets --no-deps -- -D warnings
```

Unit tests cover CLI parsing (`--debug-ui`/`--input-map` defaults, conflicts and
help), panel toggles, frame-metric formatting, snapshot rows, connection labels,
scene parsing, reload counting, watch event matching, input-map commands, the
inline/fallback mode decision, and the LDR-format support check. The renderer
NOOP test `overlay_hook_noop.rs` proves the hook runs exactly once per frame
when set, never when `None`, can encode an empty `Load`/`Store` pass, and leaves
the frame pixels identical. No test creates a GPU device or a window.
