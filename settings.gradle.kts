rootProject.name = "oncraft-engine"

include(":core")
include(":physics")
// Opt-in 3D physics backed by Jolt Physics (JNI). Additive; does not replace :physics.
include(":physics-jolt")
// Deterministic CPU skeletal animation (no GPU, native or UI dependencies).
include(":animation-core")
// Versioned JSON skeleton/clip format. Keeps Jackson out of :animation-core.
include(":animation-format")
// Forza Data Out telemetry parsing and the telemetry-derived Jolt vehicle preset.
include(":forza-telemetry")

// Workstream K: deterministic portable Windows x86-64 package for the race demo.
include(":packaging")
include(":entity-model")
include(":template-model")
include(":item-model")
include(":event-model")
include(":event-engine")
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
include(":galaxy-model")
include(":galaxy-engine")
include(":player-model")
include(":player-engine")
include(":multiplayer-model")
include(":multiplayer-engine")
include(":save-model")

// Versioned authoring scene format and reflection metadata for editor tooling.
// Separate from GameSave v1: a scene document is an input asset, not runtime state.
include(":scene-model")
include(":dialogue-model")
include(":dialogue-engine")
include(":world-model")
include(":world-engine")
include(":reputation-model")
include(":reputation-engine")
include(":faction-model")
include(":content-validator")
include(":combat-model")
include(":combat-engine")
include(":audio-engine")

// Engine: plugins, phases and deterministic schedules.
include(":engine-core")

// Engine wave C: content-hash asset import, cache and hot reload.
include(":asset-pipeline")

// Transport-agnostic, versioned network protocol foundation (schema v1).
include(":net-protocol")
// Runnable host-authoritative network mode over loopback TCP.
include(":net-mode")
// Visible network demo: WorldSnapshot -> RenderSnapshot -> render TCP -> native client.
include(":net-render-demo")

include(":session-api")

include(":slices-core")
include(":slices-content")
include(":slices-registry")
include(":slices-domain")
include(":slices-player")
include(":slices-session")
include(":slices-root")

include(":activity-model")
include(":stat-model")
include(":stat-engine")
include(":social-model")
include(":social-engine")
include(":market-model")
include(":market-engine")
include(":activity-engine")

include(":primitive-annotation")
include(":primitive-catalog")
include(":primitive-catalog-ksp")

include(":render-api")
// Opt-in binary schema v2 transport (envelope + frame codec).
include(":render-protocol-v2")
include(":render-bridge")

// Runnable FlatOut-style race demo over Jolt + the native renderer.
include(":race-demo")
