pluginManagement {
    // Shared Gradle conventions (Kotlin library, Jackson, application, JUnit,
    // render coverage). Kept in a separate included build so module scripts stay
    // declarative and the plugin classpath does not leak into :core.
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "oncraft"

include(":core")

// Device-agnostic, deterministic action/input mapping (no native, UI or clock dependency).
include(":input-actions")

// Server-authoritative capability model for agent UI control, observation and
// director effects: roles, capability matrix, effect allowlist and stable codes.
// Pure JVM; no Compose, net, Jackson or clock dependency.
include(":ui-control")

// Godot project/input migration: parses project.godot, emits oncraft.input-map v1
// and a deterministic migration report. Depends on :input-actions; no game content.
include(":godot-migrate")

// Deterministic seeded generation primitives: SplitMix64 streams, collection/table helpers,
// weighted tables and a dependency-free dungeon generator. Depends on :core only.
include(":procgen")

// Deterministic card/deck/zone primitives: typed ids, deck construction, per-player zones,
// seeded shuffle/draw/reshuffle, events and viewer-safe snapshots. Depends on :core and :procgen.
include(":card-core")

// Engine: plugins, phases and deterministic schedules.
include(":engine-core")

// Deterministic, genre-agnostic pathfinding: square grids, axial hex grids,
// weighted graphs and per-goal flow fields. Depends on :core only.
include(":pathfinding")

// Deterministic local steering and avoidance for RTS units, crowds, NPCs, boids and
// vehicles. Complements :pathfinding (global routes) with local forces. Depends on :core only.
include(":steering")

// Recast/Detour navmesh generation, queries and crowd steering (recast4j, Zlib).
// Pure JVM, deterministic for identical inputs; no renderer or platform dependency.
include(":navmesh")

// First-person character controller, hitscan weapon and arena world on top of
// :physics-jolt. Deterministic fixed-step simulation; no UI or renderer dependency.
include(":fps-core")

// Runnable FPS arena demo: Jolt world -> RenderSnapshot -> native wgpu client.
include(":fps-demo")

// Runnable original RPG vertical slice: Cinderwatch escape -> Thornvale road ->
// Alderwatch Spear Gate, with an additive RPG HUD channel.
include(":rpg-demo")

// Deterministic, genre-agnostic ECS foundation: entities, typed components,
// stable queries, deferred structural commands and engine-plugin wiring.
include(":ecs-core")

// Versioned JSON persistence for ECS worlds: typed component codecs, exact
// entity id/generation restoration and deterministic snapshots. Keeps Jackson
// out of :ecs-core.
include(":ecs-save")

// Scoped runtime modes: per-mode ECS worlds, mode-owned event subscriptions,
// explicit active/background tick cadence and a render-publication gate.
// Depends on :core, :ecs-core, :event and :engine-core; no renderer changes.
include(":mode-runtime")

// Deterministic, tick-based behavior trees for NPC/enemy/agent decision logic.
// Pure Kotlin/JVM, depends on :core only; not an ECS and not a planner.
include(":behavior-tree")

// Deterministic turn/round scheduling for turn-based genres: initiative order,
// interrupts, phases, action points and timed status entries. Depends on :core only.
include(":turn-scheduler")

// Content-agnostic, deterministic world streaming coordinator: cell rings, LOD bands,
// hysteresis, per-tick budgets, prediction, pinning and an adapter boundary. Depends on :core only.
include(":world-streaming")

// OCPK cell-pack adapter for :world-streaming plus a deterministic headless demo.
// Depends on :world-streaming, :asset-pipeline and :core; no renderer/GPU dependency.
include(":world-streaming-ocpk")

// Persistent pocket-world storage over SQLite: worlds, streamed cells, ECS entity
// snapshots and a caller-owned command log. Depends on :core and sqlite-jdbc only;
// it is a persistence layer, not a replacement for GameSave v1 or the game clock.
include(":world-db")

// End-to-end pocket-world persistence: metadata, versioned ECS snapshots, cells and
// a deterministic command journal over :world-db, plus a headless CLI demo.
include(":pocket-worlds")

// Copyable "start here" game template: deterministic ECS + seeded pickup spawning,
// pocket-world save/load, schema-v1 RenderSnapshot and the native launcher smoke path.
include(":template-demo")

// Deterministic 2D physics (float32, cross-machine stable).
include(":physics")
// Opt-in 3D physics backed by Jolt Physics (JNI). Additive; does not replace :physics.
include(":physics-jolt")
// Pure deterministic damage, detach and plastic-deformation proxy model for breakable parts.
include(":destruction-core")
// Minimal Jolt breakable-parts vertical slice: fixed constraints, impact bridge, detach lifecycle.
include(":destruction-jolt")

// Runnable destruction demo: Jolt breakable assembly -> render entities -> native window.
include(":destruction-demo")
include(":iron-yard-demo")
// Deterministic CPU skeletal animation (no GPU, native or UI dependencies).
include(":animation-core")
// Versioned JSON skeleton/clip format. Keeps Jackson out of :animation-core.
include(":animation-format")
include(":entity-model")
include(":template-model")
include(":item-model")
include(":event")
include(":inventory-model")
include(":character-model")
include(":ship-model")
include(":blueprint-model")
include(":space-model")
include(":system-state")
include(":tick-model")
include(":replay-model")
include(":flight-engine")
include(":blueprint-engine")
include(":i18n")
include(":formula")
// Consolidated galaxy model + engine: routes, jumps, fuel and GalaxyState.
include(":galaxy")
include(":player-model")
include(":player-engine")
include(":multiplayer-model")
include(":multiplayer-engine")
include(":save-model")
// Versioned authoring scene format and reflection metadata for the editor.
// Separate from GameSave v1: a scene document is an input asset, not runtime state.
include(":scene-model")
include(":app")
// Consolidated dialogue model + engine: content schema plus runtime sessions.
include(":dialogue")
// Consolidated world model + engine: persistent instances, NPC state and LOD sim.
include(":world")
include(":reputation")
include(":faction-model")
include(":content-validator")
include(":ui-desktop")

// Engine editor shell (Compose Desktop). Read-only first slice: no gameplay
// commands, no render bridge; the live game UI and B8 reference are untouched.
include(":editor")
include(":combat-model")
include(":combat-engine")
include(":audio-engine")
include(":audio-openal")

// OPTIONAL, NON-DEFAULT codecs: MP3 (JLayer) and FLAC (jFLAC) are LGPL-2.1.
// The module is never a dependency of :audio-openal by default and must be
// omitted from public/permissive exports. See docs/AUDIO-CODECS.md.
include(":audio-codecs-lgpl")

// TD-6c: session API
include(":session-api")

// TD-6c: slices
include(":slices-core")
include(":slices-content")
include(":slices-registry")
include(":slices-domain")
include(":slices-player")
include(":slices-session")
include(":slices-root")

// TD-21: Activities
include(":activity-model")
include(":stat")
// Consolidated social model + engine: actions, checks, effects and witnesses.
include(":social")
include(":market-model")
include(":market-engine")
include(":activity-engine")

// ACTIVITY Фаза 1: KSP-каталог примитивов.
// Два модуля:
//   :primitive-catalog       — PrimitiveEntry + аннотация @PrimitiveDoc + тесты каталога
//   :primitive-catalog-ksp   — KSP-процессор
// Аннотация раньше жила отдельным :primitive-annotation; её единственным
// потребителем был каталог, поэтому она слита в :primitive-catalog.
include(":primitive-catalog")
include(":primitive-catalog-ksp")

// ACTIVITY Фаза 5: мини-игры как отдельный слой.
// Контракт (Minigame) и игры (BomberGame) не зависят ни от UI,
// ни от :activity-model — проверяется LayerRulesTest.
include(":minigame-model")

// Engine wave C: content-hash asset import, cache and hot reload.
include(":asset-pipeline")

// Sandboxed, deterministic Lua scripting for gameplay/modding (LuaJ 3.0.1).
// Scripts read a host snapshot and queue allowlisted commands; no engine mutation, IO or network.
include(":lua-scripting")

// Deterministic bridge from the sandboxed Lua runtime to the generic host-authoritative
// NetworkWorld: read-only snapshots, allowlisted thrust/turn/brake commands, caller-owned ticks.
include(":lua-game-bridge")

// Model-agnostic neural/AI runtime foundation: typed requests, tool calling,
// deterministic offline fallback. No model, HTTP client or native inference here.
include(":ai-core")
// OpenAI-compatible Chat Completions adapter (JDK HttpClient, SSE streaming).
include(":ai-openai")
// CPU-only ONNX Runtime tensor/session foundation for local inference. Loads caller-supplied
// models only: no bundled weights, no tokenizer, no network, no GPU execution provider.
include(":ai-onnx")

// Transport-agnostic, versioned network protocol foundation (schema v1).
// No sockets, threads, gameplay integration or render contract changes yet.
include(":net-protocol")

// Runnable host-authoritative network mode over loopback TCP: framed transport,
// deterministic generic world, headless demo. No render/race integration.
include(":net-mode")

// Optional JDK TLS (javax.net.ssl) and shared-secret authentication layered on the
// framed transport. Default plaintext path stays unchanged; no runtime dependency added.
include(":net-tls")

// Unauthenticated UDP room announcements for LAN discovery: a versioned datagram codec,
// a beacon and a bounded listener. Advertises host/port only, never secrets or world state.
include(":net-discovery")

// Deterministic client-side prediction and reconciliation for the generic host-authoritative
// world: bounded input history, replay, error metrics and a socket-free simulation demo.
include(":net-prediction")

// Client-side bridge from canonical network world snapshots to the existing
// render TCP transport, plus a solo host/client/render demo and launcher smoke.
include(":net-render-demo")

// Внешний рендер: контракт без доменных и UI-зависимостей.
include(":render-api")
// Opt-in binary schema v2 transport (envelope + frame codec).
include(":render-protocol-v2")
include(":render-snapshot-client")
include(":demo-bot")
include(":render-bridge")
include(":render-lwjgl")

// Pure JVM race rules: tick-driven countdown, laps, standings and the waypoint AI driver.
include(":race-rules")

// Runnable Jolt race demo: physics simulation -> render snapshot -> native chase camera.
include(":race-demo")

// Forza Horizon data-out parser/recorder and offline vehicle-preset estimator.
include(":forza-telemetry")

// Workstream K: deterministic portable Windows x86-64 package for the race demo.
include(":packaging")
