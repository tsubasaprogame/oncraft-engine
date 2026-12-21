# Imported model-scene runtime

The native wgpu client can now display a real imported glTF/GLB scene, not only
procedural `BOX`/`SPHERE`/`CAPSULE` entities. The cook-time importer already
produces the versioned `ImportedScene` JSON (`oncraft-render-import`); this
document covers the runtime half added on top of it.

- Renderer module: `render-client-rs/crates/wgpu-renderer/src/model_scene.rs`
- Shader: `render-client-rs/crates/wgpu-renderer/src/shaders/model_scene.wgsl`
- Shadow caster: `render-client-rs/crates/wgpu-renderer/src/shaders/shadow_model_scene.wgsl`
- Loader: `render-client-rs/crates/native/src/model_scene.rs`
- Animation: `render-client-rs/crates/native/src/model_animation.rs`
- Material overrides: `render-client-rs/crates/native/src/material_overrides.rs`
- Editor save format: `render-client-rs/crates/native/src/scene_edit.rs`
- Standalone bake: `render-client-rs/crates/native/src/bake.rs`
- CLI: `oncraft-native --model-scene <JSON|OCPK|glTF|GLB>`
- Fixture: `render-client-rs/fixtures/model-scene/scene.json` + RGBA8 blob; `skinned-hero.glb` + cooked `skinned-hero.json` (two-joint `wave` clip); `multi-clip-hero.glb` (three clips: `wave`, `jump`, `spin`) with `animation-demo.materials.json`
- Tests: `cargo test -p oncraft-native -p oncraft-wgpu-renderer`

## 1. Pipeline

```text
glTF/GLB
  ├─ (preview) imported in memory by the native loader
  └─ oncraft-gltf-import --out scene.json / --ocpk scene.ocpk
       └─ ImportedScene v1 (format=oncraft.gltf, version=1)
            └─ native loader: node TRS hierarchy → world matrices,
               base primitive 0 → ModelMesh, material factors and texture
               slots → ModelMaterial, RGBA8 texture blobs → ModelTexture,
               skins/clips → ModelAnimation (GPU skinning path)
                 └─ WgpuRenderer::set_model_scene(ModelScene)
                      ├─ validate on CPU (indices, finite values, size limits)
                      ├─ upload vertex/index buffers, RGBA8 + mip chain,
                      │  texture bind groups and one instance block per draw
                      └─ draw every frame inside the existing PBR graph node,
                         sharing the main colour target and depth buffer
```

`--model-scene` accepts cooked JSON, an OCPK pack, a raw `.gltf`/`.glb`, or a
versioned `oncraft.scene-edit` JSON. Raw glTF is imported in memory with the
same deterministic importer the cook CLI uses, so a friend's asset can be opened
without a cook step:

```bat
oncraft-native.exe --window --model-scene export\hero.glb --no-audio
oncraft-native.exe --window --model-scene render-client-rs\fixtures\model-scene\skinned-hero.glb ^
  --model-clip wave --no-audio
```

Cooking to OCPK remains the recommended shipping path: in-memory import decodes
all buffers and textures on every launch, and the runtime uploads RGBA8 blobs
only — a scene containing KTX2 textures must be cooked with
`--texture-format rgba8` first.

`set_model_scene` is a one-shot upload. Per frame only the camera/light uniform
is refreshed; no vertex, index or texture upload happens per frame. Clearing the
scene (`set_model_scene(None)`) drops the GPU resources and restores the legacy
frame path exactly.

## 2. Dynamic model instances (`--model`)

Gameplay code can publish many instances of imported models per tick through the
additive `RenderSnapshot.modelInstances` channel:

```json
{
  "modelInstances": [
    {
      "id": "frigate-1",
      "modelId": "frigate",
      "position": {"x": 16003.0, "y": 1.0, "z": -7.0},
      "rotation": {"x": 0.0, "y": 0.35, "z": 0.0},
      "scale": {"x": 1.0, "y": 1.0, "z": 1.0},
      "tint": {"r": 0.8, "g": 0.5, "b": 0.3, "a": 1.0},
      "emissive": {"r": 0.1, "g": 0.0, "b": 0.0, "a": 1.0},
      "layer": "ships"
    }
  ]
}
```

- `position` is world metres (`Double`, f64, Y up). The client subtracts
  `renderOrigin` in f64 and pre-translates the matrix by the shared camera eye,
  exactly like `RenderEntity`/`PbrDraw`; only the small relative value becomes
  `f32`.
- `rotation` uses the same Euler YXZ convention as `RenderEntity`:
  `rotation.y` (yaw), then `rotation.x` (pitch), then `rotation.z` (roll), in
  radians.
- `scale` multiplies the model's local size. The registered model's node
  hierarchy is composed first (`instanceTransform * nodeWorld`).
- `tint` is sRGB and multiplies the material base colour (converted to linear).
  `emissive` is added to the material emissive. `layer` is an opaque gameplay
  tag and is not interpreted by the renderer.
- The channel is additive schema v1: an empty list is not serialized, so old
  snapshots and frames are byte-identical. Binary schema v2 carries the same
  channel as `RenderModelInstance` field `103`.

Register assets on the CLI; the flag is repeatable:

```bat
oncraft-native.exe --window --demo ^
  --scene render-client-rs\fixtures\model-instances-snapshot-v1.json ^
  --model ship=render-client-rs\fixtures\model-scene\scene.json ^
  --model station=render-client-rs\fixtures\model-scene\scene.json ^
  --no-audio
```

`--model <id>=<path>` accepts the same containers: cooked JSON, OCPK, or a raw
`.gltf`/`.glb` imported in memory. Ids are 1–64 portable ASCII characters (`A-Z`,
`a-z`, `0-9`, `_`, `-`, `.`, `:`), must be unique, and are the values snapshots
put in `modelId`. Duplicate ids, an empty id/path and a malformed value are
rejected before any GPU work.

