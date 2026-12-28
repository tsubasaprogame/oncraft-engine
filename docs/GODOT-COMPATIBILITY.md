# Godot compatibility and feature gaps

Status: gap inventory, 2026-12-10, commit `8cd338c6`.
Companion to [GODOT-MIGRATION.md](GODOT-MIGRATION.md) (practical plan) and
[AI-GODOT-MIGRATION-PROMPTS.md](AI-GODOT-MIGRATION-PROMPTS.md) (agent prompts).

This file answers one question per Godot feature: **do I have it, what do I do instead,
and is it coming?** "Roadmap" means work visible in this repository's docs and code at the
commit above. If a row says "not scheduled", do not plan around it.

## 1. How to read the tables

| Column | Meaning |
|---|---|
| Status | `1:1` direct equivalent · `redesign` same intent, different shape · `partial` exists with real limits · `missing` not available |
| SR2 | Severity for a 3D space RPG in the spirit of Space Rangers 2: `blocker` · `pain` · `cosmetic` · `n/a` |
| Workaround | What you actually do tomorrow |
| Roadmap | What exists in this repo today |

Status is about **usable capability**, not about a module existing with a similar name.

## 2. Core architecture and language

| Godot | Status | SR2 | Workaround | Roadmap |
|---|---|---|---|---|
| Scene tree / `Node` hierarchy as the runtime world | redesign | pain | Domain objects (`StarSystem`, `SystemState`) or ECS entities. A tree exists only as an authoring document (`SceneDocument`: flat list + `parentId`) | No retained scene tree planned; `SceneDocument` v1 is stable |
| `PackedScene` / `instantiate()` | partial | pain | `ScenePrefab` v1 + deterministic instantiator (`:scene-model`), or JSON content templates, or `world.create()` in code | Prefab overrides API exists; live viewport not |
| `.tscn` export via installed Godot | partial | n/a | `oncraft-godot-migrate --godot <godot-4.x-exe>` runs Godot headlessly with a bundled `GLTFDocument` helper to write `.glb` + deterministic manifest (nodes, lights, cameras, scripts, collision hints, unconverted resources); no Godot binary bundled | Headless GLB+manifest export exists; scripts/shaders/animations/UI/colliders stay manual and GLB+manifest→`SceneDocument`/OCPK mapping is not implemented |
| `_ready` / `_process` / `_physics_process` | redesign | pain | `Phase.Startup` systems, `Phase.Simulation` systems, `EcsRunner.step(tick)`, `mode-runtime` cadence | Stable; no variable-delta gameplay hook by design |
| Signals (`connect`/`emit`) | partial | pain | `:event` bus; scoped per mode (`ModeEventScope`). No per-node signals, no `CONNECT_DEFERRED` flags | Stable; explicitly "events are facts, not per-frame glue" |
| Groups (`add_to_group`, `get_nodes_in_group`) | 1:1-ish | n/a | Component keys + `include`/`exclude` queries; tags as marker components | Stable |
| Autoload / singleton | 1:1-ish | n/a | `EnginePlugin` + typed `ServiceKey`; services fixed at `build()` | Stable v2 |
| `@export` + Inspector | partial | cosmetic | JSON content + `SceneReflectionRegistry` descriptors (hand-written) | KSP descriptor generation listed as a future step |
| `class_name` / global scripts | redesign | n/a | Kotlin top-level objects/functions | n/a |
| Resources (`.tres`, `.res`, inheritance, `ResourceLoader`) | redesign | pain | JSON in `content/`, OCPK packs, `SceneDocument`. No resource inheritance, no dedup by path at runtime beyond content registries | No resource graph planned |
| `ResourceSaver` / `FileAccess` | partial | n/a | `GameSave` v1, `:ecs-save`, `pocket-worlds`; plain `java.nio.file` for your own files | Four separate contracts; see [SAVE_FORMAT.md](SAVE_FORMAT.md) |
| GDScript | redesign | blocker (volume) | Kotlin for rules; sandboxed Lua (`:lua-scripting`) for content-authored decisions with an allowlist; `oncraft-godot-migrate --analyze-scripts` gives an analysis-only inventory via optional external Python + `gdtoolkit` (functions, signals, `@export`/constants, node paths, API usage, dynamic constructs, rough port estimate) | No GDScript bridge or transpiler; optional analysis requires separately installed `gdtoolkit` (not bundled) and never generates Kotlin/Lua |
| GDExtension / C# | missing | n/a | Kotlin modules; Rust crates behind the render contract | Not supported |
| `@tool` editor scripts | missing | cosmetic | Compose editor panels (`:editor`) or JVM CLIs | Partial editor only |
| Hot reload of scripts | missing | pain | Restart the process. Content JSON is reloaded at bootstrap only | No plan |
| `SceneTree.paused`, `process_mode` | partial | n/a | `mode-runtime` `PAUSED`/`suspend` + `RenderPolicy`; input contexts for menus | Stable |
| `MultiplayerAPI`, `@rpc`, `MultiplayerSpawner` | missing | cosmetic for single-player | `:net-mode` loopback TCP host/client, `:net-prediction` foundation | Demo-grade only; no NAT/dedicated server |
| `TranslationServer` / `tr()` | 1:1-ish | n/a | `:i18n` | Stable |
| `ProjectSettings` | redesign | n/a | `AppConfig` + system properties + JSON | Stable |
| Export presets / templates | partial | pain | Gradle `application` + cargo release + `.bat` launchers; `:packaging` builds a portable Windows archive for the race demo | Windows-first; no one-step cross-platform export |

