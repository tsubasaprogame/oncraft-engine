# OnCraft Engine Product Roadmap (public baseline)

**Status:** living technical roadmap (docs-only baseline).  
**Evidence date:** 2026-12-29 (owner direction 09:45).  
**Evidence baseline:** public commit `b3f445bf66d91780cff02d3bda0c7be6d0e9ec08`, `0.1.0-SNAPSHOT`, 103 Gradle include modules (`settings.gradle.kts`), public CI run `52458635702` success (verified from public Actions). 435 locally run tests in ten affected modules, all passed (not whole-engine count). Seven new actual TCP scoped-app-handler tests, all passed.

This is a prioritized, evidence-based roadmap. It is **not** a feature dump and **not** parity claim with Bevy/Godot. It distinguishes **documented** (docs exist), **verified** (CI/tests/code evidence cited), and **unknown** (not evidenced here).

## 1. Product definition (target)

OnCraft is a general-purpose Kotlin/JVM + Rust/wgpu game engine with a deterministic simulation core and a native renderer. Core differentiator: **independent pocket worlds with own clocks/persistence, optional ECS, and authoritative local/dedicated server**. Product-quality bar means a complete, documented, compatibility-managed developer workflow—not only network/protocol slices.

**Explicitly excluded from this public engine export:** private game/content/story/design docs, Compose editor, UI clients/local tooling, private audits. **Included:** native model-scene viewer/editor and `oncraft.ui-document` overlay.

## 2. Evidence baseline (actual)

| Area | Status | Evidence |
|---|---|---|
| Build/version/modules | Verified | `build.gradle.kts` version `0.1.0-SNAPSHOT`; `settings.gradle.kts` 103 include modules (counted from settings). |
| CI | Verified | Public CI `52458635702` success. Path-filtered workflow exists (`CI.md`/`.github/workflows/ci.yml` in repo; details not fully re-audited here). |
| README/product messaging | Documented but stale | `README.md` says "single-player space RPG" while also documenting net/FPS/RPG/destruction/template/model-scene/Lua/ECS flows. Needs product-level rewrite. |
| Godot gap inventory | Documented, historical snapshot | `GODOT-COMPATIBILITY.md` (2026-12-10, commit `8cd338c6`). Useful baseline; drifted as recent scopes changed. Treat rows as snapshot, not current contract. |
| Deterministic core/plugin/input/Lua/save/ECS | Documented; partially verified by targeted actual test evidence | README/docs + module presence. Whole-engine green count unknown in this pass. |
| Native renderer/model-scene | Documented | `MODEL-SCENE-RUNTIME.md`, `RUNNING-NATIVE.md`, renderer crates/tests commands in README. Real GPU behavior partly unknown from this docs-only pass. |
| Pocket worlds/checkpoint | Documented + targeted tests verified | `POCKET_HOST_CHECKPOINT.md`, net-mode/pocket-worlds tests reported (435 across 10 affected modules). v2 disk round-trip and narrow SQLite aggregate bridge documented as test-side examples; not a live migration/durability guarantee. |
| Network app-command lane | Documented + targeted tests verified | `NETWORK_APPLICATION_COMMANDS.md`. Phase 2 handler exists (opt-in). **Blocker:** no persisted dedup/idempotency/handler checkpoint adapter; capture refuses attached handler/quarantine/pending. |
| Editor workflow | Partial/documented | Native model-scene viewer/editor included (`--model-scene`, `--export`, `--bake`, debug UI). Compose editor excluded. Full editor parity not established; evaluate actual native edit, undo/redo, and play workflow independently of the older inventory. |
| Packaging/export | Partial | Windows-first scripts/`:packaging` documented; cross-platform exporter not evidenced. |

## 3. Developer-facing complete workflow (target contract)

This is the workflow OnCraft must make first-class and compatibility-tested:

1. **Create project** — template/project scaffold (engine modules + config + content layout + run script). *Current: partial (`template-demo`, docs/scripts, no single blessed "new project" product flow).*
2. **Import/configure assets & scene** — glTF/GLB/OCPK import/cook, scene document, material overrides, input map. *Current: documented native model-scene/import path; no unified project asset pipeline.*
3. **Define input** — `input-map.json` v4, runtime rebind/profile persistence, platform adapters. *Current: documented/implemented in input stack; desktop/native adapter parity unknown.*
4. **Implement gameplay** — Kotlin plugin/services/ECS/mode-runtime; optional sandboxed Lua command bridge. *Current: documented; stable public gameplay API boundary not cataloged.*
5. **Run/play** — native sample/demo or app host (`play-*.bat`, `EngineApp`/native client). *Current: Windows-script/demo oriented.*
6. **Save/reload/migrate** — save-model v1, ECS snapshot, pocket-host checkpoint, scene/input schema migrations. *Current: multiple contracts; migration policy not unified.*
7. **Package/run** — portable package/demo; optional authoritative server mode. *Current: Windows-first partial; dedicated server productization unknown.*
8. **Optionally network** — local/dedicated authoritative host, pocket worlds, prediction/render demo, app-command lane. *Current: demo-grade/opt-in slices; production ops story incomplete.*