Loading, validation and GPU upload happen once per id when the surface renderer
is created (`WgpuRenderer::register_model_asset`). Every instance reuses the
cached meshes, textures and bind groups; the per-tick path rewrites only the
instance buffer (`WgpuRenderer::set_model_instances`). Clearing the frame with
`None` removes dynamic draws but keeps the registered assets.

### Animated named models

A registered model with skins and clips is animated in the game scene, not just
in the `--model-scene` preview:

- Skinned nodes are removed from the static asset registration; their geometry
  is drawn through `SkinnedFrame` instead, so the bind pose never double-draws
  behind the animation.
- Every snapshot instance of that model gets its own model matrix and tint.
  Instances without per-instance animation fields share the model's clip clock;
  an instance may instead carry its own `clip`/`clipTime` and crossfade fields
  (see below). All instances of one model still share one `SkinnedFrame` with
  one mesh list, so a crowd does not clone mesh buffers per instance.
- `[` / `]` switch the clip for every animated named model at once. Space and R
  stay bound to the live game scene; only `--model-scene` claims them for
  pause/restart.
- Non-skinned instances keep the original static `modelInstances` path; the two
  families share the frame graph and depth buffer.

Clip switches (`[` / `]` keys and UI-document `next`/`previous` actions) do a
crossfade of `CLIP_FADE_SECONDS` = 0.18 s instead of an instant cut. During the
crossfade node translation/scale are lerped and rotation is slerped in local
space before the hierarchy is composed, so joint palettes are never interpolated
linearly; time of the incoming clip starts at 0. The playback clock/weights live
in `client-core::animation::AnimationPlayer` (GPU-free), while
`native::model_animation::AnimationPlayback` adds pause/speed/looping and builds
`SkinnedFrame`s. Attachments follow the blended pose too.

Per-instance animation is additive on `RenderModelInstance` (JSON v1 and binary
v2): `clip` (name, 0-based index, or `none`/`bind-pose`), `clipTime` in seconds,
and optional `nextClip`/`nextClipTime`/`blendWeight` for a custom crossfade.
When `clip` is absent the shared playback (or model state machine) sample is
used. Unknown clips, non-finite times and out-of-range weights are logged and
that instance is skipped without failing its siblings. Draw ids for instances
with an `id` are stable (`<id>:<draw-id>`). Bone palettes are cached per model in
a bounded deterministic cache keyed by millisecond-quantized clip times (64
entries); the cached pose is evaluated at the quantized sample, so results do
not depend on insertion order. Attachment matrices use the same quantized
sample so props align with the rendered skin.

Instances can also carry `attachments` (`RenderBoneAttachment { bone, modelId,
position, rotation, scale, clip?, clipTime?, nextClip?, nextClipTime?,
blendWeight? }`). The child model is placed at `parentWorld * boneWorld *
localOffset` and may sample its own clip fields; it must be a registered
skinned model with a playback. Unknown models/bones, non-skinned children and
non-finite offsets are logged and skipped. The `--attach` scene flag remains
covered below.

Model state machines can be started from `--model-state-machine <FILE>` for
`--model-scene`, or repeatably as `--model-state-machine <ID>=<FILE>` for named
`--model` assets. The document is the v1 animation state-machine JSON (see
[ANIMATION.md](ANIMATION.md)); clip names are resolved against the target and
parameter defaults/state selection drive the shared sample. As with clips, a
bad target, schema or missing clip is a startup error. State-machine samples
are already wrapped/clamped, so they are skinned with `looping = false`; an
explicit per-instance `clip` keeps the playback's looping flag.

```bat
oncraft-native.exe --window --model-scene render-client-rs\fixtures\model-scene\multi-clip-hero.glb ^
  --model-state-machine render-client-rs\fixtures\model-scene\multi-clip.state-machine.json --no-audio
```

Startup clip selection uses the same selector in both modes (clip name, 0-based
index, or `none` for the bind pose):

```bat
:: Preview one scene on frame 2 of `Walk`.
oncraft-native.exe --window --model-scene export\hero.glb --model-clip Walk

:: Start every `hero` instance on the bind pose for a T-pose comparison.
oncraft-native.exe --window --demo --scene scene.json ^
  --model hero=export\hero.glb --model-clip hero=none --no-audio
```

A bad target or clip name is a startup error with the available clip list; it
never silently falls back to clip 0.

The renderer groups instances by `modelId` (`BTreeMap` order) and then by the
model's own draw order. All instances of one registered model draw are emitted
as one multi-instance `draw_indexed` with a contiguous instance range; two
instances of `ship` plus one of `station` become the registered draw calls of
both models, not one call per instance. The native window reports:

```text
model-instances: registered=2 instances=3 draws=4 instance_draws=6 triangles=... skipped_unknown=0 skipped=0
```

`draws` is the number of encoded draw calls, `instance_draws` is draw ×
instance. An unknown `modelId` is skipped with one log line per id and the rest
of the frame keeps rendering. Non-finite transforms are skipped per instance.
The GPU instance buffer is capped at 65,536 instances per frame.

`--model` and `--model-scene` are mutually exclusive on the CLI: the static flag
renders one bridge-free scene with its own framed camera, while `--model`
registers assets for a snapshot-driven scene. `--attach` is the supported way to
put dynamic models next to a bridge-free scene; the renderer applies the same
scene translation to attachments and static imported geometry. Mixing an
arbitrary snapshot scene with `--model-scene` remains unsupported.

The committed fixture is
`render-client-rs/fixtures/model-instances-snapshot-v1.json` (two `ship`
instances and one `station` instance) and runs against the existing
`fixtures/model-scene/scene.json` asset. Native tests cover JSON/OCPK loading,
duplicate ids, unknown ids, non-finite transforms and the headless diagnostics;
`hidden_window_smoke_renders_model_instances` is the opt-in GPU smoke.

