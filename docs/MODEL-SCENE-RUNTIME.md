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

## 2. What is drawn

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

## 3. CLI and native window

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

## 4. Limits and remaining work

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
- **No per-instance runtime API yet.** A scene is a single static upload; there
  is no scene graph update, instancing from gameplay code, or material override
  channel. That is the next step for dynamic actors.
- **Godot conversion is separate.** The importer consumes glTF/GLB; a Godot
  scene must first be exported to glTF. See the Godot migration docs for the
  conversion workflow.

## 5. Errors instead of panics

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
