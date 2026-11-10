# Universal 2D Physics Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement and integrate deterministic 2D collisions, dynamics, impulses, CCD, and destruction while preserving OnCraft's arcade ship movement.

**Architecture:** An independent `:physics` engine uses generic bodies/shapes/materials and ordered events. `SystemPhysicsAdapter` maps domain state, ephemerides, combat impulses, and deterministic destruction recipes; `FlightEngine` remains authoritative for arcade ship velocity and controls.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, JUnit 5.11.4.

**Spec:** `docs/superpowers/specs/2026-11-01-physics-foundation-design.md`

## Global Constraints

- Work only in `.worktrees/physics-foundation` on `feat/physics-foundation`; never touch the owner's combat HUD or Activity work.
- No UI/HUD/Activity/Compose/OpenGL/Vulkan changes and no production dependencies in `:physics`.
- No genre-specific body classes or solver branches, JNI, runtime fracture, internal RNG, wall clock, hash-order dependence, or parallel streams.
- Nontrivial math is centralized in `PhysicsMath` using `StrictMath`; other production files ban `Math.`/`kotlin.math.`.
- `FlightEngine` retains arcade velocity/heading/autopilot; ships and ephemeris bodies are kinematic.
- Physics uses fixed 60 Hz substeps inside logical 30 Hz ticks; all external changes/events apply at deterministic boundaries.
- Broadphase warmed 200-body rebuild allocates zero bytes on the calling thread; timing reports have no arbitrary default threshold.
- TDD RED→GREEN, fresh implementer/reviewer per task, atomic commits, JDK 17 via `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.

## Review Focus

- Negative cells, rotated bounds, multi-cell deduplication, and stale rebuilds: Tasks 1–3.
- Coincident centers, touching features, canonical normals, and NaN-free manifolds: Task 5.
- Kinematic/dynamic response, point impulses, ground-vehicle friction, and insertion permutations: Task 6.
- Thin obstacles, moving kinematic bodies, equal TOI, and fixed CCD caps: Task 7.
- Reentrant destruction, stale bodies after replace/transition, replay ordering, and no-contact baseline equality: Tasks 8–10.

---

### Task 1: Module, geometry, and architecture boundary

**Files:** `settings.gradle.kts`, `core/.../LayerRulesTest.kt`, `physics/build.gradle.kts`, `physics/src/main/kotlin/org/oncraft/physics/{Vec2,PhysicsShape,PhysicsBody,PhysicsMath}.kt`, `physics/src/test/kotlin/org/oncraft/physics/PhysicsBodyTest.kt`.

**Interfaces:** `Vec2`; convex `Circle/Box/Polygon`; `PhysicsBody` with cached world AABB, `setPosition`, and `setPose(x,y,angle)`.

- [ ] **Step 1:** Write failing tests for all shape bounds, rotation, movement, polygon copying/convexity, negative coordinates, invalid/non-finite geometry, and physics-specific architecture rules.
- [ ] **Step 2:** Run `:physics:test` and `:core:test --tests "org.oncraft.arch.LayerRulesTest"`; verify RED because module/geometry are absent.
- [ ] **Step 3:** Register the standard Kotlin/JVM module and implement geometry with bounds recomputed only on pose changes.
- [ ] **Step 4:** Repeat tests; verify GREEN.
- [ ] **Step 5:** Commit `feat: add deterministic physics shapes`.

### Task 2: Deterministic uniform-hash-grid broadphase

**Files:** `UniformHashGridBroadphase.kt`, `UniformHashGridBroadphaseTest.kt`, `UniformHashGridDeterminismTest.kt`.

**Interfaces:** `rebuild(bodies)`, `pairCount`, `firstEntityId(index)`, `secondEntityId(index)`.

- [ ] **Step 1:** Write failing brute-force equivalence tests: negative/exact/diagonal cells, multi-cell dedup, large/small bodies, self-pairs, empty/rebuild, invalid cell size, duplicate IDs, result bounds, reversed/LCG-shuffled input.
- [ ] **Step 2:** Run the two broadphase test classes; verify RED.
- [ ] **Step 3:** Implement reusable cell/pair arrays with actual-AABB filtering and canonical insertion sort; no result lists/pair objects/unordered hash collections.
- [ ] **Step 4:** Run physics tests and LayerRulesTest; verify GREEN.
- [ ] **Step 5:** Commit `feat: add deterministic physics broadphase`.

### Task 3: 200-body allocation and timing acceptance

**Files:** `UniformHashGridBenchmarkTest.kt`, `docs/3D-ROADMAP.md`.

- [ ] **Step 1:** Add failing `ThreadMXBean` allocated-bytes assertion over repeated warmed rebuilds of 200 mixed bodies; verify candidate correctness and record median/p95 without a timing gate.
- [ ] **Step 2:** Run benchmark test; verify RED on real allocations.
- [ ] **Step 3:** Remove only measured rebuild allocations without changing contracts.
- [ ] **Step 4:** Run `:physics:check :core:check`; verify GREEN.
- [ ] **Step 5:** Record evidence and commit `test: verify physics broadphase allocations`.

### Task 4: Body types, materials, filters, and fixed world

**Files:** `BodyType.kt`, `Transform.kt`, `PhysicsMaterial.kt`, `CollisionFilter.kt`, `BodyDef.kt`, `PhysicsConfig.kt`, `PhysicsWorld.kt`, corresponding tests.

**Interfaces:** `STATIC/KINEMATIC/DYNAMIC`, `MotionMode`, `BodyDef`, `PhysicsWorld.addBody/removeBody/body`, `setKinematicPose`, `step`.

- [ ] **Step 1:** Write failing mass/inertia, invalid config/body, mutual category/mask, duplicate ID, body-order, and fixed-dt tests for every shape/type.
- [ ] **Step 2:** Verify RED.
- [ ] **Step 3:** Implement shape-derived mass properties and deterministic world storage; static/kinematic inverse mass/inertia are zero.
- [ ] **Step 4:** Verify GREEN and architecture checks.
- [ ] **Step 5:** Commit `feat: add universal physics body model`.

### Task 5: Convex narrowphase and stable manifolds

**Files:** `ContactManifold.kt`, `ContactPoint.kt`, internal circle/SAT/clipping collision files and tests.

**Interfaces:** ordered candidate pair → zero/one manifold with canonical normal and at most two stable contact points.

- [ ] **Step 1:** Write failing tests for separated/touching/overlapping/contained circles, circle vs rotated box/polygon, convex SAT, vertex/edge contacts, coincident centers, symmetric dispatch, and insertion permutations.
- [ ] **Step 2:** Verify RED.
- [ ] **Step 3:** Implement all shape-pair dispatch with deterministic normals/features and finite fallback for degenerate contact data.
- [ ] **Step 4:** Verify GREEN.
- [ ] **Step 5:** Commit `feat: detect convex physics contacts`.

### Task 6: Fixed-step dynamics, impulses, and friction

**Files:** solver/integration/event files and `PhysicsWorldDynamicsTest.kt`, `PhysicsVehicleContractTest.kt`.

**Interfaces:** `applyForce/applyImpulse` with optional world point; ordered `Impact`; dynamic transform readback.

- [ ] **Step 1:** Write failing tests for static/kinematic impulse immunity, restitution, tangent friction, angular point impulse, damping, kinematic pushing dynamic, and shuffled insertion equality. A synthetic ground vehicle uses only dynamic box/force/friction/damping.
- [ ] **Step 2:** Verify RED.
- [ ] **Step 3:** Implement fixed sequential impulses, position correction, damping, force integration, and one ordered impact per pair per step.
- [ ] **Step 4:** Verify GREEN.
- [ ] **Step 5:** Commit `feat: solve physics contacts and impulses`.

### Task 7: CCD and constrained kinematic movement

**Files:** swept-bounds/TOI files, `PhysicsCcdTest.kt`.

**Interfaces:** `MotionMode.CONTINUOUS`, `moveKinematic(entityId,target)` returning authoritative actual pose.

- [ ] **Step 1:** Write failing tunneling tests for fast circle/box/polygon vs thin obstacles, dynamic vs moving kinematic, exact free movement, equal TOI IDs, and iteration caps.
- [ ] **Step 2:** Verify RED.
- [ ] **Step 3:** Implement swept AABB and deterministic conservative advancement with fixed caps; keep rotational motion discrete.
- [ ] **Step 4:** Verify GREEN.
- [ ] **Step 5:** Commit `feat: prevent physics tunneling`.

### Task 8: Generic destruction and fragment lifecycle

**Files:** `PhysicsEvent.kt`, lifecycle command buffer/tests.

**Interfaces:** `destroyBody`, `spawnFragment`, ordered `BodyDestroyed/FragmentSpawned`; no HP or content rules.

- [ ] **Step 1:** Write failing tests for deferred/reentrant destruction, fragment activation next step, stable event order, duplicate commands, and fragment participation as ordinary dynamic bodies.
- [ ] **Step 2:** Verify RED.
- [ ] **Step 3:** Implement boundary-only lifecycle application and ordered events.
- [ ] **Step 4:** Verify GREEN.
- [ ] **Step 5:** Commit `feat: add deterministic physics destruction lifecycle`.

### Task 9: System adapter, ephemerides, and replay-safe integration

**Files:** `slices-session/.../SystemPhysicsAdapter.kt`, physics snapshot state, `SystemSession` combat/non-combat hook, adapter/integration/replay tests.

**Interfaces:** domain pose/body mapping, two substeps per logical tick, sorted dynamic snapshot/restore, ordered event translation.

- [ ] **Step 1:** Write failing tests proving no-contact state equality, kinematic ship collision constraint without velocity changes, moving planet/moon poses, identical combat/non-combat hook behavior, replace/transition cleanup, and save/replay restoration.
- [ ] **Step 2:** Verify RED.
- [ ] **Step 3:** Implement adapter and single integration path after existing FlightEngine work; do not alter arcade control equations.
- [ ] **Step 4:** Run adapter/session/replay tests; verify GREEN.
- [ ] **Step 5:** Commit `feat: integrate physics with system simulation`.

### Task 10: Asteroids, weapon knockback, and deterministic fragments

**Files:** asteroid body recipe adapter, optional weapon knockback stat/hit event data, destruction recipe adapter, content/session tests.

**Interfaces:** stable asteroid IDs/shapes from field ID/specs; explicit default-zero weapon knockback; deterministic fragment recipes and replay commands.

- [ ] **Step 1:** Write failing tests for identical asteroid geometry after reload, real field collisions, dynamic-target impulse, zero default/kinematic-player immunity, domain-owned destruction, stable fragment IDs/order, and replay.
- [ ] **Step 2:** Verify RED.
- [ ] **Step 3:** Implement adapter recipes and combat event translation without inferring impulse from damage or moving HP/rules into physics.
- [ ] **Step 4:** Verify GREEN.
- [ ] **Step 5:** Commit `feat: add physical asteroids and impact destruction`.

### Task 11: Determinism, performance, and final acceptance

**Files:** determinism/performance tests, `docs/adr/001-custom-physics.md`, `docs/3D-ROADMAP.md`.

- [ ] **Step 1:** Add ordered state/events hash comparisons across shuffled inputs and 100k-step runs in two fresh JVMs; preserve the 200-body allocation gate and record median/p95.
- [ ] **Step 2:** Run `:physics:check :slices-session:check :core:check`; fix only measured failures.
- [ ] **Step 3:** Run repository-wide `test`; verify zero failures and no skipped physics checks.
- [ ] **Step 4:** Record actual evidence and any unverified second-machine limitation; do not claim fixed-point is needed without a observed divergence.
- [ ] **Step 5:** Commit `test: accept universal physics determinism` and complete a whole-branch review/fix wave.