## 3. What is drawn

| Input | Runtime behaviour |
|---|---|
| Node hierarchy | TRS (`translation`, `rotation` quaternion, `scale`) composed as `parent_world * local`; cycles and missing parents fail with a clear error |
| Meshes/primitives | Base geometry only (`geometry`), one draw per `node × primitive`; shared meshes are uploaded once |
| Materials | Base-colour/metallic/roughness/emissive factors, `emissiveStrength`, glTF alpha mode (opaque/mask/blend) with cutoff, a `KHR_materials_transmission` alpha approximation, `doubleSided`, `ONCRAFT_materials_foliage` (`foliage`), `normalScale` and `occlusionStrength` |
| Textures | All five glTF PBR slots (baseColor, metallicRoughness, normal, occlusion, emissive); RGBA8 blobs only, content-addressed; per-material bind group with 5 textures + 5 samplers; CPU box-filter mip chain; base-colour/emissive upload as sRGB (`Rgba8UnormSrgb`), normal/metallic-roughness/occlusion as linear (`Rgba8Unorm`); a texture referenced by both an sRGB and a linear slot uploads linear |
| Samplers | Wrap modes (repeat/clamp/mirror) and nearest/linear filters mapped to wgpu |
| Faces | Pipeline back-face culling is disabled because imported assets disagree about winding; single-sided materials discard back faces in the shader and double-sided materials flip the normal on back faces (see Shading) |
| Skins/clips | glTF skins become `SkinnedFrame`; the palette is evaluated on the CPU per frame, clips switch with `[`/`]` (0.18 s crossfade) |
| Bone attachments | `--attach <bone>=<file>` places a registered model at the posed node matrix; the renderer applies the camera's scene translation |
| Depth | Shared frame depth buffer; opaque/mask draws write depth, blend draws depth-test without writing and are sorted far-to-near |
| Camera | Main renderer camera (`view_proj`), including the floating-origin/custom-frame path |
| Lighting | One directional light (same `DirectionalLight` as the PBR frame when present) with a simple metallic/roughness response |

The scene is drawn immediately after the existing PBR node inside the PBR
render pass. This keeps the frame graph unchanged and gives imported geometry the
same colour target, depth buffer, HDR/FXAA/TAA selection and camera as the rest
of the frame.

### Shading

The model-scene shader is a directional-lit metallic/roughness approximation of
the glTF material graph, extended with all five PBR texture slots:

- Normal mapping builds a derivative-based cotangent frame (`dpdx`/`dpdy`) in the
  fragment stage, so the shared vertex layout carries no tangent attribute.
  `normalScale` scales the XY components of the tangent-space normal before the
  frame transform.
- The metallic-roughness texture multiplies the factor roughness (G) and
  metallic (B).
- The occlusion texture darkens ambient light via `occlusionStrength`, clamped to
  `0..1`.
- The emissive texture multiplies the emissive factor × `emissiveStrength`.
- Single-sided materials discard back faces; double-sided materials disable
  back-face discard and flip the normal on back faces.
- Foliage materials (`foliage: true`, from `ONCRAFT_materials_foliage`) are
  double-sided but keep the same normal on both faces and use wrapped diffuse
  (`abs(N·L)`) instead of flipping the normal on back faces; this applies to
  static and skinned draws and their shadow casters.
- `opaque`/`mask` fragments write alpha `1.0`; `blend` uses source-over blending.
- Empty texture slots fall back to white (sRGB/linear) and a flat normal
  `[128, 128, 255, 255]`.

## 4. CLI and native window

Headless inspection (no bridge, no GPU device):

```bat
render-client-rs\target\release\oncraft-native.exe ^
  --model-scene render-client-rs\fixtures\model-scene\scene.json --presentation
```

```text
model-scene: path=... source=json nodes=2 mesh_nodes=2 meshes=1 primitives=1
             materials=1 textures=1 draws=2 vertices=24 triangles=24
             texture_bytes=16 skins=0 animations=0 skinned_nodes=0
             animated_draws=0 animated_vertices=0 animated_triangles=0 clips=0
  bounds min=(-1.00, -1.00, -1.00) max=(2.85, 1.00, 1.00) radius=2.39
  draw 0: ...
```

The same flags exit `0` after validation and print mesh/node/draw counts; a
missing file, bad JSON, missing texture blob, unsupported KTX2 texture or broken
node graph exits `2` with a readable error. `--model-clip`, `--attach` and
`--material-overrides` are validated in headless mode too, so CI can check a
scene without a GPU. Material overrides also target named `--model` assets and
`attach:N` attachments through `modelId`; named models are inspected headlessly
with `--snapshot <FILE> --model <ID>=<FILE>`:

```bat
oncraft-native.exe --model-scene export\hero.glb ^
  --model-clip Walk --attach right-hand=export\raygun.glb --presentation
```

Window rendering (bridge-free, like `--demo`):

```bat
render-client-rs\target\release\oncraft-native.exe ^
  --window --model-scene render-client-rs\fixtures\model-scene\scene.json ^
  --model-camera orbit --no-audio
```

Use `--connect-seconds <N>` for a bounded run, and `--hidden` for an automated
smoke. A hidden run renders one frame synchronously and exits; a visible run is
an ordinary inspectable window. `--model-camera` accepts `orbit` (default,
3/4 view) or `front` (straight down -Z); `--camera-yaw` and `--camera-distance`
still override the framing. Unlike the live space camera, the model-scene camera
fits the scene bounds and does not clamp its distance to 10–250 units, so a
4 cm CAD part and a kilometre-scale station both frame correctly. Right-drag
orbits, middle-drag pans, the wheel zooms, `F` focuses the selected draw and
`Home` restores the startup view. `--model-scene` cannot be combined
with `--demo`, `--race`, `--net-input` or `--fps`; `--attach` requires
`--model-scene`, while `--material-overrides` requires `--model-scene` or at
least one `--model`.

