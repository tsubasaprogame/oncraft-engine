# OnCraft Engine

[![CI](https://github.com/tsubasaprogame/oncraft-engine/actions/workflows/ci.yml/badge.svg)](https://github.com/tsubasaprogame/oncraft-engine/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

General-purpose game engine in development, with a deterministic **Kotlin/JVM** simulation core and **Rust + wgpu** renderer. Independent pocket worlds, optional ECS and an authoritative local or dedicated host are central architectural directions. The engine includes multiple playable reference slices and is being stabilized toward a compatibility-managed developer workflow; this is not a claim of feature or platform parity with other engines.

See the [engine product roadmap and compatibility policy](docs/ENGINE_PRODUCT_ROADMAP.md).

The Kotlin side owns simulation, save/replay and the versioned render contract.
The Rust side owns rendering, GPU timing and the render client. The slice
bootstrap and deterministic domain steps stay authoritative; ECS and the other
gameplay foundations are additive modules, not a replacement for the game loop.

This repository is **engine-only**. Game content, story, design documents, the
Compose editor, UI clients and local tooling are not part of this export. The
native model-scene viewer/editor and the `oncraft.ui-document` overlay are
included.

## Quick start

Prerequisites: JDK 17+ (a full JDK with `jlink`/`jdeps` to build the portable
package), the Gradle wrapper, Rust/cargo for `render-client-rs`, and Windows
x86-64 for the Jolt/OpenAL native libraries. GPU probes need a
Vulkan/DX12-capable adapter.

```powershell
# Build and test the JVM engine
.\gradlew.bat build

# Run the native wgpu client against the render bridge
.\play-native.bat
.\play-native.bat -SmokeTest
.\play-native.bat -DebugUi

# Race vertical slice and network render demo
.\play-race.bat
.\play-race.bat -SmokeTest
.\play-fps.bat
.\play-fps.bat -SmokeTest
.\play-rpg.bat
.\play-rpg.bat -SmokeTest
.\play-destruction.bat
.\play-destruction.bat -SmokeTest
.\play-template.bat
.\play-template.bat -SmokeTest
.\play-net-render.bat
.\play-net-render.bat -SmokeTest

# Imported glTF/GLB scenes: clips, attachments, UI and the scene editor
.\play-model.bat render-client-rs\fixtures\model-scene\skinned-hero.glb -Clip wave
.\play-model.bat render-client-rs\fixtures\model-scene\scene.json -Ui render-client-rs\fixtures\ui\selection-panel.json
.\play-model.bat render-client-rs\fixtures\model-scene\scene.json -Export build\ship.scene-edit.json
.\play-model.bat render-client-rs\fixtures\model-scene\scene.json -Bake build\ship.ocpk
```

`play-fps.bat` runs the Jolt first-person arena (WASD, mouse look, Space jump,
Shift sprint, Ctrl crouch, LMB fire, F reload, R reset). See
[docs/FPS.md](docs/FPS.md) and [docs/NAVMESH.md](docs/NAVMESH.md).

`play-rpg.bat` runs the original first-person RPG slice (WASD, mouse look, Space
jump, Shift sprint, LMB sword, RMB/Q spell, E interact, R reset). See
[docs/RPG.md](docs/RPG.md).

Prediction demo without a window:

```powershell
.\gradlew.bat :net-render-demo:run --args="--solo --smoke --prediction --prediction-delay-ticks 3 --bots 1 --ticks 120"
```

Targeted tests are preferred while developing:

```powershell
.\gradlew.bat :engine-core:test :ecs-core:test :ecs-save:test
.\gradlew.bat :pathfinding:test :procgen:test :behavior-tree:test
.\gradlew.bat :steering:test :turn-scheduler:test :card-core:test
.\gradlew.bat :input-actions:test :lua-scripting:test :lua-game-bridge:test :world-db:test :pocket-worlds:test
.\gradlew.bat :world-streaming:test :world-streaming-ocpk:test :ai-core:test :ai-openai:test :ai-onnx:test
.\gradlew.bat :destruction-core:test :destruction-jolt:test :physics-jolt:test
.\gradlew.bat :navmesh:test :fps-core:test :fps-demo:test
.\gradlew.bat :destruction-demo:test :world-streaming-ocpk:test
.\gradlew.bat :template-demo:test :pocket-worlds:test
.\gradlew.bat :net-mode:test :net-tls:test :net-discovery:test :net-prediction:test :net-render-demo:test :race-rules:test :race-demo:test
.\gradlew.bat :audio-engine:test :audio-openal:test
```

Rust renderer:

```bash
cargo test --manifest-path render-client-rs/Cargo.toml
cargo fmt --manifest-path render-client-rs/Cargo.toml --all -- --check
```

## Architecture

```text
Kotlin/JVM (authoritative)                     Rust + wgpu (renderer)
┌─────────────────────────────┐   loopback   ┌──────────────────────────────┐
│ domain models and engines   │   TCP        │ render graph                 │
│ slices bootstrap            │◄────────────►│ PBR / IBL / CSM              │
│ EngineApp phases            │  schema v1   │ terrain / vegetation / water │
│ save + replay               │  JSON Lines  │ atmosphere / particles / AA  │
│ FlightSession boundary      │  v2 binary   │ GPU timestamps / probes      │
└─────────────────────────────┘   opt-in     └──────────────────────────────┘
```

- **30 Hz fixed simulation**, stable system order, seeded RNG, no wall clock in
  deterministic paths.
- `RootSlices.bootstrap` loads core → content → registry → domain → player →
  session → root slices.
- `FlightSession` is the UI boundary; gameplay commands cross the render bridge
  through `CommandGate`, with duplicate-command idempotency.
- `EngineApp` schedules Startup → Input → Command → Simulation → PostSimulation
  → Extraction → Shutdown. The legacy manual loop remains available behind
  `oncraft.engine.path=legacy` for parity checks.

## Engine capabilities

### Engine core and plugins

- `engine-core` - deterministic plugin graph: `EnginePlugin` ids/dependencies/install,
  plugin groups, typed `ServiceKey` services, descriptors (version/description/
  features), Kahn + lexical install order, immutable schedules and diagnostics.
- Services are build-scoped and read-only after `EngineApp` is built; existing
  id/install-only plugins remain source-compatible. This is plugin wiring, not an
  ECS/World rewrite.
- `EngineApp` phases: Startup, Input, Command, Simulation, PostSimulation,
  Extraction, Shutdown; plain and suspend schedules are supported.

### Genre-agnostic gameplay foundations

- `ecs-core` - deterministic ECS with generation-checked `EntityId`, typed
  `ComponentKey`s, stable index-ordered queries, FIFO deferred structural
  commands and an `EcsPlugin` that provides `EcsWorld`/`EcsRunner` as typed
  services and registers a Simulation system. Single-threaded and free of
  archetype/rewrite assumptions.
- `mode-runtime` - scoped runtime modes: each mode owns its ECS world/runner and
  event subscriptions, active/background tick cadence is explicit, and render
  publication is gated by `FULL`/`THROTTLED`/`HEADLESS`/`PAUSED`. Example:
  active shooter with full ECS/render plus a headless pocket world ticking at a
  reduced cadence.
- `ecs-save` - versioned JSON v1 snapshot/restore for `ecs-core`: typed
  component codecs, exact entity index/generation, empty entities and free
  slots, deterministic field/key/entry order, and an explicit unknown-component
  policy. Systems, schedules and pending commands are not serialized.
- `pathfinding` - deterministic grid A*/Dijkstra (4/8 neighbours, configurable
  corner policy and diagonal cost), axial-hex A*, weighted-graph A*, per-goal
  flow fields, search budgets and supercover line-of-sight smoothing.
- `input-actions` - device-agnostic controls, action maps with priority
  contexts, dead zones/rescaling/inversion, optional per-binding `ramp`,
  layout-independent physical keys, two-button chords and N-ary chord specs,
  static conflict detection, binding queries for UIs, input buffering and
  tick-driven `wasPressed`/`wasReleased` state. No LWJGL/winit dependency;
  platform adapters feed abstract frames.
- **Input Map** - Godot-style versioned `config/input-map.json` v4 (contexts,
  actions, keyboard/physical-key/mouse/gamepad bindings, dead zones, ramp),
  runtime `rebind`/`addBinding`/`removeBinding`, sparse user `InputProfile` v2
  overrides and atomic `InputSettingsStore` persistence. Native clients load the
  same schema, accept `physicalKey` bindings, resolve keyboard/mouse/gamepad,
  expose a rebinding panel, support runtime context enablement
  (`set_context_enabled`, `push_contexts`/`pop_contexts`) with descending
  priority context ownership, and route pointer/wheel/keyboard events through
  `input_router.rs` (priority UI → gizmo → scene picking → HUD → camera;
  right-click `context_menu` vs orbit drag threshold; focus loss clears held
  input).
- `godot-migrate` - one-command Godot 3.x/4.x `project.godot` import: converts
  keyboard, gamepad button/axis and mouse actions into the canonical
  `oncraft.input-map` v4 document, validates it through `InputMap`, and writes a
  deterministic migration report with an asset inventory, a `.tscn` scene/node
  inventory (`--no-scenes` to skip) and space-RPG action suggestions. Optional
  `--godot <exe>` runs an installed Godot 4.x headlessly with a bundled
  `GLTFDocument` helper to export `.tscn` scenes to `.glb` plus a deterministic
  manifest (`--export-dir`, default `godot-export` next to `--out`);
  `--analyze-scripts` / `--gdtoolkit-python` add an advisory GDScript AST
  inventory via an installed Python 3.11+ `gdtoolkit` (never transpiles,
  executes, bundles or downloads Godot/Python/`gdtoolkit`). CLI:
  `oncraft-godot-migrate`.
- `lua-scripting` - sandboxed LuaJ for gameplay/modding: no os/io/package/debug,
  deterministic RNG/tick, per-call isolation, instruction budget, bounded logs
  and typed host snapshots. Scripts submit allowlisted commands; they never
  mutate engine state directly.
- `lua-game-bridge` - deterministic Lua to `NetworkWorld` loop: read-only
  snapshot, allowlist `thrust`/`turn`/`brake`, exactly-once apply per tick,
  command records/versioning and checksummed demo.
- `world-db` / `pocket-worlds` - SQLite pocket-world persistence with versioned
  schema, ordered cells/entities/commands and exact ECS snapshot restore through
  `ecs-save`. Persistence only; simulation, replay and command log stay
  authoritative.
- `procgen` - deterministic SplitMix64 streams and stable string/fork seeding,
  Fisher-Yates shuffle/sampling, weighted tables with count ranges and a
  seeded dungeon generator (rectangle/round/L-shaped rooms, corridors, doors,
  guaranteed connectivity). Save/replay reproducibility is versioned by
  `Procgen.VERSION`.
- `behavior-tree` - deterministic tick-based behavior trees: sequence/selector
  with resume/restart policies, parallel thresholds, inverter/repeat/retry/
  cooldown/timeout/guard decorators, a typed blackboard, reset/abort semantics
  and bounded traces. No wall clock or RNG.
- `steering` - deterministic local movement: seek/flee/arrive/pursue/evade,
  wander with explicit state, separation/alignment/cohesion, circle obstacle
  avoidance, path following, weighted blending with force clamp and a fixed-step
  world. Complements `pathfinding` global routes.
- `turn-scheduler` - deterministic turn/round scheduling for turn-based genres:
  initiative order with stable ids, side alternation, interrupts, explicit
  START/ACTION/END phases, action points, timed status effects, skip/delay/stun
  and a monotonic event log. Scheduling only; no combat rules.
- `card-core` - deterministic card/deck/zones foundation: library/hand/discard/
  exile/play plus custom zones, seeded shuffle/draw/mill/reshuffle, hand limits,
  one-zone invariants, visibility-filtered snapshots and event log. Rules,
  effects and targeting are caller-owned.
- `world-streaming` - deterministic streaming coordinator for large worlds:
  cell rings, LOD bands with hysteresis, per-tick load/unload budgets, prediction
  from camera velocity, pin/unpin, retries, stale-request cancellation, stable
  events/stats and a caller-owned `CellSource` boundary. Real OCPK/terrain/GPU IO
  is intentionally outside the module.
- `world-streaming-ocpk` - OCPK v1 cell adapter: canonical
  `cell/<x>/<z>/lod<lod>` ids, `CellPayload` v1, a caller-driven `CellSource`
  with a per-poll load budget, pack writer and a headless CLI demo over
  `WorldStreamer`. Reads real pack bytes; GPU/terrain upload is the next layer.
- `oncraft-render-streaming` (Rust) - cell streaming over OCPK and GPU
  residency: parses cell payloads, acquires one `GpuAssetCache` lease per
  referenced asset, holds handles/leases while resident, rolls back on failure,
  unloads and releases everything deterministically, with a CLI and budgets.
- `destruction-core` + `destruction-jolt` - deterministic damage and breakable
  parts: a part graph with armor/criticality, damage distribution, detach
  cascades, bounded plastic deformation proxy, FIFO events, Jolt fixed
  constraints, contact relative-speed to impact conversion and reset. Parts fly
  free as rigid bodies; this is not soft-body mesh deformation.

### Renderer (`render-client-rs`)

| Area | Implemented |
|---|---|
| Render graph | Ordered nodes, transient/external resources, validation, GPU timestamp markers |
| PBR | Cook–Torrance metallic/roughness, directional light, IBL, normal maps, `normalScale`/`occlusionStrength`/emissive/`doubleSided` on imported models |
| Shadows | 4-cascade CSM, shared map for PBR/terrain/vegetation/skinned, per-cascade caster culling, self-shadows |
| HDR | `Rgba16Float`, ACES tonemap, bloom, SSAO + blur/composite |
| Terrain | 16 km world, LOD chunks, splat textures, normal maps, self-shadowing, fog |
| Vegetation | Alpha-card grass, 4 natural variants, density, cell cache, LOD, CSM, opt-in GPU culling |
| Culling / LOD | Deterministic CPU frustum culling for vegetation, PBR instances and ships; distance LOD bands, per-pass stats, near shadow-caster retention; opt-in GPU culling for vegetation and PBR instanced batches with compact instance buffers and indexed-indirect draws; opt-in Hi-Z occlusion for vegetation and PBR with a previous-frame depth pyramid and optional camera reprojection |
| Skinning | GPU linear blend skinning, 4 influences / 128 joints per draw, full PBR direct light with five glTF texture slots, `normalScale`/`occlusionStrength`/`emissiveStrength`/`doubleSided`/alpha modes, opaque/mask/transparent skinning paths, shared CSM casting/sampling, flow-keyed depth prepass and motion vectors, sRGB and HDR targets; additive `RenderSkinnedEntity` JSON v1 + binary v2 channel with two-bone `BAR`/`CAPSULE` meshes and an animated `BAR` demo |
| Water | Depth-aware refraction/foam, SSR/reflection, graded LOD rings |
| Sky | Atmosphere, aerial perspective/fog, star field, clouds |
| Particles | Opt-in GPU billboards, additive/alpha, soft depth fade, HDR; data-driven `RenderSnapshot.particleEmitters` with JSON `oncraft.particle-preset` v1 presets, deterministic stateless spawning, LOD/budget and bone/entity/model-scene attachments |
| Anti-aliasing | FXAA and camera-only TAA with history, neighborhood clamp and reset rules |
| Motion | Opt-in depth prepass and per-object PBR + skinned motion vectors feeding TAA |
| Generic entities | Additive `RenderEntity` BOX/SPHERE/CAPSULE channel with ORBIT/CHASE camera for non-space scenes |
| Camera projection | Perspective default; additive orthographic (`projection: ORTHOGRAPHIC`, `orthoHalfHeight`) and `Map2dCamera` helper for 2D/isometric scenes |
| Imported models | `--model-scene <GLB|glTF|JSON|OCPK>` imported or cooked glTF scene with five glTF PBR texture slots, material overrides (`oncraft.model-material-overrides` v1, scope by material/draw/`modelId`), glTF alpha modes and `doubleSided`, `--model-clip` with 0.18 s crossfade (`[`/`]`), `--attach <bone>=<file>`, bounds-fit camera and a headless inspector (including named `--model` via `--snapshot`); `--model <id>=<path>` assets driven by the additive `RenderSnapshot.modelInstances` channel: one GPU upload per model, grouping by `modelId`, tint/emissive, per-instance transforms; `oncraft.scene-edit` v2 editor with mouse picking, translate/rotate/scale gizmos, base SHA-256 and `--bake-scene`; no LOD or custom shaders |
| World units | `f64` world positions, camera-relative `f32` rendering, floating origin; 16 km rebase delta < 0.01 px |
| Performance | Per-pass GPU timings, p50/p95 CPU/GPU budgets, acceptance scenes |
| Scene preview | Headless `oncraft-scene-preview` CLI: SceneDocument v1 → PNG with deterministic camera, terrain/water/lighting/sky and entity markers; one-shot or persistent `--session` protocol v1 (PNG) and additive v2 (top-down RGBA8 raw frames, SHA-256, camera-only delta, `sceneRevision`, revision-based cancel/stale-frame dropping) |
| Debug UI | Opt-in egui inspector composited in the main wgpu window via a narrow overlay hook: FPS/GPU stats, snapshot/connection panels, file picker/hot reload; second-window fallback |

### Native model-scene viewer and editor

`oncraft-native --model-scene` opens imported glTF/GLB, cooked JSON or OCPK
scenes without the Kotlin bridge:

- GPU-skinned glTF clips with `--model-clip <name|N|none>`; `[`/`]` cycle
  clips, Space pauses and R restarts. `--attach <bone>=<file>` parents an
  imported model to a skeleton node and is repeatable.
- `--material-overrides <file>` (`oncraft.model-material-overrides` v1) patches
  full PBR material parameters, alpha mode/cutoff and sidedness by material,
  draw or named-model `modelId` scope (including `attach:N` attachments and
  skinned materials). glTF `OPAQUE`/`MASK`/`BLEND` are supported on static and
  skinned draws; `KHR_materials_transmission` is approximated with alpha
  blending (no refraction pass). All five glTF PBR texture slots (base colour,
  metallic-roughness, normal, occlusion, emissive) upload per material with
  `normalScale`, `occlusionStrength`, `emissiveStrength` and `doubleSided`.
- LMB selects a draw or named instance; `1`/`2`/`3` switch translate, rotate
  and scale; axis/ring gizmos, arrow keys and PageUp/PageDown nudge (Shift x10,
  Alt x0.1), `F` focuses and Home resets. RMB orbits, MMB pans, wheel zooms.
- `--export-scene <file>` sets the Ctrl+S target; edits persist as
  `oncraft.scene-edit` v2 with the base asset SHA-256. A stale base is rejected
  unless `--ignore-scene-hash` is passed.
- `--ui-document <file> [--ui-screen <id>]` renders a versioned
  `oncraft.ui-document` overlay (v1/v2 still load; the current loader uses v3)
  with anchored/clamped windows, nested panels, lists, buttons, tooltips,
  clickable PNGs, palette themes and v3 `maxHeight`, `scrollable`, `collapsible`,
  `modal` and `zIndex` windows. Geometry and clickable regions use logical HUD
  pixels; clipped/scrollable content is clipped for both drawing and hit-testing.
- `--bake-scene <out>` flattens edited draw matrices into geometry and writes a
  standalone cooked `.json` bundle or `.ocpk` pack (atomic write, SHA-256 stats,
  textures and animations preserved). Skinned/animated edits are rejected.

See [docs/MODEL-SCENE-RUNTIME.md](docs/MODEL-SCENE-RUNTIME.md) and
[docs/UI-DOCUMENT.md](docs/UI-DOCUMENT.md).

### Physics

- `physics` — deterministic 2D physics (float32, cross-machine determinism tests).
- `physics-jolt` — opt-in 3D backend using **Jolt Physics 8.0.0** through Jolt JNI.
  Rigid bodies, box/sphere/capsule/plane/convex-hull shapes, collision layers,
  CCD, impulses/forces, raycasts, contact begin/end events and a fixed-step
  accumulator with single-threaded job execution.
  - Native library: Windows x86-64, `ReleaseSp` classifier, loaded via
    `snaploader`.
  - Deterministic on the same binary/platform/build/worker count; bit-exact
    results across platforms are not promised.
  - Character controllers, vehicles, joints and soft bodies are follow-up work.
- `physics-jolt` race foundation - Jolt `VehicleConstraint` +
  `WheeledVehicleController`, chassis/wheel setup, throttle/steer/brake,
  track boundaries/obstacles, checkpoint order, lap progress and a deterministic
  fixed-step `RaceSimulation`.

### Telemetry

- `forza-telemetry` - Forza Data Out parser (324-byte packets), JSONL session
  reader and UDP recorder, deterministic physics estimator (power, torque,
  gears, wheel radius, grip, brakes) and `ForzaCarPreset` v1.
- `JoltPresetMapper` converts a preset into a `physics-jolt` wheeled-vehicle
  config; the race demo loads one with `-Doncraft.race.preset=<json>`.
- A recorded Forza Horizon sprint is reduced to
  `config/forza-superbee.preset.json` (1970 Dodge Super Bee, A/700/AWD). Raw
  telemetry and session logs are not part of the public export.

### Animation

- `animation-core` - deterministic CPU skeletal animation: validated bone
  hierarchies, TRS transforms, keyed clips with loop/clamp sampling, shortest-path
  slerp, a playback player, normalized two-clip blending and a state machine with
  typed parameters, conditions, priorities and crossfades.
- `animation-format` - versioned JSON v1 for skeletons, clips and state-machine
  graphs: explicit units, canonical field/channel/key order, finite-number validation
  and round-trip fixtures. Jackson stays out of `animation-core`.
- Pure Kotlin/JVM; no wall clock, RNG, GPU or native dependencies. The renderer
  consumes an additive `RenderSkinnedEntity` channel in JSON v1 and binary v2
  (two-bone `BAR`/`CAPSULE` procedural meshes). The native client also plays
  imported glTF skins and clips with GPU skinning, per-instance transform/tint,
  per-instance clip/time crossfades, bone attachments and `--model-state-machine`
  playback. Morph targets, IK and blend trees are follow-up work.
- See [`docs/ANIMATION.md`](docs/ANIMATION.md) for conventions and limits.

### Assets

- `asset-pipeline` — SHA-256 content manifest, PNG import, cache and hot reload.
- **OCPK v1** cooked packs: deterministic sorted index, 64-byte header,
  64-byte payload alignment, per-entry SHA-256, atomic write.
- `oncraft-asset` (Rust) - zero-`unsafe` reader with borrowed payloads,
  generational handles, refcounts, LRU byte budget, positional streaming reads,
  atomic pack hot reload and a caller-driven watcher.
- `oncraft-render-assets` (Rust) - deterministic GPU residency over
  `AssetStore`: generation-aware leases, byte budget with LRU eviction, PNG to
  `Rgba8UnormSrgb` texture upload, KTX2 parsing/upload (RGBA8, BC7, BC5, BC3,
  BC4, BC6H; mips/layers/cubemaps; BC feature-gated), model/raw buffers and
  retirement of changed or removed pack entries through `SwapReport`. A
  caller-driven `ResidencyWatcher` couples `PackWatcher` polling to GPU
  retirement, and the `oncraft-asset-gpu` CLI lists, uploads and polls OCPK
  packs headlessly.
- `oncraft-render-import` (Rust) - deterministic glTF/GLB import: nodes,
  meshes, core PBR materials, PNG/JPEG/WebP textures, KTX2 pass-through,
  skins, TRS/morph-weight animations, cameras and `KHR_lights_punctual`.
  meshopt vertex-cache/fetch optimization and LOD generation; stable JSON and
  content-addressed texture blobs. `--ocpk` cooks the scene and textures into
  an OCPK v1 pack through `oncraft-render-pack`; `--ktx2` encodes textures with
  `basis-universal` (MIT/Apache) and the `ktx2` crate into BC7 KTX2.
- `oncraft-native --model-scene` (Rust) - renders an imported glTF/GLB, cooked
  JSON or OCPK scene: TRS node world matrices, conservative bounds framing,
  one-shot GPU mesh/texture upload, directional-lit metallic/roughness shading
  in the shared depth target, GPU-skinned clips with bone attachments, material
  overrides and a headless inspector for CI. LOD and the full material graph
  remain follow-up work.
- `oncraft-render-pack` (Rust) - deterministic OCPK v1 writer: sorted ids,
  per-entry SHA-256, 64-byte alignment, atomic replace and `AssetStore`
  round-trip. It is independent of the reader implementation.
- Kotlin writer + Rust reader share committed cross-language fixtures.

### Scene and prefab authoring

- `scene-model` — versioned `SceneDocument` v1, separate from `GameSave` v1:
  flat entities with `parentId`/`order`, typed property bags, asset refs,
  canonical ordering, validation codes, atomic save and a migration hook.
- Scene reflection metadata — descriptors for `transform`, `terrain`, `water`,
  `vegetation`, `lighting` and `sky` with types, defaults, ranges, enums,
  read/write capability and inspector groups.
- `ScenePrefab` v1 — typed parameters, bindings, single-root entities and
  deterministic instantiation with stable ids, parent remapping, transform
  composition and explicit-override precedence. Nested prefabs are rejected in v1.
- `oncraft.scene-edit` v2 — versioned JSON overlay for the native imported-scene
  editor: per-draw matrices, optional material overrides, base asset path and
  SHA-256. v1 documents without a hash still load; a mismatched base is an error
  unless `--ignore-scene-hash` is passed.
- `--bake-scene` — flattens edited static draw matrices into pivot-relative
  geometry (including shear/mirror with corrected winding) and writes a
  standalone cooked JSON bundle with `textures/`, or an OCPK v1 pack, preserving
  untouched nodes, materials, skins and animations. Skinned/animated edits and
  nodes inside a skin joint chain are rejected.

### Render protocol

- **Schema v1 (default)** — JSON Lines over loopback TCP, typed
  snapshots/deltas/commands/acks/errors, `RENDER_SCHEMA_VERSION = 1`.
- **Schema v2 (opt-in binary)** - protobuf `RenderEnvelope` in
  `"OC2\0" + u32 big-endian length` frames, 8 MiB limit. Supports snapshots,
  deltas, commands, acks, errors and a client hello; preserves `renderOrigin` and
  `spaceUnit`. `skinnedEntities` is carried in both JSON v1 and binary v2.
- Kotlin bridge modes: `json` (default), `binary`, `dual` (starts JSON, switches
  a connection after its first binary frame).
- Rust client modes: `json`, `binary`, `auto`; JSON remains the default.
- Per-connection metrics: messages/bytes in/out, decode/encode errors, effective
  protocol and last message type.
- Additive JSON v1 fields (with matching binary v2 where present) include
  optional camera projection (`projection`, `orthoHalfHeight`), optional
  `raceHud` (phase, speed, lap/checkpoint, position, countdown/lap times) and
  resolved rich-text segments (`richTitle`/`richSpeaker`/`richBody`/`richText`/
  `richObjective` with `text`/`token`/`bold`; also on the binary `RenderEnvelope`).
  Defaults and `null` values are omitted so legacy payloads stay byte-identical;
  flat strings keep the resolved plain text and unknown tokens degrade to plain.

### Network protocol

- `net-protocol` - transport-agnostic schema v1: versioned envelopes, client
  hello/welcome, ready, generic input frames with opaque commands, snapshots with
  SHA-256 checksums, acknowledgements and disconnect.
- Deterministic synchronous `NetSession` with handshake, duplicate/out-of-order
  sequence rejection, session/role validation, checked tick arithmetic and an
  in-memory loopback transport. No sockets, threads, auth or gameplay integration
  yet; JSON only.
- `net-mode` - TCP network mode (loopback by default, LAN bind) with `u32`
  length-prefixed JSON frames, daemon reader/writer threads and a
  host-authoritative fixed-step world for up to 8 players. The host applies
  inputs in stable player/sequence order, acks accepted frames and broadcasts
  canonical snapshots; reconnect grace, an opt-in inbound rate limit and idle
  expiry keep players alive without a dedicated server. Headless demo:
  `.\play-net.bat` or
  `.\gradlew.bat :net-mode:run --args="--ticks 120 --clients 2"`.
- `net-render-demo` - visible network mode: maps canonical `WorldSnapshot`
  players to `RenderSnapshot` entities and a CHASE camera, serves the existing
  render TCP transport, and runs host + local client + optional bots in one
  process. Launch: `.\play-net-render.bat`; smoke:
  `.\play-net-render.bat -SmokeTest` (`system=net-demo`, `entities`, `CHASE`).
  The native window is playable: W/S throttle, A/D steer, Space handbrake and R
  reset are sent as `SET_VEHICLE_INPUT` over render TCP and mapped to generic
  `thrust`/`turn`/`brake` `NetCommand`s with bounded coalescing. Headless smoke
  stays read-only.
- `net-prediction` - client-side prediction/reconciliation foundation for the
  deterministic `NetworkWorld`: bounded per-tick history, replay of
  unacknowledged input, idempotent duplicate/old snapshot handling, error
  metrics and a socket-free latency/loss demo.
- `net-tls` - optional JDK JSSE transport: PKCS12/JKS keystores, TLS 1.2/1.3,
  hostname verification, framed TLS sockets, optional client auth and a
  shared-secret `clientHello` token (`AUTH_REQUIRED`/`AUTH_FAILED`). Plaintext
  remains the default and its frames are unchanged.
- `net-discovery` - optional UDP room announcements with a bounded listener.
  Discovery is unauthenticated and spoofable, carries no secrets or world state
  and never replaces TLS/auth.
- The visible net-render demo can enable it with `--prediction` and simulate
  snapshot latency with `--prediction-delay-ticks N`; the local player is
  rendered from prediction, remote players from the newest snapshot.
- `--interpolation-delay-ticks N` additionally enables deterministic remote
  interpolation: bounded per-player snapshot history, linear position/velocity,
  wrap-safe heading and a caller-chosen render tick. Local prediction is
  unchanged; missing/stale history clamps instead of extrapolating.

### AI runtime

- `ai-core` - model-agnostic neural/AI runtime boundary: typed requests and
  responses, conversations with deterministic truncation, validated tool
  definitions with an allowlist, a bounded tool-calling orchestrator and a
  repeatable offline `DeterministicAiRuntime` fallback. No model is bundled and
  no HTTP/native inference dependency is pulled in; adapters such as
  OpenAI-compatible HTTP, ONNX Runtime or llama.cpp implement `AiRuntime`
  separately. See [`docs/AI-CORE.md`](docs/AI-CORE.md).
- `ai-openai` - OpenAI-compatible Chat Completions adapter on the JDK
  `HttpClient`: deterministic request encoding, tool definitions and replay,
  response/finish-reason mapping, SSE streaming, bounded response bodies,
  request/connect timeouts and redacted stable error codes. Tests use a local
  loopback HTTP server only. See [`docs/AI-OPENAI.md`](docs/AI-OPENAI.md).
- `ai-onnx` - CPU-only ONNX Runtime foundation: load models from Path/byte[],
  typed FLOAT/INT64/INT32/BOOL tensors, input/output metadata, serialized `run`
  and stable error codes. No tokenizer, network or GPU providers yet.

## Repository map

| Path | Role |
|---|---|
| `core`, `i18n`, `tick-model`, `save-model`, `replay-model` | Results, time, persistence and replay contracts |
| `engine-core` | Plugins, typed services, phases and deterministic schedules |
| `ecs-core` | Deterministic entities, typed components, stable queries and deferred commands |
| `ecs-save` | Versioned JSON snapshot/restore for ECS worlds with typed codecs |
| `mode-runtime` | Scoped ECS/event runtime modes with render publication gates |
| `world-db` | SQLite pocket worlds: cells, ECS snapshots and caller-owned command journal |
| `pocket-worlds` | World-db + ECS-save repository with exact restore and checksummed demo |
| `template-demo` | Copyable deterministic ECS + pocket-world + render snapshot starter |
| `pathfinding` | Grid/hex/graph A*, flow fields and path smoothing |
| `input-actions` | Device-agnostic action mapping, physical keys, contexts, ramp, buffering and chords |
| `godot-migrate` | Godot 3.x/4.x `project.godot` + `.tscn` inventory, migration report, optional headless GLB export and GDScript analysis |
| `lua-scripting` | Sandboxed deterministic Lua, host snapshots and command allowlist |
| `lua-game-bridge` | Lua commands to NetworkWorld with exactly-once tick application |
| `procgen` | Seeded RNG streams, weighted tables and a deterministic dungeon generator |
| `behavior-tree` | Deterministic tick-based NPC/agent decision trees with typed blackboard |
| `steering` | Local steering, boids, obstacle avoidance and path following |
| `turn-scheduler` | Deterministic initiative, rounds, phases, action points and timed effects |
| `card-core` | Deterministic card zones, seeded shuffle/draw/reshuffle and visibility |
| `world-streaming` | Deterministic cell/LOD coordinator with budgets, prediction and pinning |
| `world-streaming-ocpk` | OCPK v1 cell source, payload format and headless streaming demo |
| `destruction-core`, `destruction-jolt` | Damage graph, detach cascades and Jolt breakable parts |
| `destruction-demo` | Visible breakable-assembly slice: Jolt to render entities to native window |
| `physics`, `physics-jolt` | Deterministic 2D physics and opt-in Jolt 3D backend |
| `animation-core` | Deterministic CPU skeletal animation, clip sampling and blending |
| `animation-format` | Versioned JSON skeleton/clip format with canonical writer and reader |
| `forza-telemetry` | Forza Data Out parser, session recorder, physics estimator and Jolt preset mapper |
| `packaging` | Deterministic portable Windows race-demo archive with manifest, launcher and bundled jlink runtime |
| `race-demo`, `race-rules` | Runnable Jolt race slice; tick-based countdown, lap timing, standings and waypoint AI |
| `rpg-demo` | Original first-person RPG vertical slice with additive `SET_RPG_INPUT` / `rpgHud` |
| `asset-pipeline` | Content manifest, PNG import, cache, OCPK v1 writer/reader |
| `scene-model` | SceneDocument v1, prefabs, validation and reflection metadata |
| `*-model` / `*-engine` | Domain: entity, ship, galaxy, combat, activity, dialogue, market, inventory, social, reputation, stat |
| `slices-*`, `session-api` | Bootstrap layers and the `FlightSession` boundary |
| `render-api`, `render-bridge`, `render-protocol-v2` | Versioned render contract, TCP bridge and opt-in binary transport |
| `net-protocol` | Versioned transport-agnostic network envelopes and deterministic loopback session |
| `net-mode` | TCP host-authoritative network mode (loopback/LAN), reconnect grace, rate limit and headless demo |
| `net-prediction` | Client-side prediction/reconciliation, bounded history and socket-free demo |
| `net-tls` | Optional JDK TLS transport and shared-secret authentication |
| `net-discovery` | Optional UDP LAN room announcements and bounded listener |
| `net-render-demo` | Playable network mode: snapshots to render snapshots, render TCP, native input |
| `ai-core` | Provider-neutral AI runtime, conversations, tools, orchestration and offline fallback |
| `ai-openai` | OpenAI-compatible Chat Completions adapter with tools, SSE streaming and safe errors |
| `ai-onnx` | CPU-only ONNX Runtime tensor/session foundation |
| `render-client-rs` | Rust + wgpu render client, OCPK asset reader, scene preview and GPU probes |
| `render-client-rs/crates/render-report` | Deterministic headless acceptance report and same-adapter golden frames |
| `render-client-rs/crates/render-assets` | GPU residency, leases and pack-swap retirement over OCPK assets |
| `render-client-rs/crates/render-streaming` | OCPK cell streaming, GPU asset leases and deterministic unload |
| `render-client-rs/crates/render-import` | Deterministic glTF/GLB import, image decode and meshopt LOD |
| `render-client-rs/crates/render-pack` | Deterministic OCPK v1 writer and glTF cook bridge |
| `render-client-rs/crates/basis-encode` | UASTC/BC7 KTX2 texture encoding over basis-universal |
| `audio-engine` | Audio facade and no-op fallback |
| `audio-openal` | OpenAL backend, WAV/OGG + native MP3/FLAC decoders |

## Runnable race demo

A content-free FlatOut-style vertical slice is included: Jolt wheeled vehicle,
a deterministic 120x80 m track with walls/obstacles/checkpoints, fixed 60 Hz
simulation, render entities and a chase camera.

```powershell
.\play-race.bat
.\play-race.bat -SmokeTest
```

Controls: `W/S` throttle, `A/D` steer, `Space` handbrake, `R` reset. The demo
uses JSON Lines (entities, camera and skinned entities are not yet part of binary
v2). It requires the Jolt native library, currently Windows x86-64.
Pressing `R` resets the player and bots to their grid poses and restarts the
race session with a fresh countdown.

Snapshots carry an optional additive `raceHud` (phase, speed, lap/checkpoint,
position, countdown and lap times) that the native client renders as a race HUD;
legacy payloads without it omit the field. Optional local-only truck/world
models, manifests and `oncraft.race-car` v1 specs can be supplied through the
`--model`/`-Truck*`/`-World*` flags documented in `play-race.bat`; no car or
world assets are shipped, and with none configured the snapshot stays
content-free.

Race rules live in `race-rules`: tick-based countdown, lap detection, last/best
lap, finish and deterministic standings, plus a pure `WaypointDriver`. The demo
can run up to three ghost AI opponents (no car-vs-car collision) with
`-Doncraft.race.bots=N`; the default `0` keeps the original one-car snapshot
composition.

The opt-in GPU-skinning slice adds one animated two-bone `BAR` near the start,
fed through the additive `RenderSkinnedEntity` channel (JSON v1 and binary v2):

```powershell
.\play-skinned.bat
.\play-skinned.bat -SmokeTest
```

Normal `play-race.bat` remains byte-compatible: the skinned channel is empty and
the native client takes the old render path.

The telemetry-derived preset runs through the same launcher with a preset path:

```powershell
.\play-forza.bat
.\play-forza.bat -SmokeTest
```

It loads `config/forza-superbee.preset.json`: 1970 Dodge Super Bee (A/700/AWD),
1720 kg, 942 hp, 6 gears. Power, torque, gear ratios, grip and brakes are
telemetry-derived; mass, drag area and max steer are explicit manual overrides
because the recorded sprint did not excite those fits enough. The preset carries
warnings describing that split.

## Runnable RPG demo

An original first-person RPG vertical slice lives in `rpg-demo` with no
third-party content or assets:

```powershell
.\play-rpg.bat
.\play-rpg.bat -SmokeTest
```

The slice runs from the Cinderwatch escape through the Thornvale valley and
Gloamfang ambush to the Alderwatch Spear Gate. Snapshots carry the additive
schema-v1 `rpgHud` field (location, phase, health/magicka/stamina, compass,
quest tracker and prompts) and input uses additive `SET_RPG_INPUT` commands.
The native `--rpg` mode renders the HUD overlay and an original client-local
sword/focus PBR viewmodel. See [docs/RPG.md](docs/RPG.md) and
[docs/RUNNING-NATIVE.md](docs/RUNNING-NATIVE.md).

## Runnable destruction demo

A visible breakable-assembly slice is included: a deterministic 10-part Jolt
assembly, scripted impulses in authored order, detach and reset, mapped to
`RenderSnapshot` entities and served over the normal render TCP transport.

```powershell
.\play-destruction.bat
.\play-destruction.bat -SmokeTest
```

The demo is presentation-only: no manual controls, HUD, debris particles or
mesh deformation. It is the end-to-end check for `destruction-core` +
`destruction-jolt`, not a production car asset. See
[`docs/DESTRUCTION-DEMO.md`](docs/DESTRUCTION-DEMO.md).

### IRON YARD demolition derby

```powershell
.\play-iron-yard.bat
.\play-iron-yard.bat -SmokeTest
```

`play-iron-yard.bat` runs the deterministic Derby Six demolition derby simulation
and converted `IYS1` arena scene on the native wgpu client (`--iron-yard`), with
garage tuning meshes, body-panel crumple, clickable garage/lab HUD and `ironYardHud` telemetry. Controls and
contract: [docs/IRON-YARD.md](docs/IRON-YARD.md).

### Portable package

`.\gradlew.bat :packaging:distZip` builds a deterministic Windows x86-64 zip
containing the race-demo distribution, a minimal jlink Java runtime image
(`runtime/`, generated by `:packaging:buildRuntimeImage` from the host JDK with
`jdeps` + `jlink`), the release `oncraft-native.exe`, the preset and a
self-contained launcher:

```text
packaging/build/distributions/oncraft-race-demo-<version>-windows-x64.zip
```

The archive includes a sorted `manifest.sha256`, fixed ZIP timestamps, the
bundled OpenJDK license/notice files (`runtime/NOTICE`, `runtime/legal/<module>/`,
`licenses/OPENJDK-RUNTIME-NOTICE.txt`) and a `play-forza.bat` that works after
extraction anywhere on disk. Build requires Rust/cargo and a full JDK 17+ with
`jlink`/`jdeps`; the extracted package runs without an external JDK (the launcher
falls back to a host JDK 17+ if `runtime/` is removed). `.\gradlew.bat
:packaging:test` validates archive layout, hashes, runtime layout and launcher
paths without a GPU. The bundled runtime is an unmodified OpenJDK build under
GPL-2.0-only WITH Classpath-exception-2.0 and is a scoped exception, not an
OnCraft dependency; see [docs/LICENSING.md](docs/LICENSING.md) and
[docs/THIRD-PARTY.md](docs/THIRD-PARTY.md).

## Build and test

Prerequisites: JDK 17+, Gradle wrapper, Rust toolchain, and a Vulkan/DX12-capable
GPU for GPU probes. CI runs on Windows.

Kotlin engine:

```powershell
.\gradlew.bat build
```

Targeted module tests are faster while developing; see **Quick start** above.
`render-schema/` is a code generation workspace (protobuf + Kotlin/Rust
round-trip harness), not a Gradle engine module.

Rust renderer:

```bash
cargo test --manifest-path render-client-rs/Cargo.toml
cargo test --manifest-path render-schema/rust/Cargo.toml
```

Jolt native smoke tests (Windows x86-64):

```powershell
.\gradlew.bat :physics-jolt:test
```

### Headless scene preview

`oncraft-scene-preview` renders a versioned `SceneDocument` v1 to a PNG without a
window or GPU surface. It is the renderer behind the editor viewport and can be
used for CI previews or asset review:

```bash
cargo run --manifest-path render-client-rs/Cargo.toml -p oncraft-scene-preview -- \
  --scene scene.json --out preview.png --width 1280 --height 720 \
  --camera 0,40,96,45,28
```

`--scene -` reads the document from stdin. Exit codes: `0` success, `2` usage,
`3` scene error, `4` render/IO error. The preview subset covers lighting, sky,
terrain, water and transform-composed entity markers; unsupported components are
reported on stderr rather than faked.

The same binary has a persistent session mode for live editor viewports:
`--session` reads one JSON request per line from stdin and writes one response
per line, reusing a single wgpu device and offscreen targets. Camera-only updates
reuse the parsed scene; a changed scene rebuilds it. Requests can set
`inlinePng: true` to receive a base64 PNG in the response instead of writing a
temporary file; inline frames are capped at 4096 px per axis and 32 MiB per PNG,
while larger frames use `outputPath`. See
[docs/SCENE_PREVIEW.md](docs/SCENE_PREVIEW.md) for the v1 request/response
schema, error codes and reuse contract.

### GPU probes

GPU probes are opt-in and run serially. Use a larger stack for the shared-shadow
probe:

```powershell
$env:RUST_MIN_STACK = "33554432"
cargo test --manifest-path render-client-rs/Cargo.toml -p oncraft-wgpu-renderer `
  --test terrain_gpu_probe -- --ignored --nocapture --test-threads=1
cargo test --manifest-path render-client-rs/Cargo.toml -p oncraft-wgpu-renderer `
  --test motion_gpu_probe -- --ignored --nocapture --test-threads=1
cargo test --manifest-path render-client-rs/Cargo.toml -p oncraft-wgpu-renderer `
  --test acceptance_scenes -- --ignored --nocapture --test-threads=1
```

`render-client-rs/run-gpu-probes.ps1` runs the probe set. See
[`render-client-rs/ACCEPTANCE.md`](render-client-rs/ACCEPTANCE.md) for scene
coverage and [`render-schema/README.md`](render-schema/README.md) for the wire
contract.

### Render report and golden frames

`oncraft-render-report` renders the acceptance scenes headlessly and emits a
deterministic JSON report with CPU submit and GPU p50/p95 timings, draw/instance
counts and budget checks:

```powershell
cargo run --manifest-path render-client-rs/Cargo.toml -p oncraft-render-report -- `
  --scene all --frames 120 --warmup 20 --width 1280 --height 720 --out report.json
```

Optional `--golden-dir` writes one PNG per scene plus a `golden.json` SHA-256
manifest. `--check-golden` compares digests only on the same backend/adapter and
otherwise reports `skipped`; cross-adapter pixel equality is intentionally not a
CI gate. See
[`render-client-rs/crates/render-report/README.md`](render-client-rs/crates/render-report/README.md)
for the schema, exit codes and limitations.

### Public export

Game content, the editor UI, internal design documents and save files are not
part of this repository. A handful of audio/model asset tests are marked
`#[ignore]` because they require private game content. The render bridge and the
Rust client remain separate processes.

## Working with the engine

### Contracts and boundaries

- Kotlin remains authoritative for simulation, save/replay and gameplay commands.
- The renderer consumes versioned DTOs only; domain types never cross render TCP.
- JSON schema v1 and save/replay v1 are the stable contracts. Binary schema v2
  is opt-in and additive.
- The ECS, pathfinding, procgen, behavior tree, steering, turn scheduler,
  card core, input actions and AI runtime are additive modules. They do not
  replace slices, `FlightSession` or the deterministic game loop.
- Deterministic paths must not use wall clocks, `Random.Default`, hash-order
  iteration or parallel streams. Use seeded RNG and stable ordering.
- A repeated `commandId` must not apply its effect twice.
- GPU work stays on the thread that owns the device/queue; audio work stays on
  the audio thread.

### Adding a module

1. Read the closest module, its tests and the dated design document.
2. Add `include(":module")` to `settings.gradle.kts`.
3. Keep platform/UI/network dependencies out of pure gameplay modules.
4. Add focused tests and document the public contract in `docs/`.
5. Run the module tests, then the dependent integration tests.
6. Preserve JSON defaults, version checks and save/replay compatibility.

### Renderer work

- `render-client-rs` is a Cargo workspace; the Kotlin build never invokes it.
- `wgpu-renderer` owns the graph and passes; `native` owns the window and input;
  `render-assets` owns OCPK residency; `render-report` owns acceptance goldens.
- Kernel changes need `cargo test` plus `cargo fmt --check`. GPU probes are
  opt-in (`--ignored --nocapture`) and require a real adapter.
- Golden frames are same-adapter references, never a cross-adapter CI gate.

## Documentation

- [docs/INDEX.md](docs/INDEX.md) - public documentation map.
- [docs/CI.md](docs/CI.md) - CI policy, changed-path filters and runner budget.
- [docs/ENGINE-PLUGINS.md](docs/ENGINE-PLUGINS.md), [docs/ECS-CORE.md](docs/ECS-CORE.md), [docs/ECS-SAVE.md](docs/ECS-SAVE.md), [docs/WORLD-STREAMING.md](docs/WORLD-STREAMING.md) - engine structure, persistence and streaming.
- [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md), [docs/SCENE_FORMAT.md](docs/SCENE_FORMAT.md), [docs/PREFAB_FORMAT.md](docs/PREFAB_FORMAT.md), [docs/WORLD-UNITS.md](docs/WORLD-UNITS.md) - save, scene/prefab and unit contracts.
- [docs/DESTRUCTION.md](docs/DESTRUCTION.md) - damage core and Jolt breakable parts.
- [docs/DESTRUCTION-DEMO.md](docs/DESTRUCTION-DEMO.md) - visible breakable-assembly demo.
- [docs/WORLD-STREAMING-OCPK.md](docs/WORLD-STREAMING-OCPK.md) - OCPK cell adapter and CLI.
- [docs/RENDER-STREAMING.md](docs/RENDER-STREAMING.md) - Rust cell streaming and GPU leases.
- [docs/WORLD-DB.md](docs/WORLD-DB.md) - SQLite pocket-world persistence.
- [docs/POCKET-WORLDS.md](docs/POCKET-WORLDS.md) - end-to-end pocket-world repository.
- [docs/TEMPLATE.md](docs/TEMPLATE.md) - copyable deterministic game template.
- [docs/LUA-SCRIPTING.md](docs/LUA-SCRIPTING.md) - sandboxed Lua and command boundary.
- [docs/LUA-GAME-BRIDGE.md](docs/LUA-GAME-BRIDGE.md) - Lua to NetworkWorld bridge.
- [docs/AUDIO-CODECS.md](docs/AUDIO-CODECS.md) - permissive codecs and optional LGPL isolation.
- [docs/GLTF-IMPORT.md](docs/GLTF-IMPORT.md) - glTF/GLB import and meshopt LOD.
- [docs/MODEL-SCENE-RUNTIME.md](docs/MODEL-SCENE-RUNTIME.md) - imported scenes, clips, attachments, material overrides, the editor, scene-edit v2 and standalone bake.
- [docs/UI-DOCUMENT.md](docs/UI-DOCUMENT.md) - versioned native UI overlay document.
- [docs/GODOT-MIGRATION.md](docs/GODOT-MIGRATION.md), [docs/GODOT-COMPATIBILITY.md](docs/GODOT-COMPATIBILITY.md) - Godot porting guide and gaps.
- [docs/GODOT-MIGRATION-TOOL.md](docs/GODOT-MIGRATION-TOOL.md) - one-command input migration.
- [docs/AI-GODOT-MIGRATION-PROMPTS.md](docs/AI-GODOT-MIGRATION-PROMPTS.md) - agent prompts for the port.
- [docs/KTX2.md](docs/KTX2.md) - KTX2 formats, upload and feature gating.
- [docs/PATHFINDING.md](docs/PATHFINDING.md), [docs/PROCGEN.md](docs/PROCGEN.md), [docs/BEHAVIOR-TREE.md](docs/BEHAVIOR-TREE.md), [docs/STEERING.md](docs/STEERING.md) - gameplay foundations.
- [docs/AI-CORE.md](docs/AI-CORE.md), [docs/AI-OPENAI.md](docs/AI-OPENAI.md) - AI runtime and adapter.
- [docs/AI-ONNX.md](docs/AI-ONNX.md) - CPU ONNX Runtime foundation.
- [docs/MODULE-CONSOLIDATION.md](docs/MODULE-CONSOLIDATION.md) - module graph audit and consolidation plan.
- [docs/NETWORK-MODE.md](docs/NETWORK-MODE.md), [docs/NET-RENDER.md](docs/NET-RENDER.md), [docs/NET-PREDICTION.md](docs/NET-PREDICTION.md) - networking and prediction.
- [docs/NET-TLS.md](docs/NET-TLS.md) - TLS and auth.
- [docs/RUNTIME-MODES.md](docs/RUNTIME-MODES.md) - scoped ECS/event modes.
- [docs/INPUT-MAP.md](docs/INPUT-MAP.md), [docs/INPUT-MAP-NATIVE.md](docs/INPUT-MAP-NATIVE.md) - input map and native rebinding.
- [docs/ANIMATION.md](docs/ANIMATION.md), [docs/SCENE_PREVIEW.md](docs/SCENE_PREVIEW.md) - animation and scene tooling.
- [docs/RPG.md](docs/RPG.md), [docs/RENDER-PARTICLES.md](docs/RENDER-PARTICLES.md) - RPG vertical slice and data-driven particles.
- [docs/DEBUG-UI.md](docs/DEBUG-UI.md) - native egui inspector, hot reload and stats.
- [docs/RENDER-HIZ-OCCLUSION.md](docs/RENDER-HIZ-OCCLUSION.md) - Hi-Z occlusion and reprojection.
- [docs/RENDER-AUDIT-2026-12-10.md](docs/RENDER-AUDIT-2026-12-10.md) - renderer clippy cleanup and audit.
- [docs/AUDIT-2026-12-10-FOUNDATIONS.md](docs/AUDIT-2026-12-10-FOUNDATIONS.md) - foundations audit, fixes and deferred items.

## Status

Active development. Schema v1 and save/replay v1 are the stable contracts.
Schema v2 binary transport is opt-in; the JSON path remains the default. New
engine capabilities are added as additive modules and versioned documents.

The native client now plays imported glTF/GLB scenes with GPU skinning, 0.18 s
clip crossfade, bone attachments, all five glTF PBR texture slots, material
overrides (including named `--model` targets), alpha modes and `doubleSided`.
It also has an input router with context/priority ownership, mouse picking, a
versioned `oncraft.ui-document` v3 overlay (collapsible/scrollable/modal
windows), play-in-editor translate/rotate/scale, orthographic camera projection,
`oncraft.scene-edit` v2 with base hashing, a standalone `--bake-scene` cook step
and a scene-preview session v2 raw RGBA8 protocol. The portable race-demo archive
bundles a jlink runtime, and Godot migration can optionally export scenes via an
installed Godot 4.x and analyze GDScript via an installed `gdtoolkit`.

The destruction/deformation subsystem now has a deterministic damage core and a
Jolt breakable-parts bridge. Visual mesh deformation, welding and production car
assets remain future work. World streaming now has a deterministic coordinator,
OCPK cell adapter and Rust GPU asset-leasing streamer; terrain/vegetation
streaming upload remains future work.

## License and attribution

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE).

If you use or redistribute this engine or a derivative work, keep the copyright
notice and the [NOTICE](NOTICE) file with the distribution so the author is
credited. Third-party components and their licenses are listed in NOTICE.

- [docs/LICENSING.md](docs/LICENSING.md) - add-dependency policy and compatibility rules.
- [docs/THIRD-PARTY.md](docs/THIRD-PARTY.md) - direct/notable transitive inventory and exceptions.
- `cargo deny` checks Rust licenses/advisories/bans/sources; `./gradlew checkLicense` checks JVM runtime dependencies.
- The `:packaging:distZip` archive bundles a minimal unmodified OpenJDK
  runtime image (`runtime/`, generated with `jdeps` + `jlink` from the build JDK)
  under GPL-2.0-only WITH Classpath-exception-2.0. It is a scoped exception, not
  a Gradle dependency and not part of the Apache-2.0 engine code; the archive
  ships its own notice/legal files and source links (see `docs/LICENSING.md` and
  `docs/THIRD-PARTY.md`).
- Apart from that scoped runtime, the default build is permissive-only: WAV/OGG
  via LWJGL/stb and MP3/FLAC via the native `minimp3` (MIT) / `claxon`
  (Apache-2.0) cdylib built by Gradle. LGPL JLayer/jFLAC live in the optional
  `:audio-codecs-lgpl` module, which is not part of this public export. MPL-2.0
  `symphonia` is a scoped exception.

Copyright 2026 tsubasaprogame.
