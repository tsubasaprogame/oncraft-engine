# Godot → OnCraft migration guide

Status: practical guide, written 2026-12-10 against commit `8cd338c6`.
Target reader: a developer porting an existing Godot 4.x game — specifically a 3D space
sci-fi RPG in the spirit of Space Rangers 2 — with roughly one day of focused time for the
first slice.

This guide is deliberately blunt. OnCraft is **not** a Godot replacement and it is not a
general-purpose game engine with a scene editor. It is a deterministic simulation core in
Kotlin plus a Rust/wgpu renderer, with a large space-sim domain already implemented
(galaxy, systems, ships, flight, combat, activities, dialogue, market, reputation,
persistence). That domain is the reason a Space Rangers 2-like game is a good fit.

Read [INDEX.md](INDEX.md) for the document map, [../README.md](../README.md) for the module
table, and the "Working rules" section there for the non-negotiable engineering rules. The
feature-by-feature gap list lives in [GODOT-COMPATIBILITY.md](GODOT-COMPATIBILITY.md).
Copy-paste prompts for an AI coding agent live in
[AI-GODOT-MIGRATION-PROMPTS.md](AI-GODOT-MIGRATION-PROMPTS.md).

---

## 1. The one decision that matters

OnCraft has **two gameplay stacks**, and choosing the wrong one is the most expensive
mistake you can make on day one.

| Stack | What it is | Files |
|---|---|---|
| **A. Domain session** | The existing space-sim: `StarSystem` + `SystemState` + `FlightEngine` + `CombatEngine` + `Activity`/`Dialogue`/`Market` engines, driven by `SystemSession` behind `FlightSession`, mapped to the render contract by `SnapshotMapper`, loaded from JSON in `content/` | `slices-*`, `session-api`, `render-bridge`, `content/` |
| **B. ECS** | A genre-neutral entity/component world with deferred commands, per-mode scoping, snapshots and SQLite persistence. The template game lives here | `ecs-core`, `ecs-save`, `mode-runtime`, `pocket-worlds`, `template-demo` |

For a Space Rangers 2-like game:

- **Use stack A** if your game has: a galaxy of star systems, planets/moons/stations,
  a player ship flying on a plane with thrust/turn, turn-based (or real-time-with-pause)
  combat, station markets, dialogue trees, quests/activities. This is a 1:1 description of
  what the domain already does, including per-weapon targeting (`FlightSession.combatSetWeaponTarget`).
- **Use stack A as a library, with your own session**, if you want the same concepts but
  different rules. You implement `FlightSession` and wire the engines you want.
- **Use stack B** only for genuinely different game modes (on-foot sections, a shooter
  minigame, a roguelike layer). Do **not** rebuild space flight, combat and the galaxy in
  ECS on day one; that is a multi-week rewrite with no upside.

```text
Is your game a space sim with systems, ships, stations, trade, dialogue, quests?
  yes -> stack A. Port CONTENT and UI. Do not port the scene tree.
  no, but it shares the concepts -> stack A as a library: your own FlightSession.
  no, different genre -> stack B (copy :template-demo).
```

### What stack A already gives you

| SR2-like feature | Existing module | Notes |
|---|---|---|
| Galaxy map, directed routes, jumps, fuel | `:galaxy` | JSON in `content/galaxy/` |
| Star systems, planets, moons, stations, facilities, jump points, asteroid fields | `:space-model` | JSON in `content/systems/`; orbits are tick-driven |
| Ships in space, velocity, damage over time, loot | `:system-state` | `SystemState.findShip(id)`, `ShipInSpace.ship` |
| Planar flight: thrust `0..1`, turn `-1..1`, per-tick physics, stats from the hull | `:flight-engine` | 2D on a plane, exactly like SR2 space movement |
| Turn-based combat: planning → resolving, weapons, volleys, initiative | `:combat-model`, `:combat-engine` | Per-slot weapon targets, shared targets |
| Quests with steps, choices, conditions, rewards | `:activity-model`, `:activity-engine` | `content/activities/` |
| Dialogue trees and hub dialogue | `:dialogue` | `content/dialogues/` |
| Buy/sell, finite and infinite stock, prices | `:market-model`, `:market-engine` | `content/markets/` |
| Reputation thresholds and decay | `:reputation` | |
| Hulls, modules, items, blueprints, inventory | `:ship-model`, `:blueprint-*`, `:item-model`, `:inventory-model` | `content/hulls`, `content/modules`, `content/items` |
| Living-world NPC LOD and aggregate simulation | `:world` | `:world` engine + `:world-streaming` |
| Sectioned save with version checks | `:save-model` + `:app` sections | `player`, `galaxy`, `rng`, `multiplayer`, `instances`, `market` |
| Space render scene (star, orbits, planets, stations, ships, jump points, HUD) | `:render-bridge` + `render-client-rs` | `SnapshotMapper` maps `FlightSession` → `RenderSnapshot` |
| Rebinding + input map file | `:input-actions` + native client panel | `config/input-map.json` |
| Audio | `:audio-engine`, `:audio-openal` (JVM); native client has its own audio | No audio channel in the render contract |

The practical consequence: **your day-one job is content + UI + the parts of the domain
that are yours**, not a rewrite of a space game.

---

## 2. Compatibility matrix (short version)

Legend: **1:1** — direct equivalent; **redesign** — same intent, different shape;
**partial** — exists but with real limits; **missing** — not available today.