The one-command launcher builds the client if needed and skips the Kotlin
bridge entirely:

```bat
play-model.bat export\hero.glb
play-model.bat export\hero.glb -Clip Walk -Attach right-hand=export\raygun.glb
play-model.bat export\hero.glb -SmokeTest
play-model.bat export\hero.glb -DebugUi
play-model.bat export\hero.glb -Export export\hero.scene-edit.json
play-model.bat export\hero.glb -Bake export\hero.baked.ocpk
```

OCPK packs use the same flag; the loader selects the container by the `OCPK`
magic:

```bat
oncraft-gltf-import --in ship.glb --ocpk ship.ocpk
render-client-rs\target\release\oncraft-native.exe --window --model-scene ship.ocpk
```

### Selection and picking

The model-scene window feeds mouse buttons into the shared input map and routes
pointer events through `input_router.rs` (UI → gizmo → scene pick → HUD):

- A left press claimed by the default `select` action ray-picks the nearest
  imported draw by its world AABB. Skinned characters use their bind-pose AABB
  as a conservative approximation. Document UI and gizmo hits win over picking;
  an unbound/disabled `select` disables left-click picking.
- Snapshot `--model` runs also pick named model instances using the snapshot
  transform and the registered model bounds.
- The selected object gets a logical HUD marker and a panel with mesh,
  material, alpha mode, triangle count and the current clip. `Close` in the
  panel or `Esc` clears the selection.
- A click on the panel (or any non-`Ignored` document UI hit, including a modal
  backdrop) is kept by the UI and never falls through to 3D picking, gizmo drag
  or HUD selection.
- A right press is pending until the pointer moves 6 physical pixels: crossing
  the threshold starts the orbit drag (yaw and pitch) with no click on release;
  releasing below the threshold emits `context_menu` only when the action is
  active and not shadowed by a higher-priority context. Pressing over
  consuming UI suppresses both orbit and click. Middle-button drag pans.
- The wheel over a scrollable document body scrolls the UI and does not zoom
  the camera; elsewhere it remains raw camera zoom. Mouse wheel actions are not
  part of the shared input-map schema yet (v4; v5 could add `mouseWheel`).
- `F` frames the selected draw and `Home` restores the initial view. `front`
  mode now really looks down the model's -Z axis; `orbit` keeps the 3/4 view.
- `select` and `context_menu` are bound in `config/input-map.json`; editing a
  mouse binding requires the JSON file because rebind capture is still
  keyboard-only.
- The panel itself is a versioned `oncraft.ui-document` screen (v1–v3). Supply
  `--ui-document <FILE>` (and optionally `--ui-screen <ID>`) to replace the
  built-in selection screen; data keys `title`, `kind` and `line0…line5` are
  available. See [UI-DOCUMENT.md](UI-DOCUMENT.md). Image widgets load PNGs
  relative to the document and remain clickable.

Picking uses the last rendered camera (`CameraFrame` or `CameraView`), so the
click and the image always agree. It is an AABB picker, not a per-triangle
raycast; overlapping transparent surfaces select the nearest box.

### Play-in-editor transform editing

Selecting a static draw in `--model-scene` opens the built-in
`selection-edit` UI document instead of the read-only panel. It shows the draw
origin, the current nudge step and the active gizmo mode, with X/Y/Z actions:

- `X −`/`X +`, `Y −`/`Y +`, `Z −`/`Z +` move the draw along world axes by
  `step`, which is 12 logical HUD pixels at the orbit target and therefore adapts
  to the current zoom and display scale;
- `Gizmo: …` or keys `1`/`2`/`3` switch between translate, rotate and scale;
- `Reset draw` restores the transform loaded from the scene file;
- `Focus (F)` frames the draw;
- `Close`/`Esc` clears the selection.

Keyboard nudging uses the same path: `←`/`→` move X, `↓`/`↑` move Z,
`PageDown`/`PageUp` move Y. `Shift` is ×10 and `Alt` is ×0.1. The keys are
claimed only while a draw is selected.

The gizmo uses red X, green Y and blue Z axes from the selected draw's origin;
the axis or ring under the cursor turns yellow. Drag with the left mouse button
(the default `select` binding):

- **Translate** moves along the axis using a camera-facing plane through the
  origin, so the object follows the cursor without accumulating error;
- **Rotate** shows three rings in the planes normal to the axes and rotates
  around the world axis using the screen angle around the projected origin;
- **Scale** uses square handles and applies non-uniform world-axis scale around
  the origin; the factor is clamped to `0.01..100`.

An axis that points straight at the camera has no stable translate/scale plane;
its line collapses to a handle and that axis cannot be dragged until the camera
moves. Rotation remains available because it uses the screen angle.

The undo stack is intentionally absent for this slice; each drag is applied to
the press-time matrix, so there is no incremental drift.

Edits are incremental. The renderer rewrites one instance block and refreshes
the transparent-sort centre; meshes, textures and materials are not re-uploaded.
The CPU scene, pick index, selection marker and focus target use the same new
matrix. Skinned draws keep their animation-runtime transform and reject static
nudges with a diagnostic.

### Saving scene edits

`Ctrl+S` or the `Save scene` button writes a versioned
`oncraft.scene-edit` document (`version: 2`). The save target is:

1. `--export-scene <FILE>` when supplied;
2. the opened `.scene-edit.json` itself when the window was started from an
   edit document;
3. otherwise `<source stem>.scene-edit.json` next to the base scene.

The document references the base asset by a relative path, stores its SHA-256
and records the world matrix of every draw:

```json
{
  "format": "oncraft.scene-edit",
  "version": 2,
  "baseSha256": "9f2c…",
  "base": "scene.json",
  "draws": [
    { "draw": 0, "model": [1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1] }
  ]
}
```