## 3. Rendering and 3D content

| Godot | Status | SR2 | Workaround | Roadmap |
|---|---|---|---|---|
| `MeshInstance3D` with an imported mesh | partial | **visual parity workable** | `RenderEntity` primitives `BOX`/`SPHERE`/`CAPSULE` for gameplay entities; `--model-scene` accepts raw `.gltf`/`.glb`, cooked JSON or OCPK; dynamic instances via `RenderSnapshot.modelInstances` + `--model <id>=<path>`; glTF alpha modes and `--material-overrides` patch material factors without re-cooking | Static/dynamic model draws are unskinned; model-scene casts into the shared CSM and renders texture/custom-shader materials, but there is still no LOD selection and no full material graph |
| Imported skinned character mesh | partial | **animated preview workable** | `--model-scene` and `--model` convert glTF skins and clips into `SkinnedFrame` with up to 128 joints and four influences; `--model-clip name|N|none`, `[`/`]` switch clips; snapshot instances of a skinned model animate with per-instance transform/tint | Skinned PBR material renders glTF textures, alpha modes and `oncraft.shader-material` custom shaders; snapshot instances support clip crossfades/state machines, but custom skinned shaders skip motion vectors and there is no editor UI for authoring clip graphs |
| `Skeleton3D` / `BoneAttachment3D` | partial | **equipment attachment workable** | `:animation-core` skeleton; native `ModelAnimation::node_world` exposes posed bones; `--attach <bone>=<file>` parents an imported model to a named bone | Attachments play their own clips in the snapshot path (`attachment_frame_with_sample`); no editor UI for attachments |
| `Camera3D` (perspective, first person, ortho) | partial | pain | `RenderCamera`: `ORBIT` (legacy space) or `CHASE` (`targetId`, `distance`, `height`, yaw/pitch offsets, `fov`); native model-scene viewer fits its camera to imported bounds; native FPS camera exists | No orthographic camera, no free-fly, no render-to-texture sub-viewport |
| `Environment`, sky, fog | partial | cosmetic | Rust renderer sky/atmosphere profiles; `SceneReflectionRegistry` has `terrain`/`water`/`vegetation`/`lighting`/`sky` descriptors plus `light`/`camera`/`collision` descriptors for imported Godot/glTF metadata | Fixed profiles; imported light/camera/collision components are inspector metadata only |
| CSM / shadows | 1:1-ish | n/a | Cascaded shadow maps in the Rust client | Stable |
| `DirectionalLight3D` / punctual lights | partial | cosmetic | Fixed sun/space lighting; `KHR_lights_punctual` is imported into `ImportedScene` but not consumed live | No authored lights yet |
| `StandardMaterial3D` PBR | partial | pain | `RenderEntity` has base colour, metallic, roughness, emissive; imported model scenes support glTF alpha modes, material overrides and a `KHR_materials_transmission` alpha approximation | Base PBR entities are opaque; no refraction or full texture set |
| `ShaderMaterial` / `VisualShader` / `ShaderGraph` | partial | pain | `oncraft.shader-material` v1 (WGSL, validated by naga) can be assigned via material overrides and `--shader-material`; model-scene and skinned forward passes render it with custom params, `opaque`/`alpha`/`additive` blend modes, host-generated shadow casters/depth prepass from `vs_main` plus optional `fs_depth` fragment discard, and opt-in `velocity: "standard"` for standard-LBS skinned motion vectors | Godot ShaderMaterial/VisualShader import/conversion not implemented; custom skinned velocity is opt-in, requires matching standard skinning vertex path, and is rejected when `fs_depth` is present (real-GPU depth/velocity mismatch); `fs_depth` is also rejected for transparent (`alpha`/`additive`) blends because transparent draws do not run a depth prepass (real-GPU confirmed); model-scene `fs_depth` main depth-prepass is not wired yet (shadow-caster only, real-GPU confirmed) |
| `Sprite2D` | missing | n/a (2D leftovers) | Compose `Canvas` + `SpriteSheet` in `ui-desktop`, or map to flat `RenderEntity` boxes | Sprite baking is backlog only (`TD-BACKLOG-SPRITE-BAKING.md`, private); no renderer channel |
| `TileMap` / `TileMapLayer` | missing | n/a | Generate boxes procedurally, or draw in Compose | Not scheduled |
| `AnimatedSprite2D` | missing | n/a | `SpriteSheet.frameAt(tick)` in Compose; frame index must derive from tick, not wall clock | Not scheduled |
| `GPUParticles3D` / `CPUParticles3D` | partial | cosmetic | Opt-in GPU particles in the Rust client (fixed effect families) | No authored particle system |
| Decals, SSR, SSAO, TAA, bloom, HDR | partial | n/a | Rust post chain (SSAO, bloom, TAA, tonemapping); quality via `ResolvedQualityProfile` | Stable, not authored per scene |
| Terrain, vegetation, water | partial | n/a | Rust terrain chunks/LOD, vegetation, water; driven by scene component descriptors | No runtime scene→terrain binding yet |
| `MultiMeshInstance3D` | missing | cosmetic | `RenderEntity` list; batching is client-side | No instancing API |
| `SubViewport`, render-to-texture | missing | cosmetic | None | Not scheduled |
| Morph targets / blend shapes | missing | cosmetic | Sampler data is imported but morph geometry is not | Not scheduled |
| glTF with Draco or meshopt compression | missing | boss | Export uncompressed | Rejected loudly by the importer by design |
| KTX2 / BC7 textures | 1:1-ish | n/a | `--ktx2` cook to BC7; runtime upload supports RGBA8/BC7/BC5/BC3/BC4/BC6H | Stable |
| Runtime asset streaming | partial | n/a | OCPK cells + `:world-streaming` + Rust `render-streaming` | Stable for cells, not for arbitrary model libraries |