## 4. Public API boundaries (must be explicit)

| Boundary | Intended contract | Current state |
|---|---|---|
| Simulation core (`engine-core`, domain slices) | Deterministic tick/phase/service/plugin contract; no wall clock in deterministic paths. | Documented/stable direction; formal public API catalog missing. |
| Gameplay extension (`EnginePlugin`/`ServiceKey`/ECS/mode-runtime) | Additive plugin wiring + optional ECS/modes. No forced ECS rewrite. | Documented; compatibility guarantees not versioned. |
| Content/scripting (`lua-*`, content JSON) | Sandboxed, allowlisted, deterministic budgeted commands; no direct state mutation. | Documented; public sandbox/API stability policy missing. |
| Render contract (`render-api`, schema v1/v2) | Versioned snapshot/command protocol; Kotlin authoritative, Rust renderer consumes. | Documented; golden compatibility fixtures needed. |
| Asset/scene formats (`scene-model`, import/OCPK, scene-edit) | Versioned, migratable, deterministic cook/load. | Documented partial; migration matrix incomplete. |
| Persistence (`save-model`, `ecs-save`, `pocket-worlds`, checkpoint) | Versioned payloads, explicit restore order, fail-closed. | Multiple contracts documented; unified migration/no-silent-change policy missing. |
| Net transport/control (`net-*`, `net-mode`) | Opt-in, versioned wire, authoritative server decisions. | Documented/targeted tests; persistence/idempotency/ops gaps remain. |

## 5. Platform/support matrix (actual vs target)

| Capability | Actual (evidenced) | Target (0.x) | Unknown/risk |
|---|---|---|---|
| JDK/Gradle JVM build | JDK 17+ / Gradle wrapper documented | LTS JDK baseline + CI matrix declared | Full JDK 17+ vs 21+ distribution policy not pinned here. |
| Kotlin simulation tests | Windows CI path-filtered; local targeted module tests | Required PR CI for touched modules + nightly broader matrix | Whole-engine pass count/flakes unknown. |
| Rust renderer | `cargo test`/fmt documented | CI-checked on supported desktop targets | Non-Windows GPU parity unknown. |
| Windows native client | Primary scripts (`play-*.bat`) documented | Supported dev/runtime path | Packaging/signing/install UX immature. |
| Jolt physics (JVM) | Windows x86-64 native only (docs) | Explicit platform gate; fallback documented | Linux/macOS native availability not evidenced. |
| OpenAL/audio JVM | Module exists; runtime packaging deps risk historically noted in CI docs | Declared supported targets + smoke | Device/headless CI behavior unknown. |
| wgpu backends | Vulkan/DX12-capable adapter needed for GPU probes | Capability matrix + fallback/skip rules | Adapter/driver coverage unknown. |
| Linux/macOS | Not evidenced as supported export/runtime | Best-effort build/test matrix, no false support claim | Must be measured before claiming. |
| Mobile/web/console | No supported release target established here | Out of 0.x unless explicitly scoped | Not in the current release scope. |

## 6. 0.x stabilization / release plan (small, ordered)

No stable release claim. Current is `0.1.0-SNAPSHOT`.

1. **0.1.x — Baseline honesty & contracts**
   - Publish product README/quickstart aligned to actual engine (not SR2-only).
   - Public API/format catalog: module status (stable/experimental/internal), schema versions, migration policy.
   - CI/release checklist: path filters reviewed, required checks named, artifact naming pinned.
   - Acceptance: docs match commands/files; schema catalog lists every versioned format; CI green on declared required jobs.

2. **0.2.x — Compatibility harness**
   - Golden fixtures for render schema v1/v2, save-model, scene/input-map/scene-edit, OCPK manifest, net wire envelopes.
   - "Previous release fixture" replay/load tests pinned in repo (or generated fixture corpus with checksums).
   - Source/ABI checks for selected public JVM modules (binary compatibility validator) and Rust schema snapshots.
   - Acceptance: fixture suite fails on silent change; migration tests pass for N-1 fixtures.

3. **0.3.x — Project workflow vertical slice**
   - One blessed template: create -> load imported scene/input -> run native sample -> save/reload -> package Windows.
   - One command per step documented and CI-smokeable where headless.
   - Acceptance: clean-machine script (Windows) completes; save reload round-trip deterministic for template state.

4. **0.4.x — Network/productization hardening (balanced)**
   - App-command idempotency/persistence adapter (real blocker) + checkpoint handler policy.
   - Dedicated/local authoritative server runbook, reconnect/save/restore limits documented.
   - Acceptance: restart-safe app-command dedup test; checkpoint capture/restore with declared handler policy; no silent state loss.

5. **0.5.x — Platform/export confidence**
   - Windows packaging smoke, Linux/macOS compile/test matrix (where feasible), Jolt/OpenAL capability gates.
   - Acceptance: published support matrix with pass/skip/fail evidence; no unsupported platform marketed as supported.