Opening the edit file through `--model-scene` loads the base scene normally
(textures, materials, skins and animations are preserved), then applies the
matrices and recomputes framing bounds. Writing all draws makes repeated saves
idempotent. The editor refuses to overwrite the base scene. `Reset draw`
restores the transform the scene was opened with, not necessarily the original
asset transform.

`baseSha256` guards against editing a base asset that changed after the edit was
saved. When the stored hash does not match, loading fails with a diagnostic that
names both the expected and the actual digest; `--ignore-scene-hash` (launcher:
`-IgnoreHash`) loads the document anyway and prints a warning. Version 1
documents without `baseSha256` still load; the next save upgrades them to
version 2.

This is a save format for editor sessions, not a standalone shipping asset by
itself. It does not save material overrides, camera state or selection. The
document references draw indices, so changing the base scene can invalidate a
saved edit even when its hash is ignored. Use the bake step below to produce a
self-contained asset.

### Baking a standalone scene

`--bake-scene <FILE>` (launcher: `-Bake <FILE>`) resolves a scene and its edit
chain into a new standalone asset and exits. The target extension selects the
container:

- `.json` — cooked `oncraft.gltf` JSON plus the encoded texture blobs under
  `textures/`, relative to the target;
- `.ocpk` — a self-contained OCPK v1 pack with the scene entry and every
  texture blob.

```bat
oncraft-native.exe --model-scene export\hero.scene-edit.json ^
  --bake-scene export\hero.baked.ocpk

oncraft-native.exe --model-scene export\hero.glb ^
  --bake-scene build\hero.json
```

The command is headless and requires `--model-scene`; it cannot be combined with
`--window`, `--screenshot`, `--export-scene`, `--material-overrides` or
playback/snapshot flags. It honours `--ignore-scene-hash` for a stale edit
document. It prints one line with
the format, byte size (the pack size, or the scene JSON size for a bundle),
SHA-256 for OCPK (JSON reports `-`), draw counts and texture count. It refuses
to overwrite the opened scene or its base asset.

Bake semantics:

- Scene-edit documents store every draw; the baker compares each saved world
  matrix with the base scene and keeps only the draws that actually changed.
  Baking an unchanged or partly edited document therefore leaves unrelated
  draws in their original nodes.
- Only nodes that own a changed draw are rewritten. Each such node keeps its
  place in the hierarchy (children, cameras and lights stay attached), but its
  mesh is moved to a new flat node with identity rotation/scale and the edited
  pivot as translation.
- Edited geometry is transformed into pivot-relative space. This bakes shear
  and mirroring, which a glTF TRS node cannot express; mirrored triangles have
  their winding reversed.
- All other nodes, materials, textures, skins and animation channels are copied
  unchanged, so a partly edited scene keeps its animated characters intact.
- Changed draws on skinned nodes, below a skin joint, or on animated nodes are
  rejected with a diagnostic instead of silently freezing animation. Unchanged
  skinned draws saved next to a static edit are ignored.
- Texture blobs are validated as safe relative paths before a JSON bundle is
  written, so a hand-written scene cannot escape the target directory.

The resulting file is a normal `--model-scene` input; opening it does not need
the original asset or the edit document.

### Material overrides and alpha modes

`--material-overrides <FILE>` patches material parameters on the loaded
`--model-scene` and on named `--model` assets or `attach:N` attachments. The
flag requires `--model-scene` or at least one `--model`. Headless mode prints
`material-overrides: path=... materials=N objects=N draw_materials=N`, which
lets a build validate a file without a GPU; named-model runs need `--snapshot`
to reach that headless branch.

Cooking a GLB is often owned by another machine or pipeline, so a run can patch
material factors without touching the source asset:

```bat
oncraft-native.exe --window --model-scene build\frigate.ocpk ^
  --attach Hand=build\hero.glb ^
  --material-overrides build\frigate.materials.json --no-audio
```

```json
{
  "format": "oncraft.model-material-overrides",
  "version": 1,
  "materials": [
    { "index": 0, "patch": { "roughness": 0.35, "metallic": 0.8 } },
    {
      "modelId": "attach:0",
      "name": "skin-mat",
      "patch": {
        "alphaMode": "mask",
        "alphaCutoff": 0.4,
        "normalScale": 0.5,
        "occlusionStrength": 0.8,
        "doubleSided": true
      }
    }
  ],
  "objects": [
    {
      "name": "CockpitGlass",
      "patch": { "alphaMode": "blend", "baseColor": [0.4, 0.7, 1.0, 0.3] }
    }
  ]
}
```

- `modelId` is optional and additive in schema v1: omitted or `null` targets
  `--model-scene`; a non-empty string selects the registered `--model <ID>` or
  `attach:N` attachment. Empty or whitespace `modelId` is rejected. An unscoped
  entry fails when `--model-scene` is not loaded, and an unknown `modelId` fails
  with the list of available targets (`(none)` when there are none). Duplicate
  targets are checked per `(modelId, index|name)` scope, so the same material
  can be patched in the scene and in a named model in one file. Named models
  are loaded with `--model <ID>=<FILE>` instead of `--model-scene`, and entries
  for them use that `<ID>` as `modelId`.
- `materials[]` targets one source material by `index` or exact `name` (not
  both). `objects[]` targets every draw created from a source node name and
  clones that node's material, so modifying one object never changes its
  siblings. Unknown or ambiguous names fail with the list of available entries.
- `patch` accepts `baseColor` (RGBA), `metallic`, `roughness`, `emissive` (RGB),
  `alphaMode` (`opaque`, `mask`, `blend`), `alphaCutoff`, `normalScale` (finite),
  `occlusionStrength` (finite, clamped to `0..1`) and `doubleSided` (bool).
  Missing fields keep the imported value; an empty patch is an error.