## 4. Physics, navigation, gameplay AI

| Godot | Status | SR2 | Workaround | Roadmap |
|---|---|---|---|---|
| `CharacterBody3D`, `RigidBody3D`, `StaticBody3D` | partial | pain | `:physics-jolt` (`JoltPhysicsWorld`, box/sphere/capsule/plane/convex hull, CCD, raycast, contacts). Windows x86-64 native only | Opt-in backend; not wired into gameplay |
| `CollisionShape3D` | partial | n/a | `JoltShape` | No trimesh/heightfield shapes exposed |
| `Area3D` / triggers | partial | pain | Distance checks in a system; Jolt contacts | No dedicated trigger volume API |
| Joints (`PinJoint3D`, `HingeJoint3D`, `Generic6DOFJoint`) | missing | cosmetic | Fixed constraints exist only in `:destruction-jolt` | Not exposed |
| `RayCast3D` | 1:1-ish | n/a | Jolt raycast | Stable |
| 2D physics (`RigidBody2D`, `CharacterBody2D`) | 1:1-ish | n/a | `:physics` pure-JVM deterministic 2D: circle/box/convex polygon/AABB, CCD, broadphase, cross-machine determinism tests | Stable; no joints |
| `NavigationAgent3D` + `NavigationMesh` | missing | **blocker if you need on-foot 3D NPCs** | `:pathfinding` grid/hex/graph A* + flow fields + `:steering` seek/arrive/boids/avoidance. Works on a 2D plane or a graph you build yourself | No 3D navmesh, no recast, no dynamic 3D avoidance |
| `NavigationAgent2D` | 1:1-ish | n/a | `:pathfinding` + `:steering` | Stable |
| `NavigationObstacle` | partial | n/a | `:steering` obstacle avoidance | Stable-ish |
| `BehaviorTree` addon / `LimboAI` | 1:1-ish | n/a | `:behavior-tree` (tick-based, blackboard, running/reset/abort, trace) + `:world` NPC LOD | Stable |
| State machines for AI | 1:1-ish | n/a | `:behavior-tree` or your own systems; `:turn-scheduler` for turn order | Stable |
| `Timer` / `await get_tree().create_timer()` | redesign | pain | Tick counters in components; no wall-clock timers in simulation | By design |
| `Tween` for gameplay values | redesign | pain | Interpolate in the render client or in a presentation system; never in the simulation | By design |

