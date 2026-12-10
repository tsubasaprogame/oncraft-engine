# Imported model-scene runtime

The native wgpu client can now display a real imported glTF/GLB scene, not only
procedural `BOX`/`SPHERE`/`CAPSULE` entities. The cook-time importer already
produces the versioned `ImportedScene` JSON (`oncraft-render-import`); this
document covers the runtime half added on top of it.

- Renderer module: `render-client-rs/crates/wgpu-renderer/src/model_scene.rs`
- Shader: `render-client-rs/crates/wgpu-renderer/src/shaders/model_scene.wgsl`
- Loader: `render-client-rs/crates/native/src/model_scene.rs`
- CLI: `oncraft-native --model-scene <JSON|OCPK>`
- Fixture: `render-client-rs/fixtures/model-scene/scene.json` + RGBA8 blob
- Tests: `cargo test -p oncraft-native -p oncraft-wgpu-renderer`

## 1. Pipeline

```text
glTF/GLB
  └─ oncraft-gltf-import --out scene.json / --ocpk scene.ocpk
       └─ ImportedScene v1 (format=oncraft.gltf, version=1)
            └─ native loader: node TRS hierarchy → world matrices,
               base primitive 0 → ModelMesh, material factors → ModelMaterial,
               base-colour RGBA8 blob → ModelTexture
                 └─ WgpuRenderer::set_model_scene(ModelScene)
                      ├─ validate on CPU (indices, finite values, size limits)
                      ├─ upload vertex/index buffers, RGBA8 + mip chain,
                      │  texture bind groups and one instance block per draw
                      └─ draw every frame inside the existing PBR graph node,
                         sharing the main colour target and depth buffer
```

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

`--model <id>=<path>` accepts the same JSON and OCPK containers as
`--model-scene`. Ids are 1–64 portable ASCII characters (`A-Z`, `a-z`, `0-9`,
`_`, `-`, `.`, `:`), must be unique, and are the values snapshots put in
`modelId`. Duplicate ids, an empty id/path and a malformed value are rejected
before any GPU work.

Loading, validation and GPU upload happen once per id when the surface renderer
is created (`WgpuRenderer::register_model_asset`). Every instance reuses the
cached meshes, textures and bind groups; the per-tick path rewrites only the
instance buffer (`WgpuRenderer::set_model_instances`). Clearing the frame with
`None` removes dynamic draws but keeps the registered assets.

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
registers assets for a snapshot-driven scene. The renderer methods are
independent, but mixing world-space static draws and camera-relative dynamic
draws in one frame is not a supported composition.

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
| Materials | Base-colour factor, metallic/roughness factors, emissive factor × strength, alpha-mask cutoff |
| Textures | Base-colour texture only, RGBA8 blobs, content-addressed; CPU box-filter mip chain |
| Samplers | Wrap modes (repeat/clamp/mirror) and nearest/linear filters mapped to wgpu |
| Faces | Back-face culling is disabled because imported assets disagree about winding |
| Camera | Main renderer camera (`view_proj`), including the floating-origin/custom-frame path |
| Depth | The shared frame depth buffer; imported meshes depth-test against ships, bodies and terrain |
| Lighting | One directional light (same `DirectionalLight` as the PBR frame when present) with a simple metallic/roughness response |

The scene is drawn immediately after the existing PBR node inside the PBR
render pass. This keeps the frame graph unchanged and gives imported geometry the
same colour target, depth buffer, HDR/FXAA/TAA selection and camera as the rest
of the frame.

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
  bounds min=(-1.00, -1.00, -1.00) max=(2.85, 1.00, 1.00) radius=2.39
  draw 0: ...
```

The same flags exit `0` after validation and print mesh/node/draw counts; a
missing file, bad JSON, missing texture blob, unsupported KTX2 texture or broken
node graph exits `2` with a readable error.

Window rendering (bridge-free, like `--demo`):

```bat
render-client-rs\target\release\oncraft-native.exe ^
  --window --model-scene render-client-rs\fixtures\model-scene\scene.json ^
  --model-camera orbit --no-audio