| Godot concept | OnCraft equivalent | Status | Reality check |
|---|---|---|---|
| Scene tree as the world model | ECS entities/components (`:ecs-core`) for stack B; `StarSystem`/`SystemState` domain objects for stack A | redesign | There is no retained tree at runtime. A tree exists only as an authoring document (`SceneDocument`, flat list + `parentId`) |
| `Node` lifecycle (`_ready`, `_process`, `_physics_process`) | ECS systems in an `EcsRunner` step, or `EnginePlugin` `Phase.Simulation` systems, or `mode-runtime` per-mode cadence | redesign | One explicit tick boundary; commands applied once per tick |
| Signals | `:event` `InMemoryEventBus` + mode-scoped bus | partial | Events are gameplay facts, not per-frame glue. Not 1:1 with per-node signals |
| Groups / tags | ECS component keys, `include`/`exclude` queries | 1:1-ish | No string group registry |
| Autoload / singleton | `EnginePlugin` + typed `ServiceKey` services | 1:1-ish | Services are fixed at `build()`; no global locator |
| `@export` + Inspector | JSON content + `SceneReflectionRegistry` descriptors | partial | Descriptor registry is hand-written today, no KSP generation |
| Resources (`.tres`/`.res`) | JSON content in `content/`, OCPK packs, `SceneDocument` | redesign | No resource inheritance graph |
| `InputMap` | `config/input-map.json` + `:input-actions` | 1:1-ish | See §3.5; Compose UI has no adapter yet |
| `AnimationPlayer` | `:animation-core` `AnimationPlayer` + clips | partial | No timeline editor, no animation events |
| `AnimationTree` | `AnimationStateMachine` (states, transitions, typed parameters) | partial | No blend spaces, no graph editing, no serialization of graphs |
| `Skeleton3D` + skin | Native imported-skin runtime: glTF skins → `SkinnedFrame` (up to 128 joints), `--attach <bone>=<file>` for equipment | partial | No clip blending/state machine, no per-instance clip time |
| `MeshInstance3D` with a custom mesh | `--model-scene` accepts raw `.gltf`/`.glb`, cooked JSON and OCPK; `--model` registers assets for snapshot instances | partial | No LOD, CSM shadow casting or full material graph |
| `Sprite2D` | none in the render channel; Compose `Canvas` + `SpriteSheet` inside `ui-desktop` | missing | 2D art is a UI-side concern today |
| `TileMap` | none | missing | Generate boxes, or draw in Compose |
| `Camera3D` | `RenderCamera` with `ORBIT` or `CHASE` | partial | No first-person, no orthographic, no free camera |
| `Control` UI + `Theme` | Compose Desktop (`:ui-desktop`), web HUD (`ui-web`) | redesign | Not a scene-graph UI; no `.tscn` import |
| GDScript | Kotlin (authoritative) or sandboxed Lua (`:lua-scripting`) | redesign | No hot reload in-call; Lua has no OS/IO and a command allowlist |
| `ShaderMaterial` / VisualShader | fixed Rust/wgpu passes | missing | No custom shader hook |
| `GPUParticles3D` | opt-in GPU particles in the Rust renderer | partial | Fixed effect types, not authored per scene |
| `NavigationAgent3D` + `NavMesh3D` | `:pathfinding` (grid/hex/graph A*) + `:steering` | missing for 3D | No navmesh, no dynamic 3D avoidance |
| 3D physics (`RigidBody3D`, `Area3D`, joints) | `:physics-jolt` (Windows x86-64), `:physics` (deterministic 2D) | partial | Jolt has no general joint API exposed; triggers are manual |
| `RayCast3D` | Jolt raycast | 1:1-ish | Works on the Jolt world |
| Multiplayer (`ENet`, `@rpc`) | `:net-mode` loopback TCP + `:net-prediction` foundation | missing production | No NAT, no dedicated server, no auth beyond an optional shared secret |
| Custom save (`FileAccess`, `ResourceSaver`) | `GameSave` v1, `:ecs-save`, pocket worlds, replay autosave | 1:1-ish | Four separate contracts; pick one per job |
| Export templates | Gradle `application` + cargo release + `.bat` launchers; `:packaging` builds a portable Windows archive for the race demo | partial | Windows-first; no one-step cross-platform exporter |
| `AudioStreamPlayer` | `:audio-engine`/`:audio-openal` (JVM); native client audio | partial | Not in the render contract |
| Localization (`tr()`) | `:i18n` | 1:1-ish | |
| Godot editor | `:editor` (Compose) + native egui inspector (`F1`) | partial | No play-in-editor parity |

Full detail, workarounds and roadmap: [GODOT-COMPATIBILITY.md](GODOT-COMPATIBILITY.md).

---

## 3. Mapping table

### 3.1 Scene tree → domain objects or ECS

Do not translate `Node` to `class`. Translate **responsibilities**.

| Godot | Recommended OnCraft shape |
|---|---|
| `Node3D` world root inside a system scene | `StarSystem` from `content/systems/<id>.json` (`planets`, `moons`, `jumpPoints`, `asteroidFields`) |
| `MeshInstance3D` planet / station | `Planet`/`Moon`/`Facility` in the system JSON, not a render object; the client draws them from `RenderBody`/`RenderFacility` |
| `RigidBody3D` player ship with a script | `ShipInSpace` + `ShipCommand` through `FlightSession.applyCommand` (stack A), or an ECS entity with `Position`/`Velocity`/`Heading` (stack B) |
| A reusable prop scene (`asteroid.tscn`) | A prefab: `ScenePrefab` (`:scene-model`, [PREFAB_FORMAT.md](PREFAB_FORMAT.md)) or a JSON template in `content/blueprints/` |
| A spawned NPC group | `:world` persistent instance, or ECS entities with a tag component |
| Per-scene script with state | Components (state) + systems (behaviour). State belongs in the snapshot, never in a system object |