## 5. Animation

| Godot | Status | SR2 | Workaround | Roadmap |
|---|---|---|---|---|
| `AnimationPlayer` (clips, seek, speed, loop) | partial | pain | `:animation-core` `AnimationPlayer`: `advance`, `seek`, `reset`, `evaluateLocal`, `evaluate`, LOOP/CLAMP sampling | No timeline editor |
| `AnimationTree` (state machine) | partial | pain | `AnimationStateMachine` with states, typed `FLOAT`/`BOOL`/`STRING` parameters, priority-ordered transitions, crossfade | No blend spaces, no graph UI, no transition interruption |
| Transition conditions | 1:1-ish | n/a | `Numeric`/`BoolEquals`/`StringEquals`, ANDed | Stable |
| Blend of two clips | 1:1-ish | n/a | `AnimationBlender.blend` | Stable |
| Animation events / call method tracks | missing | pain | Trigger from gameplay logic using clip time you own | Not implemented |
| Root motion | missing | pain | Extract the delta from the clip and apply it in simulation yourself | Not implemented |
| IK / constraints | missing | cosmetic | None | Not implemented |
| Additive layers / blend masks | missing | cosmetic | None | Not implemented |
| Clip/skeleton serialization | partial | n/a | `:animation-format` JSON v1 for skeletons and single clips | State machines are not serialized |

## 6. UI, input, audio

