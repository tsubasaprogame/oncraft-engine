# OnCraft Engine documentation

- [Engine product roadmap and compatibility policy](ENGINE_PRODUCT_ROADMAP.md)


Public engine documentation. Game content, internal design documents and
private tooling are not part of this export.

## Start here

- [README](../README.md) - capabilities, quick start, build and test.
- [Module consolidation](MODULE-CONSOLIDATION.md) - graph audit, merged modules, convention plugins and roadmap.
- [Engine plugins](ENGINE-PLUGINS.md) - plugin graph, typed services, groups and diagnostics.
- [CI policy](CI.md) - changed-path filters, PR/main split and hosted-runner budget.
- [ECS](ECS-CORE.md) - entities, components, queries, deferred commands and plugin wiring.
- [ECS snapshots](ECS-SAVE.md) - versioned JSON snapshot/restore and typed codecs.

## Gameplay foundations

| Document | Topic |
|---|---|
| [Pathfinding](PATHFINDING.md) | Grid/hex/graph A*, Dijkstra, flow fields and smoothing |
| [Navmesh](NAVMESH.md) | Recast/Detour build, path/ray/random queries and crowd |
| [FPS](FPS.md) | CharacterVirtual controller, hitscan, `SET_FPS_INPUT`, first-person camera and viewmodel |
| [Procgen](PROCGEN.md) | SplitMix64 streams, seeded tables and dungeon generation |
| [Behavior tree](BEHAVIOR-TREE.md) | Tick-based decisions, blackboard, decorators and traces |
| [Steering](STEERING.md) | Seek/arrive/pursue, boids, obstacle avoidance and path following |
| [Turn scheduler](TURN-SCHEDULER.md) | Initiative, rounds, phases, action points and timed effects |
| [Card core](CARD-CORE.md) | Card zones, seeded shuffle/draw and visibility |
| [Input actions](INPUT-ACTIONS.md) | Device-agnostic controls, physical keys, contexts, dead zones, ramp and buffering |
| [Input Map](INPUT-MAP.md) | Versioned actions/bindings v4, remapping, profiles and persistence |
| [Native input map](INPUT-MAP-NATIVE.md) | Native loading, physical keys, runtime contexts/priority, InputRouter ownership and egui rebinding |
| [Scene format](SCENE_FORMAT.md) | Versioned SceneDocument v1 and canonical ordering |
| [Prefab format](PREFAB_FORMAT.md) | Typed prefab parameters, bindings and validation |
| [Runtime modes](RUNTIME-MODES.md) | Per-mode ECS/events and render publication gates |
| [Race rules](RACE-RULES.md) | Countdown, laps, standings and waypoint AI |
| [Lua scripting](LUA-SCRIPTING.md) | Sandbox, deterministic RNG, budget and command boundary |
| [Lua game bridge](LUA-GAME-BRIDGE.md) | Allowlisted commands applied to NetworkWorld |
| [Game template](TEMPLATE.md) | Deterministic ECS + pocket-world + render starter |

## Godot migration

- [Migration guide](GODOT-MIGRATION.md) - compatibility matrix, concept mapping and a one-day vertical-slice plan.
- [Compatibility gaps](GODOT-COMPATIBILITY.md) - per-feature status, workarounds and roadmap.
- [Migration tool](GODOT-MIGRATION-TOOL.md) - `project.godot` input conversion, report and CLI; optional headless Godot 4.x `.glb` scene export and advisory `gdtoolkit` GDScript analysis.
- [AI migration prompts](AI-GODOT-MIGRATION-PROMPTS.md) - copy-paste prompts for Claude, Codex, Kimi and other agents.

## AI

- [AI core](AI-CORE.md) - provider-neutral runtime, conversations, tools and offline fallback.
- [OpenAI adapter](AI-OPENAI.md) - Chat Completions, tools, SSE streaming and error mapping.
- [ONNX adapter](AI-ONNX.md) - CPU tensor/session foundation and native lifecycle.

## Rendering and assets