If you do choose ECS for a mode, the minimum component set for a ship looks like this:

```kotlin
data class Position(val x: Double, val y: Double)
data class Velocity(val vx: Double, val vy: Double)
data class Heading(val radians: Double)
data class Hull(val hp: Int, val maxHp: Int)
data class ShipRef(val shipId: String)            // link to :ship-model ShipInstance
data class PlayerControlled(val playerId: String) // tag
```

Systems read one component set and write through `frame.commands`; structural changes are
applied once at the end of the tick. See [ECS-CORE.md](ECS-CORE.md) §4–5.

### 3.2 Node lifecycle → systems and tick cadence

| Godot | OnCraft |
|---|---|
| `_ready()` | `Phase.Startup` system (or plugin `install` for wiring) |
| `_process(delta)` | Not needed. There is no variable-delta gameplay hook |
| `_physics_process(delta)` | `EcsSystem` inside `EcsRunner.step(tick)`, or a `Phase.Simulation` system; fixed step, caller-driven |
| `process_mode = ALWAYS/PAUSABLE` | `mode-runtime`: `activate`/`suspend`/`resume`, `tickEveryTicks`, `backgroundTickEveryTicks`, `RenderPolicy` |
| `SceneTree.paused` | `RenderPolicy.PAUSED` (no ticks, no render publication) plus a `menu` input context |
| `queue_free()` | `world.destroy(id)` or `commands.destroy(id)` — generation-checked; stale handles fail loudly |
| Deferred `call_deferred` | `EcsCommands` buffer + `world.flush(commands)` at the tick boundary |
| Autoload node | `EnginePlugin` publishing a typed service |

`mode-runtime` is how you get "space mode + station UI mode + background pocket world" in
one process without a global ECS. See [RUNTIME-MODES.md](RUNTIME-MODES.md).

### 3.3 Signals → event bus (scoped, not per-frame)

- Signals that announce **gameplay facts** (`ship_destroyed`, `activity_completed`,
  `market_price_changed`) map to `:event` bus events.