| Godot | Status | SR2 | Workaround | Roadmap |
|---|---|---|---|---|
| `Control` nodes, anchors, containers | redesign | blocker (volume) | Compose Desktop (`:ui-desktop`); native `oncraft.ui-document` v1 with anchored windows, nested panels, lists, buttons, tooltips, PNG image widgets | No `.tscn` import, no scrolling/grid, no shared web renderer yet |
| `Theme`, `StyleBox`, `Font` | redesign | pain | Compose theme, `SoundButton`, typography in `theme/` | Stable |
| `CanvasLayer` / HUD | 1:1-ish | n/a | Compose overlay, or native client HUD, or `ui-web` | Stable |
| `InputMap` actions | 1:1-ish | n/a | `config/input-map.json` + `:input-actions`; runtime remap + atomic profiles; native `select`/`context_menu` mouse actions | Mouse wheel actions and modal context priorities still missing |
| Mouse picking / selection | partial | **imported-scene demo** | Native ray/AABB picking for imported draws and named model instances; selection marker + versioned UI panels; `select`/`context_menu` actions; translation nudge panel and 3D axis gizmo for static draws | No per-triangle picking; no rotation/scale gizmos; skinned draws cannot be transformed |
| `Input.is_action_pressed` | 1:1-ish | n/a | Build an `InputFrame` per tick, `InputActions.update` → `ActionState` | Compose desktop has no adapter yet |
| `InputEvent` / `_unhandled_input` | redesign | n/a | Adapter layer per client (winit, GLFW, Compose, browser) | By design |
| Touch / VR / XR | missing | n/a | None | Not supported |
| `AudioStreamPlayer`, buses, effects | partial | pain | `:audio-engine` + `:audio-openal` (JVM, 32 sources, music/streams); the native client has its own audio with file conventions | No audio channel in the render contract; no bus/effect graph |
| Positional 3D audio | partial | cosmetic | Both audio paths expose positions (`AudioPosition`, `playAt`, `setListener`), but nothing in the render contract drives them per entity | Not authored per scene |
| `Localization` | 1:1-ish | n/a | `:i18n` | Stable |

## 7. Platform and tooling

| Godot | Status | SR2 | Workaround | Roadmap |
|---|---|---|---|---|
| Editor with play-in-editor | partial | pain | `:editor` (Compose) + native egui inspector (`F1`, `--debug-ui`), native imported-scene translate/rotate/scale editing (panel, keyboard nudge, axis/ring gizmo), `oncraft.scene-edit` v2 save with base SHA-256 and `--bake-scene` to standalone cooked JSON/OCPK, hot reload for some settings | No undo/redo, numeric entry or full play-in-editor parity |
| Remote debugger, profiler | partial | n/a | Native inspector panels, GPU timings, `docs/DEBUG-UI.md`, golden frames | No remote debugger |
| Windows export | partial | n/a | Gradle + cargo + `.bat`; `:packaging` | Works |
| Linux / macOS export | missing | pain | Unverified; Jolt native is Windows-only | Not scheduled |
| Android / iOS / Web export | missing | n/a | `ui-web` is a browser HUD, not a game export | Not supported |
| Consoles | missing | n/a | None | Out of scope |
| One-step "export game" | missing | pain | A handful of scripts, documented per demo (`play-*.bat`) | Not a product feature |

## 8. The nine features people ask about first

### Sprite2D

**Status:** missing in the render channel. **Workaround:** 2D belongs to the UI side today —
Compose `Canvas` with `SpriteSheet` (tick-derived frame index), or map sprites to flat
`RenderEntity` quads-that-are-boxes. **Do not** add a sprite channel during a port.
**Roadmap:** sprite baking is a backlog note only
(`TD-BACKLOG-SPRITE-BAKING.md`, private backlog note); no sprite renderer is scheduled.

### TileMap

**Status:** missing. **Workaround:** generate one `RenderEntity` box per tile (fine for a
tactical map under a few thousand tiles), or draw the grid in Compose. **Roadmap:** none.

### Control UI

**Status:** redesign. **Workaround:** rebuild screens in Compose Desktop, reading a
read-only view model; or extend `ui-web`. Reuse the existing screens as patterns: market,
dialogue, activity, loadout, system map. **Roadmap:** editor and UI evolve, but there will
be no `.tscn` importer.