- Switching to `mask` without a cutoff uses the glTF default `0.5`. A cutoff on
  `opaque` or `blend` is ignored.
- Overrides are applied once at load time, before GPU upload, to static and
  skinned materials alike. Skinned animation draws are resynchronised from the
  patched source material so their next frame carries the new factors, alpha
  mode, strengths, sidedness and texture slots. They are re-validated as a whole
  `ModelScene`. They are deterministic and have no per-frame cost.
- `--bake-scene` bakes source materials and rejects overrides; `--screenshot`
  renders snapshot scenes and also rejects them.

glTF `alphaMode` is mapped by the loader without an override file: `OPAQUE`
ignores alpha, `MASK` discards below `alphaCutoff`, and `BLEND` uses source-over
blending. Blend draws use a separate pipeline without depth writes and are
ordered far-to-near against the current camera; opaque and masked draws keep
writing depth. The opaque/mask fragment path writes alpha `1.0` so the colour
target never inherits a stray source alpha. Opaque and masked static and dynamic
model-scene draws receive the shared CSM through a 3×3 PCF lookup in
`model_scene.wgsl` and cast into the same cascade map through
`shadow_model_scene.wgsl` (alpha-tested; double-sided and foliage materials
rasterise both faces, blend draws are excluded). A camera-relative custom frame
activates the shared map for model-scene casters even without terrain or PBR
draws; a default camera frame keeps the legacy PBR CSM pass and adds the same
model-scene casters to it. Skinned draws follow the same mapping, including all
five texture slots, `normalScale`, `occlusionStrength`, `doubleSided` and the
transparent blend pipeline: blend skinned draws are excluded from the depth
prepass, shared-CSM shadow casting and velocity pass, while opaque and masked
skinned draws cast alpha-tested/double-sided shadows into the shared cascade
map. Opaque/masked static and dynamic draws are frustum-culled before encoding:
static bounds (`MeshBounds` per draw) are tested in authored space with
`scene_translation`, while camera-relative dynamic instances are tested without
it using the union bounds of each model draw; blend draws sort only visible
draws and never cast. Shadow casters are culled per cascade against the cascade
light frustum and encoded only into cascades they intersect.
`WgpuRenderer::model_scene_visible_draw_count()` and
`model_scene_shadow_caster_count(cascade)` return the last prepared frame's
counts.

`KHR_materials_transmission` is accepted and approximated with the same alpha
path: an already-`BLEND` material keeps its authored alpha, while an `OPAQUE`
material with a positive transmission factor becomes `BLEND` with
`alpha = 1 - transmissionFactor`. There is no refraction pass and the
transmission texture is not sampled.

### Godot port example

Export the Godot scene to glTF, cook it once, then publish per-tick instances
from the game. Godot is Y-up and uses a right-handed basis, so the exporter's
node TRS already matches the runtime; convert the node basis to Euler YXZ
radians when writing `rotation`.

```bat
:: Cook each source model once.
oncraft-gltf-import --in export/frigate.glb --ocpk build/frigate.ocpk
oncraft-gltf-import --in export/asteroid.glb --ocpk build/asteroid.ocpk

:: Register both named models for a snapshot-driven window.
oncraft-native.exe --window --demo ^
  --scene build/model-demo.json ^
  --model frigate=build/frigate.ocpk ^
  --model asteroid=build/asteroid.ocpk ^
  --no-audio
```

```json
{
  "modelInstances": [
    {"id": "frigate-1", "modelId": "frigate",
     "position": {"x": 120.0, "y": 0.0, "z": -40.0},
     "rotation": {"x": 0.0, "y": 0.5, "z": 0.0},
     "scale": {"x": 1.0, "y": 1.0, "z": 1.0}},
    {"id": "asteroid-1", "modelId": "asteroid",
     "position": {"x": 180.0, "y": 4.0, "z": -60.0},
     "rotation": {"x": 0.2, "y": 1.1, "z": -0.3},
     "scale": {"x": 3.0, "y": 3.0, "z": 3.0}}
  ]
}
```

The game owns the mapping from Godot entity id to `modelId`; the renderer only
resolves registered ids and never loads assets from the snapshot.

## 5. Skeletal animation (`--model-scene` and `--model`)

The importer stores `nodes`, `skins` (joints and inverse bind matrices) and
`animations` (samplers/channels) in `ImportedScene`. The native runtime consumes
them instead of drawing a skinned node in bind pose:

- `render-client-rs/crates/native/src/model_animation.rs` converts skinned
  primitives to `SkinnedMesh`/`SkinnedDraw`, validates joint indices and
  normalises weights, and evaluates linear, step and cubic-spline translation,
  rotation and scale channels.
- Each skinned draw carries an optional `SkinnedPbrMaterial` (five texture
  slots, normal/occlusion strengths, `alpha_mode`, `double_sided` and
  `foliage`) alongside the source-compatible factor fields.
  `ModelAnimation::sync_materials` rebuilds it from the scene material after
  loading and after material/object overrides.
- `LoadedModelScene::playback_scene()` removes the static bind-pose copies of
  skinned nodes, so they are drawn exactly once by the GPU skinning path. A
  scene with skins but no clips still draws the bind pose.
- `AnimationPlayback` owns clip selection, time, speed, pause and looping. The
  window advances it with frame delta time and rebuilds the palette each frame.
- `ModelAnimation::node_world(...)` / `world_matrices(...)` expose named bone
  matrices at the current clip time.
- `frame_for_instances(...)` builds one `SkinnedFrame` with one mesh list and a
  draw per snapshot instance, applying that instance's transform, tint and
  emissive.
- Camera framing uses the bind-pose bounds of static draws plus skinned
  geometry, so a fully skinned character is not framed at the origin.

Startup clip selection (`--model-clip`) and runtime controls use the same
selectors: an exact clip name wins, otherwise an all-digit value is a 0-based
index, and `none`/`bind-pose` starts on the bind pose.

