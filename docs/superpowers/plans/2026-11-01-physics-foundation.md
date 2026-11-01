# Physics Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add an independent 2D physics module with shapes and a deterministic, allocation-free steady-state broadphase.

**Architecture:** Bodies cache world AABBs on movement. A reusable uniform hash grid produces deduplicated candidate pairs into internal arrays, sorted canonically by entity ID; no domain or UI dependency crosses the module boundary.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, JUnit 5.11.4.

**Spec:** `docs/superpowers/specs/2026-11-01-physics-foundation-design.md`

## Global Constraints

- Work only in `.worktrees/physics-foundation` on `feat/physics-foundation`.
- No UI/HUD/Activity, solver, FlightEngine integration, CCD, fixed-point, JNI, or production dependencies.
- No `Math.`, `kotlin.math.`, unordered hash collections, wall clock, or parallel streams in physics production sources.
- Broadphase returns AABB candidates, not physical contacts.
- Warmed 200-body `rebuild` must allocate zero bytes on the calling thread; timing is reported without a default wall-clock gate.
- TDD RED→GREEN, atomic commits, JDK 17 via `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.

## Review Focus

- Negative cell coordinates and exact cell boundaries must use floor semantics; test in Task 2.
- Multi-cell bodies must not duplicate pairs; test in Task 2.
- Large and small bodies must produce the same candidate set as brute force; test in Task 2.
- Rebuild must clear stale pairs and reject duplicate entity IDs; test in Task 2.
- Sorting/deduplication must not allocate after warm-up; assert allocated bytes in Task 3.

---

### Task 1: Module, geometry, and architecture boundary

**Files:**
- Modify: `settings.gradle.kts`
- Modify: `core/src/test/kotlin/org/oncraft/arch/LayerRulesTest.kt`
- Create: `physics/build.gradle.kts`
- Create: `physics/src/main/kotlin/org/oncraft/physics/Vec2.kt`
- Create: `physics/src/main/kotlin/org/oncraft/physics/PhysicsShape.kt`
- Create: `physics/src/main/kotlin/org/oncraft/physics/PhysicsBody.kt`
- Test: `physics/src/test/kotlin/org/oncraft/physics/PhysicsBodyTest.kt`

**Interfaces:**
- Produces: `Vec2`, `Circle`, `Box`, `Polygon`, and `PhysicsBody` exactly as specified; body exposes cached `minX/minY/maxX/maxY` and `setPosition`.

- [ ] **Step 1: Write failing geometry and architecture tests**

Cover circle/box/polygon bounds, movement without local-vertex mutation, negative positions, polygon input copying, non-finite values, non-positive dimensions, fewer than three polygon vertices, and odd vertex-array length. Add a physics-specific source rule for the global constraints.

- [ ] **Step 2: Verify RED**

Run: `./gradlew :physics:test --console=plain` then `./gradlew :core:test --tests "org.oncraft.arch.LayerRulesTest" --console=plain`
Expected: FAIL because the module and geometry are absent.

- [ ] **Step 3: Register the module and implement geometry**

Use the standard Kotlin JVM test aliases from `flight-engine/build.gradle.kts`; do not change the version catalog or root build. Cache bounds in `PhysicsBody` and recompute them only in constructor/`setPosition`.

- [ ] **Step 4: Verify GREEN**

Run: `./gradlew :physics:test --console=plain` then `./gradlew :core:test --tests "org.oncraft.arch.LayerRulesTest" --console=plain`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add settings.gradle.kts core/src/test/kotlin/org/oncraft/arch/LayerRulesTest.kt physics
git commit -m "feat: add deterministic physics shapes"
```

### Task 2: Deterministic uniform-hash-grid broadphase

**Files:**
- Create: `physics/src/main/kotlin/org/oncraft/physics/UniformHashGridBroadphase.kt`
- Test: `physics/src/test/kotlin/org/oncraft/physics/UniformHashGridBroadphaseTest.kt`
- Test: `physics/src/test/kotlin/org/oncraft/physics/UniformHashGridDeterminismTest.kt`

**Interfaces:**
- Consumes: `PhysicsBody` and cached bounds from Task 1.
- Produces: `rebuild`, `pairCount`, `firstEntityId`, `secondEntityId` exactly as specified.

- [ ] **Step 1: Write failing broadphase tests**

Compare against brute-force AABB pairs. Include negative coordinates, exact cell/body boundary touching, diagonal cells, multi-cell deduplication, large/small bodies, self-pair exclusion, stale rebuild clearing, empty input, out-of-range result access, invalid cell size, and duplicate entity IDs. Determinism tests compare complete ordered ID-pair sequences across reversed and custom-LCG-shuffled inputs.

- [ ] **Step 2: Verify RED**

Run: `./gradlew :physics:test --tests "org.oncraft.physics.UniformHashGridBroadphaseTest" --tests "org.oncraft.physics.UniformHashGridDeterminismTest" --console=plain`
Expected: FAIL because broadphase is absent.

- [ ] **Step 3: Implement reusable grid and pair storage**

Insert each body into every overlapped cell, filter by actual AABB overlap, canonicalize/deduplicate pairs, and insertion-sort internal parallel arrays by entity ID. Use reusable arrays/open addressing or equivalent allocation-controlled storage; no per-rebuild result list, pair objects, or unordered hash collections.

- [ ] **Step 4: Verify GREEN and architecture**

Run: `./gradlew :physics:test --console=plain` then `./gradlew :core:test --tests "org.oncraft.arch.LayerRulesTest" --console=plain`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add physics
git commit -m "feat: add deterministic physics broadphase"
```

### Task 3: 200-body allocation and timing acceptance

**Files:**
- Create: `physics/src/test/kotlin/org/oncraft/physics/UniformHashGridBenchmarkTest.kt`
- Modify: `docs/3D-ROADMAP.md`

**Interfaces:**
- Consumes: complete Task 2 broadphase.

- [ ] **Step 1: Write the failing steady-state allocation test**

Build 200 bodies with overlapping and disjoint bounds. Warm the same broadphase and working set, measure calling-thread allocated bytes with `com.sun.management.ThreadMXBean` over repeated rebuilds, assert zero, and assert the candidate sequence remains correct. Record median/p95 timing without a default timing threshold.

- [ ] **Step 2: Verify RED**

Run: `./gradlew :physics:test --tests "org.oncraft.physics.UniformHashGridBenchmarkTest" --console=plain`
Expected: FAIL on allocated bytes if any hidden per-rebuild allocation remains.

- [ ] **Step 3: Remove only measured rebuild allocations**

Keep the public contract and deterministic results unchanged. Do not pool bodies, add solver storage, or replace timing assertions with guesses.

- [ ] **Step 4: Verify module checks and full suite**

Run: `./gradlew :physics:check :core:check --console=plain`
Expected: PASS.
Run: `./gradlew test --console=plain`
Expected: PASS.

- [ ] **Step 5: Record acceptance and commit**

Update roadmap tasks 2.1–2.3 with actual scope and evidence; leave integration, solver, pooling, and cross-machine work open.

```bash
git add physics docs/3D-ROADMAP.md
git commit -m "test: verify physics broadphase allocations"
```