- Signals used as **per-frame glue** (`_on_area_entered` polling, "update label every
  frame") do not map. Read state at the tick boundary instead.
- A mode owns a local bus (`ModeEventScope.publish`); it forwards to the global bus only
  while the mode is active. Cross-mode event leakage is a design error, not a bug to patch.
- Listeners must not accumulate per frame. Subscriptions are registered once, with the
  mode, and closed with it.

Rule of thumb: if the event happens more than a few times per second per entity, it is
state, not an event.

### 3.4 GDScript → Kotlin or Lua

| GDScript role | Where it goes |
|---|---|
| Gameplay rules (combat, flight, economy, quests) | Kotlin, inside the relevant engine module. This is the authoritative path |
| Authoring logic that a designer should edit without a rebuild (NPC decisions, event scripts, conditional barks) | `:lua-scripting`: pure functions over a read-only `snapshot()`, emitting allowlisted commands |
| Editor convenience scripts (`@tool`) | Not portable; write a Compose editor panel or a small JVM CLI |
| Shaders | Not portable (see [GODOT-COMPATIBILITY.md](GODOT-COMPATIBILITY.md)) |

Lua here is a **sandbox**, not a scripting language for the whole game: no `os`, `io`,
`require`, `debug`, `coroutine`; 100k bytecode instructions per call by default; commands
must be in `LuaScriptConfig.allowCommands`. Each call gets fresh globals, so state must be
passed in through the host snapshot. See [LUA-SCRIPTING.md](LUA-SCRIPTING.md).

Recommended split: Kotlin for rules, Lua only for content-authored decisions with a
versioned allowlist. Do not re-implement combat in Lua.

### 3.5 InputMap → `config/input-map.json`

The schema is documented in [INPUT-MAP.md](INPUT-MAP.md) (currently v3). A Godot action set converts
almost mechanically.

Godot:

```ini
[input]
move_forward={
"deadzone": 0.2,
"events": [Object(InputEventKey,"physical_keycode":87), Object(InputEventJoypadMotion,...)]
}
```

OnCraft (`config/input-map.json`):

```json
{
  "format": "oncraft.input-map",
  "version": 1,
  "contexts": [
    {"id": "gameplay", "priority": 100, "enabledByDefault": true},
    {"id": "menu", "priority": 200, "enabledByDefault": false}
  ],
  "actions": [
    {
      "id": "move_forward",
      "bindings": [
        {"context": "gameplay", "device": "key", "code": "W", "scale": 1.0, "deadZone": 0.0, "invert": false},
        {"context": "gameplay", "device": "gamepadStick", "name": "Left", "axis": "Y", "scale": 1.0, "deadZone": 0.15, "invert": true}
      ]
    }
  ]
}
```

Rules that bite:

- Key `code` is a canonical name, not a scancode: single letters/digits upper-case
  (`W`, `1`), named keys `Space`, `Escape`, `Enter`, `Shift`, `Control`, `Alt`, `Up`,
  `Left`, …, `F1`…`F12`, punctuation `Comma`, `Period`, `Slash`, `Minus`, `Equal`,
  `BracketLeft`, `BracketRight`, `Semicolon`, `Quote`, `Backquote`, `Backslash`.
  `arrowup`, `esc`, `spacebar` are accepted aliases in the native client.
- The native client today resolves **keyboard only**; mouse and gamepad bindings parse,
  survive a rebind and are reported as ignored. Gamepad wiring is an open task.
- Contexts own priority; bindings in a disabled context do nothing. `menu` over `gameplay`
  is the standard way to make `Escape` mean "pause" outside menus and "cancel" inside.
- Godot `ui_accept`/`ui_cancel` become `ui_accept`/`ui_cancel` in the `menu` context.
- Chord support exists as an optional per-action extension; the shared array schema stays
  unchanged when no action has chords.
- Compose desktop (`ui-desktop`) does **not** consume this file yet — it uses hardcoded
  AWT key dispatch. If your game runs in Compose, either add an adapter or keep the file
  as the source of truth for the native client only.

### 3.6 Resources (`.tres`/`.res`) → JSON content and OCPK

| Godot resource | OnCraft |
|---|---|
| Item/market/hull/module definitions | JSON in `content/items`, `content/markets`, `content/hulls`, `content/modules` |
| Galaxy / system layouts | `content/galaxy/`, `content/systems/` |
| Dialogue / quest data | `content/dialogues/`, `content/activities/` |
| Shared runtime asset pack | OCPK v1 ([ASSET-PACK.md](ASSET-PACK.md)) |
| Scene layout for the editor | `SceneDocument` v1 ([SCENE_FORMAT.md](SCENE_FORMAT.md)) |
| Reusable object composition | `ScenePrefab` v1 ([PREFAB_FORMAT.md](PREFAB_FORMAT.md)) |

There is no resource inheritance (`extends` on a `.tres`). The workaround is explicit JSON:
defaults in one file plus a full value per instance, or a code-side default object with a
JSON override map. Do not build a resource inheritance engine on day one.

### 3.7 Meshes and textures → glTF/GLB → OCPK; PNG/KTX2

The cook pipeline is real and deterministic:

```powershell
# Build the cook CLI once (release binary under render-client-rs/target/release/)
cd render-client-rs
cargo build --release -p oncraft-render-import --bin oncraft-gltf-import
cd ..

# Import a GLB to a deterministic JSON scene plus content-addressed texture blobs
render-client-rs\target\release\oncraft-gltf-import.exe --in ship.glb --out ship.json --ktx2

# Or pack straight into an OCPK (recommended for shipping)
render-client-rs\target\release\oncraft-gltf-import.exe --in ship.glb --ocpk assets.ocpk --lods 3 --ktx2
```

- Supported: `.gltf`/`.glb`, indexed and non-indexed triangle meshes, strips/fans,
  positions/normals/tangents, `TEXCOORD_0..3`, `COLOR_0..1`, `JOINTS_0`/`WEIGHTS_0`,
  PBR metallic-roughness materials, PNG/JPEG/WebP textures, skins, animation samplers,
  cameras, `KHR_lights_punctual`.
- Rejected loudly: Draco, `EXT_meshopt_compression`, points/lines, unsupported extensions.
  Export with **no** compression and no Draco from Blender.
- Textures cook to BC7 KTX2 with `--ktx2`; RGBA8 is the default. Details and limits:
  [GLTF-IMPORT.md](GLTF-IMPORT.md), [KTX2.md](KTX2.md).
- **Static scene:** `play-model.bat assets\ship.ocpk` renders one imported
  glTF/OCPK scene with `--model-scene`.
- **Dynamic instances:** publish `RenderSnapshot.modelInstances` (id, modelId,
  transform, tint) from gameplay and register models in the native client:

  ```bat
  oncraft-native.exe --window --scene snapshot.json ^
    --model ship=assets\ship.ocpk --model station=assets\station.ocpk
  ```

  One GPU upload per `modelId`, instances are grouped by model; unknown ids are
  skipped with one diagnostic. Static meshes only: no imported skinning,
  animation, LOD or CSM shadow casting yet.
- **Current gap:** at `8cd338c6` the live render path did not consume
  `ImportedScene`; static `--model-scene` and dynamic `modelInstances` are now
  implemented (see [MODEL-SCENE-RUNTIME.md](MODEL-SCENE-RUNTIME.md)). Cook your
  assets; the remaining visual gaps are imported skinning/animation, the full
  material graph, LOD and shadows. Verify before promising parity. The importer
  and pack format are stable.

Units: metres, right-handed, **Y up**. The template maps a gameplay `(x, y)` plane to render
`(x, height, z)`. Angles are radians; rotations are Euler in `RenderEntity`. Do not bake a
scale factor into assets: OnCraft units are metres end to end (see [WORLD-UNITS.md](WORLD-UNITS.md)).

### 3.8 AnimationPlayer / AnimationTree → `:animation-core`

| Godot | OnCraft |
|---|---|
| `AnimationPlayer` with clips | `AnimationPlayer(skeleton, clip, speed, loop)` with `advance`, `seek`, `evaluateLocal`, `evaluate` |
| Seamless loop | `SamplingMode.LOOP` (interpolates across the seam) |
| `AnimationTree` with a state machine | `AnimationStateMachine(skeleton, states, initialState, transitions, parameters)` |
| Transition conditions | `Numeric`/`BoolEquals`/`StringEquals` conditions, ANDed, highest priority wins |
| Blend between two clips | `AnimationBlender.blend(...)` |
| Root motion | Not implemented; extract it yourself from the clip and feed it into the simulation |
| Animation events / method tracks | Not implemented |
| Blend spaces, IK, additive layers | Not implemented |

The FSM is deterministic: no wall clock, no RNG, equal priorities keep constructor order.
It is CPU-only. The native wgpu client has a separate imported-skin runtime:
`--model-scene`/`--model` convert glTF skins and clips into GPU `SkinnedFrame`
draws, and `--attach <bone>=<file>` places props on posed bones. That runtime is
native-only today; `:animation-core` does not drive it yet. See
[ANIMATION.md](ANIMATION.md) and [MODEL-SCENE-RUNTIME.md](MODEL-SCENE-RUNTIME.md).

### 3.9 Physics → `:physics` (2D) or `:physics-jolt` (3D)

| Godot | OnCraft |
|---|---|
| `CharacterBody2D` / `RigidBody2D` | `:physics` `PhysicsWorld` with `BodyType.STATIC/KINEMATIC/DYNAMIC`, `Circle`/`Box`/`Polygon`/`Aabb` shapes, CCD, contact events |
| `Area2D` | Distance/shape checks in a system, or contact events from `PhysicsWorld` |
| `RigidBody3D`, `StaticBody3D`, `CharacterBody3D` | `:physics-jolt` `JoltPhysicsWorld`, `JoltBodyDef`, `JoltShape.Box/Sphere/Capsule/Plane/ConvexHull` |
| `CollisionShape3D` | `JoltShape` |
| `RayCast3D` | Jolt raycast |
| Joints (`PinJoint`, `HingeJoint`) | Not exposed for general use; Jolt fixed constraints appear only in `:destruction-jolt` |
| `move_and_slide` | No built-in character controller; kinematic move exists (`moveKinematic`) but slope/step logic is yours |

`physics-jolt` is Windows x86-64 only at this commit and loads its native DLL through
jSnapLoader from a JNI artifact. `:physics` is pure JVM, deterministic across machines, and
is the safer choice for a planar SR2-like space layer — you may not need rigid-body physics
at all.

SR2-like games mostly need: distance checks, contact triggers, asteroid collision. Start
with distance/segment tests in a system and add `:physics` only where it earns its keep.

### 3.10 Control UI → Compose Desktop / web HUD

There is no scene-graph UI and no `.tscn` import.

| Godot | OnCraft |
|---|---|
| `CanvasLayer` + `Control` screens | Compose Desktop screens in `:ui-desktop`, navigating via `navigateTo(...)` |
| `Theme`/`StyleBox` | Compose theme (`theme/`), `SoundButton` for clickable UI |
| `AnimationPlayer` UI tweens | Compose `animate*`/`graphicsLayer`; keep them presentation-only |
| `TextureRect`/`NinePatchRect` | Compose `Image` with `ImageBitmap`; the system map already does sprite-sheet drawing |
| Browser HUD | `ui-web/` React HUD over the same render bridge |

Reference for visual decisions: `ui-web/prototypes/city-command-center-v8.html` is the
single UI reference in this repository (`TD-B8-UI-REFERENCE.md`, private design doc). Compose UI must read
a read-only view model (like `FlightSession`), never mutate domain objects directly.

For a quick first slice, port **one** screen (station market or dialogue) and keep the rest
as debug text. Do not port 30 Control scenes tomorrow.

### 3.11 Save → `GameSave` v1 or pocket worlds

Three contracts, do not mix them:

| Need | Use | Where |
|---|---|---|
| Campaign state: player, galaxy, market, NPC instances, RNG seed, activity progress | `GameSave` v1, sectioned JSON, version-checked | `:save-model`, adapters in `:app`; [SAVE_FORMAT.md](SAVE_FORMAT.md) |
| Exact ECS world snapshot for a large simulated world | `:ecs-save` JSON v1 + `:pocket-worlds` SQLite repository | [ECS-SAVE.md](ECS-SAVE.md), [POCKET-WORLDS.md](POCKET-WORLDS.md) |
| Replay: reconstruct by replaying commands | replay-autosave v1 (`autosave.json`, `commands.json`) | `:replay-model` |

`GameSave` has `formatVersion = 1` with no registered migrations. Adding an optional field
with a default is usually backward compatible; renaming or changing meaning requires a
version bump plus a migration registered in the production bootstrap. Do not claim a
migration works until it has been tested on a real old file.

For stack A you get persistence nearly free: sections for `player`, `galaxy`, `rng`,
`instances`, `market` already exist. For stack B, pocket worlds restore the world exactly
(entity indices, generations, free slots) and are the right choice.

### 3.12 Autoload / singletons → typed services and plugins

| Godot autoload | OnCraft |
|---|---|
| `GameState` singleton | Session object (`SystemSession` behind `FlightSession`) or an ECS world owned by a mode |
| `AudioManager` | Service published by an audio plugin |
| `EventBus` autoload | `:event` bus instance owned by the app/mode, injected — not a global |
| `SaveManager` | A service wrapping `GameSaveService`; paths from `AppConfig`/system properties |
| `InputMap` singleton | `InputSettings` (default map + user profile), built once, injected |

Rules: a service is published once per `EngineApp` build under a typed `ServiceKey`; there
is no process-wide locator; `EngineContext` is valid only during `install` and must not be
captured. See [ENGINE-PLUGINS.md](ENGINE-PLUGINS.md).

---

## 4. Port plan for tomorrow

Times are rough and assume one developer plus one AI agent. The goal is **one running
vertical slice and a written list of gaps**, not a ported game.

### Step 0 — freeze the slice (30 min)

Write this down before touching code:

> One star system. One player ship. One station with a market and one NPC dialogue.
> One enemy encounter with two weapons. One quest that completes. Save, quit, load,
> continue with identical state.

Everything else is explicitly deferred: character walking, planet surfaces, crafting,
fleet management, modding, multiplayer, localization.

If the slice cannot be made without custom shaders, NavMesh3D, skinned characters, or a
complex Control UI, say so now — that is a rewrite, not a port.

### Step 1 — inventory the Godot project (30–60 min)

Collect facts, not impressions. On Windows PowerShell:

```powershell
$root = "C:\path\to\godot-project"

# Godot version and features
Select-String -Path "$root\project.godot" -Pattern "config_version","config/features"

# Every scene, sorted by size (big scenes are the ones that hide rules)
Get-ChildItem $root -Recurse -Filter *.tscn |
  Sort-Object Length -Descending |
  Select-Object -First 40 FullName, Length

# GDScript volume per directory
Get-ChildItem $root -Recurse -Filter *.gd |
  Group-Object DirectoryName |
  ForEach-Object {
    [pscustomobject]@{
      Dir   = $_.Name
      Files = $_.Count
      Lines = ($_.Group | Get-Content | Measure-Object -Line).Lines
    }
  } | Sort-Object Lines -Descending

# Input actions
Select-String -Path "$root\project.godot" -Pattern "^\[input\]" -Context 0,400

# Autoloads
Select-String -Path "$root\project.godot" -Pattern "^\[autoload\]" -Context 0,80

# Signals and node paths, to size the rewrite
(Get-ChildItem $root -Recurse -Filter *.gd | Select-String -Pattern "\.connect\(").Count
(Get-ChildItem $root -Recurse -Filter *.gd | Select-String -Pattern "get_node\(|\$[A-Za-z]").Count

# Asset weight
Get-ChildItem $root -Recurse -Include *.glb,*.gltf,*.png,*.jpg,*.webp,*.ktx2,*.ogg,*.wav |
  Group-Object Extension |
  ForEach-Object {
    [pscustomobject]@{
      Ext   = $_.Name
      Files = $_.Count
      MB    = [math]::Round((($_.Group | Measure-Object Length -Sum).Sum / 1MB), 1)
    }
  }
```

Then classify every scene into exactly one bucket:

1. **Domain data** — becomes JSON in `content/` (systems, planets, stations, items, markets).
2. **Rules** — becomes a Kotlin engine change or a system.
3. **Presentation** — becomes a render entity, a client effect, or a Compose screen.
4. **Dead** — not shipped. Do not port it.

A scene that lands in two buckets is usually two scenes.

### Step 2 — convert input (30–60 min)

1. Copy `config/input-map.json` as the base.
2. Rename actions to your vocabulary, keeping `move_forward`/`move_backward`/`steer_left`/
   `steer_right` if the native vehicle path is useful.
3. Add a `menu` context at priority 200 for `ui_accept`/`ui_cancel`.
4. Map Godot **physical** keycodes, not layout keycodes, so AZERTY users get the same
   physical layout behaviour.
5. Validate: `.\gradlew.bat :input-actions:test --console=plain` and
   `cargo test -p oncraft-native` (the default map is parsed by a test).
6. Remember the native client only resolves keyboard today. Write that down as a gap.

### Step 3 — import assets (1–2 h)

1. Pick 3–5 hero assets only: player ship, station, one planet prop, one asteroid.
2. Export from Blender as `.glb`: no Draco, no meshopt compression, applied transforms,
   metres, Y up, +Z forward if you plan to use `RenderCameraMode.CHASE`.
3. Import (build the CLI once if it is missing — see §3.7):

   ```powershell
   oncraft-gltf-import --in hero_ship.glb --out hero_ship.json --lods 3 --ktx2
   oncraft-gltf-import --in station.glb --ocpk station.ocpk --lods 3 --ktx2
   ```

4. Record SHA-256 and triangle counts in a small manifest (the CLI prints them).
5. Check limits before you cook a 500k-triangle scene: 4M vertices/primitive,
   12M indices/primitive, 4096 texture dimension, 64 MiB/image, 256 MiB total.
6. Check the result with `play-model.bat`, then wire ships/stations through
   `RenderSnapshot.modelInstances` and `--model id=path`. Imported skinning,
   animation, LOD and shadow casting remain follow-up work.

### Step 4 — choose the path and stand up the skeleton (1–2 h)

**Stack A (recommended):** pick one front-end.

```powershell
# Compose desktop only
.\gradlew.bat :ui-desktop:run --console=plain

# External GL renderer: bridge in one terminal, client in another
.\gradlew.bat :render-bridge:run --console=plain
.\gradlew.bat :render-lwjgl:run --console=plain

# Native wgpu client (bridge + window)
.\play-native.bat
```

Replace `content/galaxy/*.json` and `content/systems/*.json` with your first system, then
launch. You should see your star, planets and stations in the space view.

**Stack B (a different mode, or a new game):**

1. Copy `template-demo/` to `my-game/` and add `include(":my-game")` to `settings.gradle.kts`.
2. Keep `SimulationState`, the store, and the caller-driven `stepTick()` contract; replace
   the player path and pickup rules.
3. Copy `play-template.bat` and add a switch in `scripts/Start-OnCraftNative.ps1`, or run
   `.\gradlew.bat :my-game:run --console=plain` and start `oncraft-native.exe --window`.

Do not create a third skeleton. [TEMPLATE.md](TEMPLATE.md) is the intended starting point.

### Step 5 — port the player loop (2–3 h)

Order of work, each step independently verifiable:

1. Read input into an `InputFrame` → `InputActions.update` → `ActionState`.
2. Convert action state into a domain command (`ShipCommand(thrust, turn)` for stack A) or
   into a `Velocity` change (stack B).
3. Advance exactly one tick. Print `tick`, position, heading.
4. Assert the same input script twice produces the same trace.

Stack A path: `FlightSession.applyCommand(ShipCommand)` then `tick(1)`. The engine already
applies accel/turn stats from `ShipInstance` and clamps to system bounds.

### Step 6 — camera (30–60 min)

- `RenderCameraMode.CHASE` with `targetId`, `distance`, `height`, `yawOffset`,
  `pitchOffset`, `fov` is the only gameplay camera. It is enough for an SR2-like third-person
  space view.
- `ORBIT` is the legacy space camera.
- There is no first-person camera and no orthographic camera. If the Godot game was
  top-down 2D, the honest options are: CHASE from above with a narrow `fov`, a Compose
  Canvas view, or wait for a camera extension. Do not add a camera mode casually: it is a
  versioned render-contract change.

### Step 7 — collisions and interaction range (1–2 h)

1. Start with distance checks: docking range, weapon range, scanner range.
2. Add `:physics` only for things that must bounce or block (asteroids, debris).
3. Use Jolt only if the slice needs real 3D dynamics. Remember: Windows x64, no general
   joints, no character controller.
4. Interaction gating already exists in the domain: `FlightSession.canInteract`,
   `canScan`, `canLand`, `requestLanding`.

### Step 8 — UI (2–4 h)

1. Pick one screen. Station market or dialogue is the cheapest because the domain and the
   render contract already expose `RenderMarket`/`RenderDialogue`/`RenderActivitySummary`.
2. In Compose, read a read-only view model; never mutate domain state from the composable.
3. Use `navigateTo(...)` and `SoundButton`.
4. Alternative: extend `ui-web/` (React) if a browser HUD is acceptable. It consumes the
   same versioned render messages; do not put game rules in Node/React.

### Step 9 — save (1–2 h)

- Stack A: confirm the `player`/`galaxy`/`instances`/`market` sections round-trip with
  your content. Add a section only if you introduce new persistent state.
- Stack B: `PocketWorldRepository.createWithSnapshot` at tick 0, `saveSnapshot` every N
  ticks, `latestSnapshot` + `loadSnapshot` on start.
- Write the equivalence test first: save at tick 240, reopen, continue to 600, compare
  diagnostics/checksum with an uninterrupted run.

### Step 10 — smoke tests (1 h)

```powershell
.\gradlew.bat :input-actions:test :ecs-core:test :ecs-save:test :pocket-worlds:test --console=plain
.\gradlew.bat :galaxy:test :space-model:test :system-state:test :flight-engine:test --console=plain
.\gradlew.bat :combat-engine:test :activity-engine:test :dialogue:test :market-engine:test --console=plain
.\gradlew.bat :render-api:check :render-bridge:check --console=plain
.\gradlew.bat :template-demo:test :template-demo:check --console=plain
```

Plus your own three checks:

1. Same seed, same input script, 600 ticks → identical checksum twice.
2. Save at tick N, load, continue → identical checksum to an uninterrupted run.
3. Render snapshot has stable entity order and a non-empty camera.

### End of day deliverable

- One running slice with your system, ship, station, dialogue and fight.
- `docs/port-gaps.md` in your repo: what is missing, what you faked, what you deferred.
- A list of Godot scenes still unported, each classified into the four buckets.

---

## 5. 3D guidance for an SR2-like game

The domain is planar. SR2's space layer was planar with 3D visuals; that is exactly what
OnCraft models. Decide explicitly:

| Your movement | What to do |
|---|---|
| Planar, heading + thrust (SR2-like) | Use `:flight-engine` unchanged |
| Planar but with vertical drift | Keep `FlightEngine` for the plane and add a small vertical component in your own system; do not fork the engine silently |
| Full 6DOF (pitch/yaw/roll, quaternion) | New module. Treat it as a feature, not a port detail. The render contract supports free rotation, but no domain code does |
| Physics-driven ship (Jolt body) | Possible, but then the domain `SystemState` and Jolt both own position. Pick one owner or you will chase desyncs forever |

Visual rules:

- World is right-handed, Y up, metres, `f64` on the simulation side and camera-relative
  `f32` on the render side (`renderOrigin`). Large coordinates are expected and supported.
- `RenderEntity` rotation is Euler `YXZ` in radians; compose rotations in your mapper
  and keep the entity list ordered by stable id.
- The render contract is additive and versioned. `entities`/`camera` are JSON-schema-v1
  only: the binary protobuf v2 path does not carry them (it currently drops them on
  re-encode). Use `RenderProtocolMode.JSON` for now.
- Section 3.7 covers the asset path. Static `--model-scene` and dynamic
  `RenderSnapshot.modelInstances` render real glTF/OCPK meshes now; imported
  skinning/animation, LOD and CSM shadow casting are still missing. The space
  scene itself (star, orbits, planets, stations, jump points) is already drawn
  by the client from `RenderBody`/`RenderStar`/`RenderJumpPoint`/`RenderFacility`.

---

## 6. 2D leftovers

If parts of the game are 2D (system minimap, station interior in 2D, tactical overlay):

| Need | Option | Cost |
|---|---|---|
| Minimap / map overlay with sprites | Compose `Canvas` + `SpriteSheet` in `ui-desktop`, reading a read-only snapshot | Low; already used by the system map |
| 2D gameplay rendered by the 3D client | Map to flat `RenderEntity` boxes/spheres on a plane, CHASE camera from above | Low fidelity, no sprites, no transparency |
| True sprite renderer (Sprite2D/TileMap) | Does not exist in the render contract | High: new render channel, both Kotlin and Rust sides |
| Web HUD 2D view | `ui-web/` over the render bridge | Medium; duplicates presentation, no new channel |

Do **not** start a sprite renderer channel as part of the port. Use Compose for the 2D UI
parts and keep the 3D client for the space view.

---

## 7. Determinism and performance pitfalls

These are the ways a port silently breaks.

### Determinism

1. **No wall clock in simulation.** `System.nanoTime` may pace the loop; it must never
   influence a tick result. No `Instant.now`, no `LocalDate.now`, no frame delta.
2. **No `Random.Default` / `kotlin.random`.** Use `SeededRandom` (`:procgen`) and `fork()`
   per stream; persist the seed and every cursor. Hidden RNG in an object is a replay bug.
3. **No hash-order.** Iterate `TreeMap`/sorted lists; sort render entities by stable id or
   serial. `HashMap` iteration order is not stable across JVMs or versions.
4. **One fixed step.** 30 or 60 Hz, caller-driven. Variable delta is not supported in the
   ECS path; `mode-runtime` cadence is in ticks, not seconds.
5. **No parallel systems.** `EcsRunner` runs systems in registration order on the calling
   thread. Do not introduce coroutines into a tick.
6. **Commands flush once per tick.** Structural changes are applied at the boundary;
   systems must not see each other's spawns mid-tick.
7. **Persist every next-tick input.** Timers, cooldowns, AI cursor, wave index, RNG cursor.
   If it influences tick N+1, it belongs in the snapshot.
8. **Stable math across machines.** Use `StrictMath` for trig if cross-machine replay
   matters (`:net-mode` does). Plain `Math` may differ by a few ULPs.
9. **Checksums over logical state only.** Exclude entity indices, generations and render
   sequence numbers; they are storage details.
10. **Idempotent commands.** Command ids are deduplicated; re-sending must not double-apply.

### Performance

1. **Snapshot cost grows with entity count × rate.** Publish at 30 Hz, not per frame.
   Use `RenderSnapshotDelta` or the space-ship channel for high ship counts; the entities
   channel is a full list every time.
2. **8 MiB message limit.** A full snapshot of tens of thousands of ships hits the JSON
   line limit before the GPU does. The delta path exists for that reason.
3. **`query`/`forEach` materialize a sorted snapshot.** Do not call `query` inside a
   per-entity loop; use one `forEach` per system.
4. **`destroy` is O(component keys).** Bulk despawns are fine, per-tick churn of thousands
   of entities is not.
5. **Lua budget is 100k instructions per call.** Do not run a heavy script per entity per
   tick; batch decisions and cache results.
6. **Compose Canvas draw-call count dominates 2D.** Fewer draw calls, not fewer primitives,
   is the optimization that matters.
7. **Jolt worlds are per-world and single-threaded here.** One world, bounded bodies
   (default 1024), simulation on the caller's thread. Jolt's cleaner daemon is not gameplay.

---

## 8. What not to do

- Do not port the scene tree 1:1. Translate responsibilities, not nodes.
- Do not create a `Node`-like base class, a signal system, or a resource loader to feel at
  home. You will duplicate the engine and lose determinism.
- Do not run two sources of truth for position (domain + Jolt + render). Pick one owner.
- Do not put gameplay rules in Compose, React, Lua or the render client.
- Do not add fields to `RenderSnapshot` for gameplay data that the client does not draw.
- Do not bump `SaveFormat.CURRENT_VERSION` or the render schema without the matching
  migration/channel work in the same change.
- Do not use `./gradlew clean`, `git clean`, or force-push while porting. Not needed and
  destructive.
- Do not claim a Godot feature is supported because a module with a similar name exists.
  Check the code and the "missing" rows in [GODOT-COMPATIBILITY.md](GODOT-COMPATIBILITY.md).

---

## 9. Where things are

```text
settings.gradle.kts                 module list; add include(":my-game") here
AGENTS.md                           engineering rules (determinism, saves, UI, tests)
content/                            JSON content: galaxy, systems, hulls, modules, items,
                                    markets, dialogues, activities, factions, blueprints
config/input-map.json               default action map (schema v4)
template-demo/                      copyable vertical slice: ECS + save + render + launcher
ecs-core/ ecs-save/ mode-runtime/   ECS, snapshots, scoped modes
engine-core/                        plugins, phases, typed services
physics/ physics-jolt/              2D deterministic physics, 3D Jolt
galaxy/ space-model/ system-state/  galaxy, systems, ships in space
flight-engine/                      planar flight physics
combat-model/ combat-engine/        combat state and resolution
activity-*/ dialogue/ market-*/     quests, dialogue, economy
reputation/ player-*/ ship-model/   progression and items
world/ world-streaming/             living world and cell streaming
input-actions/                      action map, remapping, profiles
animation-core/ animation-format/   skeletal animation and JSON v1
pathfinding/ steering/              grid/hex A*, steering
render-api/                         versioned render contract (RenderContract.kt)
render-bridge/                      SnapshotMapper, RenderTcpServer, CommandGate
render-client-rs/crates/            native wgpu client, importer, packer, streaming
save-model/ replay-model/           GameSave v1 and replay autosave
world-db/ pocket-worlds/            SQLite world store and ECS repository
ui-desktop/ ui-web/ editor/         Compose UI, web HUD, editor
docs/INDEX.md                       document map
```

Next: [GODOT-COMPATIBILITY.md](GODOT-COMPATIBILITY.md) for the gap-by-gap list, and
[AI-GODOT-MIGRATION-PROMPTS.md](AI-GODOT-MIGRATION-PROMPTS.md) for ready-to-use prompts.