```

Use `--connect-seconds <N>` for a bounded run, and `--hidden` for an automated
smoke. A hidden run renders one frame synchronously and exits; a visible run is
an ordinary inspectable window. `--model-camera` accepts `orbit` (default,
3/4 view) or `front`; `--camera-yaw` and `--camera-distance` still override the
framing. `--model-scene` cannot be combined with `--demo`, `--race` or
`--net-input`.

The one-command launcher builds the client if needed and skips the Kotlin
bridge entirely:

```bat
play-model.bat render-client-rs\fixtures\model-scene\scene.json
play-model.bat render-client-rs\fixtures\model-scene\scene.json -SmokeTest
play-model.bat render-client-rs\fixtures\model-scene\scene.json -DebugUi
```

OCPK packs use the same flag; the loader selects the container by the `OCPK`
magic:

```bat
oncraft-gltf-import --in ship.glb --ocpk ship.ocpk
render-client-rs\target\release\oncraft-native.exe --window --model-scene ship.ocpk
```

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

## 5. Limits and remaining work

Supported today is deliberately bounded:

- **Static geometry only.** No skinning runtime: a node with a `skin` is drawn
  in bind pose and counted as `skinned_nodes`. Animations are parsed but not
  sampled.
- **No morph targets, Draco or meshopt-compressed glTF.** The importer already
  rejects those at cook time.
- **LOD 0 only.** `lods[].geometry` is ignored; the runtime always draws the
  base primitive.
- **Base-colour texture only.** Normal, metallic/roughness, occlusion and
  emissive textures are not sampled. The shader is a directional-lit
  metallic/roughness approximation, not the full glTF material graph.
- **RGBA8 textures only in the runtime.** A KTX2 base-colour texture is
  rejected with an actionable message; re-cook with `--texture-format rgba8`.
  The importer's KTX2/BC7 path remains available for a future compressed
  sampler.
- **No CSM shadows from imported meshes yet.** They receive the existing
  directional light but do not cast into the shared cascade map.
- **Camera framing uses the client orbit camera.** It always targets `y = 0`
  and clamps distance to 10–250 world units; very tall or very large scenes need
  matching units or an explicit `--camera-distance`.
- **Dynamic instances are static meshes too.** `modelInstances` positions the
  whole imported model per tick, but each instance shares the registered node
  graph. There is no per-instance animation, skinning, morph target, LOD
  selection or scene-graph update.
- **One material per primitive, no per-instance material overrides beyond tint
  and emissive.** Normal/metallic-roughness/occlusion/emissive textures are not
  sampled, and the shader remains the directional-lit approximation described
  above.
- **No CSM shadow casting from imported models.** Static and dynamic imported
  meshes receive the directional light but do not cast into the shared cascade
  map.
- **No per-instance culling or batching across models.** Instances are grouped
  per registered model draw; there is no LOD, impostor or occlusion culling for
  them.
- **Full snapshots only.** `RenderSnapshotDelta` does not carry
  `modelInstances` yet (the same as `entities`); a delta-only stream keeps the
  last full snapshot's model instances until the next full snapshot.
- **Godot conversion is separate.** The importer consumes glTF/GLB; a Godot
  scene must first be exported to glTF. See the Godot migration docs for the
  conversion workflow. A typical port exports each ship/station/asteroid from
  Godot as glTF, cooks it to OCPK with `oncraft-gltf-import --ocpk`, registers
  it with `--model <id>=<file>`, and publishes one `modelInstances` entry per
  gameplay entity with Godot's world position and a YXZ Euler rotation.

## 6. Errors instead of panics

The loader validates every cross-reference it uses and rejects:

- unknown `format`/`version`;
- missing node parents, parent cycles, missing meshes/materials/textures;
- missing or wrong-sized RGBA8 blobs;
- unsupported sampler modes and non-RGBA8 base-colour textures;
- empty scenes, zero-length meshes/indices, out-of-range indices, non-finite
  transforms/vertices/materials.

The renderer independently re-validates the flattened `ModelScene` and checks
device buffer/texture limits before creating any wgpu object. A bad scene returns
`ModelSceneError`/`ModelSceneLoadError`; nothing panics, and the previous frame
path is restored when a scene is cleared.