| Key | `--model-scene` | `--model` (named models) |
|---|---|---|
| `[` / `]` | Previous / next clip | Previous / next clip for every animated model |
| `Space` | Pause/resume | Game action (not captured) |
| `R` | Restart the current clip | Game action (not captured) |

### Animation control panel

A `--ui-document` screen can drive the `--model-scene` playback with the
bundled `fixtures/ui/animation-demo.json`:

```bat
play-model.bat render-client-rs\fixtures\model-scene\multi-clip-hero.glb ^
  -Ui render-client-rs\fixtures\ui\animation-demo.json
```

- Buttons use the existing `oncraft.ui-document` v1 actions:
  `anim-prev`, `anim-next`, `anim-pause`, `anim-restart`, `anim-loop` and
  `anim-speed` (0.5× / 1× / 2×). An optional payload names a `--model` id;
  without it the action targets the `--model-scene` playback.
- The screen binds `{{anim-count}}`, `{{anim-clip}}`, `{{anim-status}}`,
  `{{anim-pause-label}}`, `{{anim-looping}}` and `{{anim-speed}}`; values come
  from the live `AnimationPlayback` each frame.
- `multi-clip-hero.glb` has `wave`, `jump` and `spin`, so previous/next, loop
  and speed are visible without an external asset.
- Material wiring uses the existing override document:
  `play-model.bat ...multi-clip-hero.glb -Materials ...animation-demo.materials.json`
  (headless mode validates it and prints `material-overrides: ...`).

### Scene HUD and camera actions

The bundled `fixtures/ui/game-hud-demo.json` adds a HUD over the same demo
scene: scene statistics, a live camera distance and mouse-driven camera
actions, plus the playback panel from the animation demo.

```bat
play-model.bat render-client-rs\fixtures\model-scene\multi-clip-hero.glb ^
  -Ui render-client-rs\fixtures\ui\game-hud-demo.json ^
  -Materials render-client-rs\fixtures\model-scene\animation-demo.materials.json
```

- The screen binds `{{scene-source}}`, `{{scene-draws}}`, `{{scene-meshes}}`,
  `{{scene-vertices}}`, `{{scene-triangles}}`, `{{scene-radius}}`,
  `{{scene-models}}` and `{{camera-distance}}`. Values are computed each frame
  from the loaded scene and the orbit camera; outside `--model-scene` the
  bindings resolve to empty values.
- Camera buttons use the v1 actions `cam-frame` (fit the whole scene bounds,
  works without a selection), `cam-reset` (same as `Home`) and `cam-focus`
  (same as `F`, needs a selection). They are the mouse equivalents of the
  existing keys and do not replace them.
- Mouse-binding note for the input map: `select` (left button) is consumed
  through the `ActionResolver` (gizmo press → scene pick → click handler).
  The `context_menu` (right button) binding parses and resolves, but the
  space-mode context menu is opened by `actions_for_click`, independent of
  the map, so rebinding it does not move the menu. Right-drag orbit,
  middle-drag pan and wheel zoom are fixed camera gestures.

The native client prints the converted counts and clip list at startup:

```text
model-scene: ... animated_draws=1 animated_vertices=1200 animated_triangles=2400 clips=2
  clip 0: name=Idle duration=2.000s
  clip 1: name=Walk duration=1.333s
model-asset: id=hero ... animated_draws=1 clips=2
  clip 0: name=Idle duration=2.000s
  clip 1: name=Walk duration=1.333s
animation controls: [ / ] clip, Space pause, R restart (model-scene)
animation controls: [ / ] clip (named models switch together)
```

Clock-free sampling is deliberate: the caller passes clip time, and the same
clip/time/scene produces bit-identical palettes. The runtime does not use
`Instant`, `Random` or hash-order for pose evaluation.

### Bone attachments

`--attach <bone>=<file>` attaches an imported model to a named node of the
`--model-scene` skeleton. The attached file accepts the same containers as
`--model` (JSON, OCPK, raw glTF/GLB) and is uploaded once as `attach:N`:

```bat
oncraft-native.exe --window --model-scene export\hero.glb ^
  --attach right-hand=export\raygun.glb ^
  --attach head=export\helmet.ocpk ^
  --model-clip Walk --no-audio
```

- The attached model's origin is the bone origin; the model's own node
  hierarchy composes on top. Equip props that are authored at the grip point.
- Attachment instances are emitted as world-space bone matrices. The
  model-scene renderer applies the active camera's scene translation itself, so
  props stay glued to the skeleton with both the world-space orbit camera and a
  camera-relative custom frame.
- Bone names are resolved at load time. An unknown bone or a duplicate target is
  a startup error with the available node list.
- Attachments work on the bind pose too (`--model-clip none`), so equipment can
  be checked without playing a clip.
- Attachments are static models in this version; an attached model's own clips
  are not played. Emissive materials make them usable as simple glowing effects.
- For attached models that animate on their own, use per-instance
  `RenderModelInstance.attachments` with registered `--model` assets.

Current skinned-path limits:

- Skinned draws use the same five-texture PBR material evaluation as the static
  path (base colour, metallic-roughness, normal map with `normalScale`,
  occlusion with `occlusionStrength`, emissive, `alphaMode=opaque/mask/blend`
  and `doubleSided`). An opaque or masked skinned draw casts into the shared
  cascade map through `shadow_skinning.wgsl`; blend draws use the transparent
  pipeline without depth writes and are excluded from depth prepass, shadow
  casting and velocity.
- Morph-target `weights` channels are parsed but skipped; state-machine-driven
  clip transitions are available, but arbitrary runtime graph editing and blend
  masks are not.
- At most 128 joints per skin and four vertex influences, matching the GPU
  skinning renderer.
- Instances without per-instance animation fields still share one clip clock per
  model; per-instance palettes are bounded by the 64-entry quantized cache.