### GDScript

**Status:** redesign. **Workaround:** rules in Kotlin; content decisions in sandboxed Lua
(`:lua-scripting`) with a command allowlist and a 100k-instruction budget; no OS/IO/debug
libraries. For porting triage, `oncraft-godot-migrate --analyze-scripts [--gdtoolkit-python EXE]`
can parse `.gd` files with a separately installed Python + `gdtoolkit` and report functions,
signals, `@export`/constants, node path references, engine API usage, dynamic constructs and a
rough manual-port estimate. It is analysis only, never transpilation, and degrades gracefully
when `gdtoolkit` is unavailable. **Roadmap:** no GDScript compatibility layer or transpiler;
optional analysis lives in `:godot-migrate` as an external, non-bundled tool invocation.

### ShaderMaterial / VisualShader

**Status:** partial. **Workaround:** custom per-material WGSL via `oncraft.shader-material`
v1 (`--shader-material` or material overrides) for imported model-scene and skinned draws,
including custom parameters and host-generated shadow casters; effects are engine-side
passes. **Roadmap:** no Godot shader/VisualShader graph import or conversion; skinned custom
velocity and golden GPU cases remain.

### AnimationTree

**Status:** partial. **Workaround:** `AnimationStateMachine` reproduces state machines with
parameter-driven transitions and crossfades. Blend spaces, graph editing and animation
events must be replaced with Kotlin logic or dropped. **Roadmap:** state machine exists;
serialization and graph tooling do not.

### NavigationAgent (3D)

**Status:** missing for 3D. **Workaround:** `:pathfinding` on a grid/hex/graph you build
(2D plane or waypoint graph), plus `:steering` for local motion. For an SR2-like game this
is usually enough: NPC ships move on a plane or between waypoints. **Roadmap:** no
navmesh/3D agent planned.

### Particles

**Status:** partial. **Workaround:** rely on engine-side GPU particle families for
explosions/engine trails; do not author per-scene particle systems. **Roadmap:** fixed
effect set, no authoring.

### Export templates

**Status:** partial. **Workaround:** build with Gradle + cargo, ship a `.bat` launcher, use
`:packaging` for a portable Windows archive. **Roadmap:** Windows-first, no cross-platform
exporter.

## 9. Go / no-go checklist

If **any** of these is true for your game, the port is a rewrite of that subsystem, not a
migration. Decide before you start:

- [ ] Gameplay depends on Godot ShaderMaterial/VisualShader graphs (custom WGSL materials exist, but Godot shader import/conversion does not).
- [ ] Gameplay depends on 3D navmesh pathfinding with dynamic obstacles.
- [ ] Gameplay depends on imported skinned character meshes with morph targets.
- [ ] Gameplay depends on first-person or orthographic cameras.
- [ ] The UI is large and must be visually 1:1 with the Godot Control tree.
- [ ] Gameplay depends on 3D joints, vehicles with wheel controllers on arbitrary terrain,
      or a physics-driven character controller.
- [ ] Multiplayer with NAT traversal, matchmaking or authoritative servers is required at
      launch.
- [ ] The game must ship on mobile, web or consoles.

If none is true — a planar space RPG with stations, trade, dialogue, quests and turn-based
combat — OnCraft's domain is a strong fit and the port is mostly content, UI and asset work.

## 10. Verification

Re-check any "partial" claim against the code before relying on it:

```powershell
# Render contract surface (entity kinds, camera modes, channels)
Get-Content render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt

# Native input map: keyboard-only resolution, canonical key names
cargo test -p oncraft-native

# Import limits and supported extensions
cargo test -p oncraft-render-import

# 2D physics shapes and determinism
.\gradlew.bat :physics:test --console=plain

# Jolt availability is Windows x86-64 only
.\gradlew.bat :physics-jolt:test --console=plain

# Animation state machine behaviour
.\gradlew.bat :animation-core:test --console=plain
```