- [Animation](ANIMATION.md) - skeletons, clips, crossfade FSM and JSON format.
- [Debug UI](DEBUG-UI.md) - same-window egui inspector, hotkeys and hot reload.
- [Render audit](RENDER-AUDIT-2026-12-10.md) - clippy debt cleanup and hot-path audit.
- [Hi-Z occlusion](RENDER-HIZ-OCCLUSION.md) - depth pyramid, PBR/vegetation culling, reprojection and fallback.
- [High-end plan](RENDER-HIGH-END-PLAN.md) - renderer roadmap and acceptance scenes.
- [Render performance](RENDER-PERF.md) - frame budgets and profiling notes.
- [Render backend contract](render-backend-contract.md) - backend boundaries.
- [Scene preview](SCENE_PREVIEW.md) - headless SceneDocument preview and persistent session protocol v1 (PNG) / v2 (raw RGBA8, camera-only delta, revision cancel).
- [glTF import](GLTF-IMPORT.md) - deterministic glTF/GLB, textures, skins and meshopt LOD.
- [Model scene runtime](MODEL-SCENE-RUNTIME.md) - imported glTF/GLB/OCPK scenes, GPU-skinned clips with 0.18 s crossfade, per-instance animation and bone attachments, state machines, five-slot PBR textures and material overrides (including named `--model` targets), the play-in-editor, `oncraft.scene-edit` v2 and standalone baking.
- [Shader materials](SHADER-MATERIALS.md) - `oncraft.shader-material` v1: user WGSL material over a shared imported-scene ABI (group0 frame/CSM, group1 textures/parameters), CPU validation through naga and limits.
- [Particles](RENDER-PARTICLES.md) - opt-in GPU billboards, data-driven `particleEmitters`, presets, deterministic stateless spawning, LOD/budget and attachments.
- [RPG demo](RPG.md) - `play-rpg.bat`, original RPG slice, `SET_RPG_INPUT` and `rpgHud`.
- [IRON YARD](IRON-YARD.md) - Derby Six demolition derby demo, `SET_IRON_YARD_INPUT`/`ironYardHud`/`ironYardScene` and `IYS1` scene rendering.
- [UI Document](UI-DOCUMENT.md) - versioned native overlay document v3 (v1/v2 still load): anchored/clamped windows, nested panels, lists, buttons, tooltips, PNG image widgets, palette themes plus collapsible/scrollable/modal/`zIndex` windows, logical HUD pixels and limits.
- [UI Control](UI-CONTROL.md) - opt-in loopback control endpoint for the native client: line-JSON v1, mandatory token, action listing and invoke through the click dispatcher with logical HUD `rect`s; UI-document actions only, no gameplay authority.
- [Asset pack](ASSET-PACK.md) - OCPK v1 container, reader/registry and streaming.
- [KTX2](KTX2.md) - KTX2 formats, upload, BC7 encoding and feature gating.
- [Render streaming](RENDER-STREAMING.md) - OCPK cell loading with GPU asset leases.
- [World units](WORLD-UNITS.md) - metre-based coordinates, f64 origin and camera-relative rendering.

## Networking

- [Network mode](NETWORK-MODE.md) - TCP framing, host/client, LAN bind, reconnect grace, rate limit and deterministic world.
- [Network prediction](NET-PREDICTION.md) - client-side prediction, reconciliation and interpolation.
- [Network render](NET-RENDER.md) - snapshots to render entities, render TCP and native input.
- [Network notes](NETWORK.md) - history and boundaries of the network model.
- [TLS](NET-TLS.md) - encrypted transport, keystores and shared-secret auth.
- [LAN discovery](NET-DISCOVERY.md) - UDP room announcements, bounded listener and CLI.

## Persistence and worlds

- [Save format](SAVE_FORMAT.md) - GameSave v1 sections, version checks and atomic writes.
- [World DB](WORLD-DB.md) - SQLite pocket worlds, cells, ECS snapshots and command journal.
- [Pocket worlds](POCKET-WORLDS.md) - repository, exact ECS restore and CLI checksums.
- [World streaming](WORLD-STREAMING.md) - cells, LOD/hysteresis, budgets, prediction and pinning.
- [World streaming OCPK](WORLD-STREAMING-OCPK.md) - cell payload, pack writer and caller-driven source.

## Audio, licensing and audits

- [Audio codecs](AUDIO-CODECS.md) - permissive WAV/OGG/MP3/FLAC and optional LGPL isolation.
- [LICENSING](LICENSING.md) - add-dependency policy, compatibility rules and the scoped bundled OpenJDK runtime exception.
- [THIRD-PARTY](THIRD-PARTY.md) - dependency inventory, scoped bundled OpenJDK runtime and exceptions.
- [Foundations audit](AUDIT-2026-12-10-FOUNDATIONS.md) - Kotlin audit fixes and deferred items.

## Research and plans

- [Input actions and UI document plan](TD-238-input-actions-research-plan.md) - T1-T8 gaps, decisions and status for `:input-actions` and `oncraft.ui-document`.
- [UI/input research](GITHUB-RESEARCH-UI-INPUT.md) - 19 projects surveyed for input and UI patterns.
- [Game UI research](GITHUB-RESEARCH-GAME-UI.md) - 30+ open games and 25+ UI libraries across genres, with stars, licenses and permissive references (2026-12-14).
- [UI agency plan](PLAN-UI-AGENCY.md) - stages A0-A8 for agent UI control, observation and director effects: invariants, acceptance checks and blockers.

## Working rules

- Kotlin is authoritative for simulation, save/replay and gameplay commands.
- JSON schema v1 and save/replay v1 are the stable contracts.
- Deterministic paths must not use wall clocks, unseeded RNG or hash-order iteration.
- The renderer consumes versioned DTOs only; domain types never cross render TCP.
- New modules use the `build-logic` convention plugins instead of copy-pasted build blocks.