## 6. Limits and remaining work

Supported today is deliberately bounded. Importer resource limits (counts,
  sizes, texture budgets) are tabulated in
  [GLTF-IMPORT.md §3](GLTF-IMPORT.md#3-resource-limits); exceeding one fails
  with `ImportError::LimitExceeded { limit, value, max }` before allocation:

- **Clip playback only.** Skinned nodes are converted through
  `ModelAnimation`; there is no blending between clips, no animation state
  machine, and no per-instance clip or time. Morph-target weights are skipped.
- **No morph targets, Draco or meshopt-compressed glTF.** The importer already
  rejects those at cook time.
- **LOD 0 only.** `lods[].geometry` is ignored; the runtime always draws the
  base primitive.
- **Full material graph on the static and skinned paths.** All five texture
  slots (base colour, metallic-roughness, normal, occlusion, emissive) are
  sampled, along with `normalScale`, `occlusionStrength`, alpha modes,
  `doubleSided` and `foliage` (`ONCRAFT_materials_foliage`). The shader is still a directional-lit metallic/roughness
  approximation, not the full glTF material graph: there is no clearcoat, sheen,
  transmission texture or refraction, and no anisotropy beyond
  metallic-roughness.
- **Alpha blending is sorted per draw, not per triangle.** Blend draws
  (static and skinned) are ordered far-to-near by their mesh bounds centre and
  never write depth. This is adequate for glass canopies and holograms; it
  cannot resolve intersecting transparent surfaces inside one draw.
- **KTX2 is rejected for any referenced texture slot.** The runtime uploads RGBA8
  blobs only; a KTX2 texture in any of the five slots is rejected with an
  actionable message to re-cook with `--texture-format rgba8`. The importer's
  KTX2/BC7 path remains available for a future compressed sampler.
- **Imported draws join the shared CSM and are frustum-culled per camera and
  per cascade.** Static and dynamic opaque/masked draws receive the shared
  cascade map (`shadow_visibility`, 3×3 PCF, matching PBR) and cast through
  `shadow_model_scene.wgsl`; blend draws do not cast. Static draws test their
  authored-space bounds with `scene_translation`, dynamic draws test the union
  bounds of each model's instances in camera-relative space (not per individual
  instance). Every opaque/masked caster intersecting a cascade's light frustum
  is encoded into that cascade; there is still no LOD or occlusion culling.
- **Model-scene camera is bounds-derived.** The bridge-free viewer uses an
  explicit camera frame: distance is fitted to the scene radius, near/far scale
  with it, and the live space camera's 10–250 clamp does not apply. Millimetre
  CAD parts and multi-kilometre scenes both frame correctly; `--camera-distance`
  overrides the fit. The camera is still perspective and orbits around the
  bounds centre (no orthographic mode).
- **Dynamic instances share one node graph and one clip clock.** `modelInstances`
  positions each instance independently and skinned models animate, but every
  instance of a model plays the same clip at the same time. There is no
  per-instance clip/time, morph target, LOD selection or scene-graph update.
- **One material per primitive, no per-instance material overrides beyond tint
  and emissive.** Runtime `--material-overrides` patches the loaded
  `--model-scene`, named `--model` assets and attachments (static and skinned)
  at load time, including `normalScale`, `occlusionStrength`, `doubleSided` and
  `foliage` patches, and is not applied per `modelInstances` entry. The shader
  remains the directional-lit approximation described above.
- **No per-instance culling or batching across models.** Instances are grouped
  per registered model draw and culled with the group's union bounds; there is
  no per-instance culling, LOD, impostor or occlusion culling for them.
- **Full snapshots only.** `RenderSnapshotDelta` does not carry
  `modelInstances` yet (the same as `entities`); a delta-only stream keeps the
  last full snapshot's model instances until the next full snapshot.
- **Godot conversion is separate.** The importer consumes glTF/GLB; a Godot
  scene must first be exported to glTF. See the Godot migration docs for the
  conversion workflow. A typical port exports each ship/station/asteroid from
  Godot as glTF, cooks it to OCPK with `oncraft-gltf-import --ocpk`, registers
  it with `--model <id>=<file>`, and publishes one `modelInstances` entry per
  gameplay entity with Godot's world position and a YXZ Euler rotation.

## 7. Errors instead of panics

The loader validates every cross-reference it uses and rejects:

- unknown `format`/`version`;
- missing node parents, parent cycles, missing meshes/materials/textures;
- missing or wrong-sized RGBA8 blobs;
- unsupported sampler modes and non-RGBA8 textures in any of the five material
  texture slots;
- non-finite `emissiveStrength`, `normalScale` or `occlusionStrength` values;
- empty scenes, zero-length meshes/indices, out-of-range indices, non-finite
  transforms/vertices/materials;
- malformed material overrides: wrong format/version, unknown fields, empty
  patches, non-finite values, empty/whitespace `modelId`, both `index` and
  `name`, duplicate targets (including per-`modelId` scope), unknown or
  ambiguous material/object names, unknown `modelId` targets, and unscoped
  entries when `--model-scene` is not loaded;
- raw glTF/GLB import failures: unsupported extensions/compression, missing
  external buffers/images, limit overflows;
- bad animation selection: `--model-clip` targeting a scene/model without
  skins, an unknown clip name, or an out-of-range index;
- bad attachments: `--attach` without skins, duplicate bones, unknown bone
  names, or a malformed `<bone>=<file>` value.

The renderer independently re-validates the flattened `ModelScene` and checks
device buffer/texture limits before creating any wgpu object. Skinned material
factors, strengths and texture dimensions/RGBA lengths are also validated with
exact `InvalidMaterial` reasons. A bad scene returns
`ModelSceneError`/`ModelSceneLoadError`; nothing panics, and the previous frame
path is restored when a scene is cleared.