## 7. Compatibility policy (product)

- **OnCraft backward compatibility (required):** no silent format/wire/behavior changes. Additive fields/defaults preferred. Serialized scene/save/render/input/wire/asset schemas versioned with explicit readers/migrations and golden fixtures. Deprecations documented with removal window; old names/APIs kept as aliases where cheap.
- **Public API discipline:** catalog public modules/types; experimental modules marked; Even before 1.0, designated stable APIs and published data/wire readers keep compatibility. Any unavoidable break requires an explicit reviewed migration/deprecation plan and version boundary; never silently invalidate existing projects.
- **Release verification:** pinned previous-release fixtures, changelog migration section, CI required checks, smoke package run.
- **Optional Godot import/migration (separate, non-goal for runtime parity):** importer/migration tools may improve ergonomics but must not copy Godot implementation or redefine OnCraft runtime semantics. Godot compatibility remains a gap inventory, not a promise.

## 8. First 3 actionable development slices (by impact)

1. **Product baseline + API/format catalog (highest leverage)**
   - Impact: unblocks all compatibility work; fixes stale README positioning.
   - Scope: README/product doc rewrite, module/format status table, schema version index (render/input/scene/scene-edit/save/ecs-save/OCPK/net/checkpoint), deprecation policy.
   - Acceptance: docs-only PR; links resolve; every versioned format named with owner module and migration rule.

2. **Golden compatibility fixture harness**
   - Impact: prevents silent regressions across engine slices.
   - Scope: pinned fixtures + tests for input-map v4, scene-edit v2, save-model v1/checkpoint envelopes, render snapshot/frame JSON/binary schema, net application command envelope.
   - Acceptance: tests fail on byte/schema drift without migration; N/N-1 fixtures load.

3. **Project template vertical slice (Windows)**
   - Impact: proves "engine product" workflow, not isolated demos.
   - Scope: one template project path with imported model scene + input map + Lua/plugin hook + save/reload + package script.
   - Acceptance: scripted smoke run passes; save/reload restores declared state; docs give exact commands.

## 9. Recommended next implementation task (one)

**Task after the initial compatibility fixtures:** Application-command dedupe/persistence adapter (opt-in), engine-neutral, no private game.

**Why next after pinning the compatibility baseline:** current handler is real but not restart-safe; checkpoint refuses attached handler. This blocks authoritative product workflows that need reliable app commands.

**Likely public files (exact candidates):**
- `net-mode/src/main/kotlin/org/oncraft/net/mode/NetworkHost.kt` (handler queue/result integration, capture policy hook)
- `net-mode/src/main/kotlin/org/oncraft/net/mode/ApplicationCommandHandler.kt` (decision/context/result metadata for dedupe key/version)
- `net-mode/src/main/kotlin/org/oncraft/net/mode/PocketHostCheckpoint.kt` (optional bounded dedupe state or explicit handler-persistence adapter contract; versioned/migratable)
- `net-mode/src/main/kotlin/org/oncraft/net/mode/PocketHostCheckpointCodec.kt` (strict encode/decode for any added state)
- `net-mode/src/main/kotlin/org/oncraft/net/mode/` (new small `ApplicationCommandDedupStore`/adapter interface, if needed)
- `net-mode/src/test/kotlin/org/oncraft/net/mode/ApplicationCommandHostTest.kt` (real TCP restart/dedupe/capture cases)
- `net-mode/src/test/kotlin/org/oncraft/net/mode/PocketRuntimeCheckpointTest.kt` or checkpoint-focused net-mode test (compatibility coverage)
- `docs/NETWORK_APPLICATION_COMMANDS.md` and `docs/POCKET_HOST_CHECKPOINT.md` (contract/limits)

**Acceptance criteria:**
- Duplicate commandId (same bound player/command scope as defined) after restart/restore does not re-apply app commit; returns deterministic prior-compatible result or explicit duplicate status (documented).
- Bounded dedupe state is versioned in checkpoint codec (or explicit adapter contract) with strict validation and migration test.
- `captureCheckpoint()` no longer rejects solely because handler is attached when persistence adapter/state is present and valid; still rejects unsafe/quiescent violations.
- Real TCP test: command accepted, host checkpoint saved/restored, duplicate resent => no second app mutation.
- No director-effect reuse, no private game, no ECS requirement, no silent wire change.

## 10. Risks / debt to track

- README/product identity drift (engine-general vs SR2 wording).
- Multiple persistence contracts without one migration playbook.
- App-command persistence/dedup missing (blocker).
- Platform support overclaim risk (Jolt/OpenAL/Windows scripts).
- Godot inventory drift vs code (historical snapshot).
- No public API stability catalog/binary-compat gate.

## 11. Non-goals / guardrails

- No copying Godot implementation.
- No private game exposure or private audit leakage.
- No false "stable/production/Bevy-parity" claim.
- No silent compatibility breaks.
- No big-bang rewrite; prefer small, testable, additive slices.
