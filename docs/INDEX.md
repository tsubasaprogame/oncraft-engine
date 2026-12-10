# OnCraft Engine documentation

Public engine documentation. Game content, internal design documents and
private tooling are not part of this export.

## Start here

- [README](../README.md) - capabilities, quick start, build and test.
- [Engine plugins](ENGINE-PLUGINS.md) - plugin graph, typed services, groups and diagnostics.
- [ECS](ECS-CORE.md) - entities, components, queries, deferred commands and plugin wiring.
- [ECS snapshots](ECS-SAVE.md) - versioned JSON snapshot/restore and typed codecs.
- [World streaming](WORLD-STREAMING.md) - cells, LOD/hysteresis, budgets, prediction and pinning.
- [World streaming OCPK](WORLD-STREAMING-OCPK.md) - cell payload, pack writer and caller-driven source.
- [World DB](WORLD-DB.md) - SQLite pocket worlds, cells, ECS snapshots and command journal.
- [Pocket worlds](POCKET-WORLDS.md) - repository, exact ECS restore and CLI checksums.
- [Game template](TEMPLATE.md) - deterministic ECS + pocket-world + render starter.
- [Lua scripting](LUA-SCRIPTING.md) - sandbox, deterministic RNG and host command boundary.
- [Lua game bridge](LUA-GAME-BRIDGE.md) - allowlisted commands applied to NetworkWorld.
- [glTF import](GLTF-IMPORT.md) - deterministic glTF/GLB, textures, skins and meshopt LOD.
- [Render streaming](RENDER-STREAMING.md) - OCPK cell loading with GPU asset leases.
- [KTX2](KTX2.md) - KTX2 container parsing and GPU upload for compressed textures.
- [Destruction](DESTRUCTION.md) - damage graph, detach cascades and Jolt breakable parts.
- [Destruction demo](DESTRUCTION-DEMO.md) - visible breakable-assembly slice.

## Gameplay foundations

| Document | Topic |
|---|---|
| [Pathfinding](PATHFINDING.md) | Grid/hex/graph A*, Dijkstra, flow fields and smoothing |
| [Procgen](PROCGEN.md) | SplitMix64 streams, seeded tables and dungeon generation |
| [Behavior tree](BEHAVIOR-TREE.md) | Tick-based decisions, blackboard, decorators and traces |
| [Steering](STEERING.md) | Seek/arrive/pursue, boids, obstacle avoidance and path following |
| [Turn scheduler](TURN-SCHEDULER.md) | Initiative, rounds, phases, action points and timed effects |
| [Card core](CARD-CORE.md) | Card zones, seeded shuffle/draw and visibility |
| [Input actions](INPUT-ACTIONS.md) | Device-agnostic controls, contexts, dead zones and buffering |
| [Race rules](RACE-RULES.md) | Countdown, laps, standings and waypoint AI |

## AI

- [AI core](AI-CORE.md) - provider-neutral runtime, conversations, tools and offline fallback.
- [OpenAI adapter](AI-OPENAI.md) - Chat Completions, tools, SSE streaming and error mapping.

## Rendering and assets

- [Animation](ANIMATION.md) - skeletons, clips, FSM and JSON format.
- [Scene preview](SCENE_PREVIEW.md) - headless SceneDocument preview and persistent session protocol.
- [Debug UI](DEBUG-UI.md) - native egui inspector, snapshot hot reload and stats.

## Networking

- [Network mode](NETWORK-MODE.md) - loopback TCP framing, host/client and deterministic world.
- [Network prediction](NET-PREDICTION.md) - client-side prediction, reconciliation and replay.
- [Network render](NET-RENDER.md) - snapshots to render entities, render TCP and native input.
- [Network notes](NETWORK.md) - history and boundaries of the network model.

## Working rules

- Kotlin is authoritative for simulation, save/replay and gameplay commands.
- JSON schema v1 and save/replay v1 are the stable contracts.
- Deterministic paths must not use wall clocks, unseeded RNG or hash-order iteration.
- The renderer consumes versioned DTOs only; domain types never cross render TCP.
- [2026-12-10 foundations audit](AUDIT-2026-12-10-FOUNDATIONS.md) - findings, fixes and deferred items.
- [Licensing policy](LICENSING.md), [third-party inventory](THIRD-PARTY.md) - permissive dependencies, exceptions and CI gates.
- [Hi-Z occlusion](RENDER-HIZ-OCCLUSION.md) - depth pyramid, conservative test, PBR/vegetation culling, reprojection and fallback.
- [Render audit 2026-12-10](RENDER-AUDIT-2026-12-10.md) - clippy debt cleanup and hot-path audit.
