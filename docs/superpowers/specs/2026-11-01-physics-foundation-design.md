# Physics foundation: shapes and deterministic broadphase

- **Date:** 2026-11-01
- **Status:** approved scope, implementation in isolated worktree
- **Authority:** `docs/adr/001-custom-physics.md`, `docs/3D-ROADMAP.md` phase 2

## Intent

Create the first independent `:physics` slice: 2D shapes, bodies with cached world bounds, and a deterministic uniform-hash-grid broadphase. It must be usable from a future game-loop integration without depending on UI, domain models, native libraries, or wall-clock state.

## Goals

- Register a Kotlin/JVM `:physics` module with no production dependencies.
- Support circles, axis-aligned boxes, and polygons in system-plane coordinates.
- Cache each body's world AABB when its position changes, not during broadphase queries.
- Return candidate pairs whose world AABBs overlap; this is not narrowphase collision detection.
- Canonicalize and sort pairs lexicographically by `(firstEntityId, secondEntityId)` regardless of input order.
- Reject duplicate entity IDs, invalid geometry, non-finite values, and invalid cell sizes.
- Reuse grid/pair storage so a warmed 200-body rebuild allocates zero bytes on the calling thread.
- Extend architectural rules with a physics-specific ban on UI, `Math.`, `kotlin.math.`, hash-based unordered collections, wall clock, and parallel streams.

## Non-goals

- Narrowphase, manifolds, impulses, solver, gravity, body types, collision masks.
- `FlightEngine`/`GameLoop` integration, 60 Hz substeps, velocity ownership.
- Asteroid content integration, CCD, fixed-point arithmetic, cross-machine acceptance.
- General object pooling outside this broadphase.
- Debug draw, OpenGL/Vulkan changes, HUD, Compose, Activity, dialogue, or other UI.

## Interfaces

### Geometry

- `Vec2(x: Float, y: Float)` — position/local vertex value.
- `PhysicsShape` — sealed geometry contract.
- `Circle(radius: Float)`, `Box(halfWidth: Float, halfHeight: Float)`, `Polygon(vertices: FloatArray)` with interleaved local XY values.
- `PhysicsBody(entityId: String, shape: PhysicsShape, x: Float, y: Float)` with cached `minX/minY/maxX/maxY` and `setPosition(x, y)`.
- Polygon input is copied, has at least three vertices, and contains only finite values. Shape dimensions are positive and finite.

### Broadphase

`UniformHashGridBroadphase(cellSize: Float)`:

- `rebuild(bodies: List<PhysicsBody>)` clears previous state and rebuilds all cell and pair data.
- `pairCount: Int` exposes the result size.
- `firstEntityId(index: Int): String` and `secondEntityId(index: Int): String` read the sorted result without creating a result list or pair objects.

A body is inserted into every grid cell touched by its AABB. Candidate generation filters by actual AABB overlap, removes self-pairs and duplicates, then sorts the result canonically. Cell indexing uses floor semantics for negative coordinates. Implementations must not use `HashMap`, `HashSet`, `hashMapOf`, or per-rebuild result collections.

## Determinism and allocation boundary

The first slice proves repeatability across input permutations on one JVM, not the full cross-machine criterion. Fixed-point remains prohibited until the separate experiment prescribed by ADR-001.

Zero allocation applies only to repeated `rebuild` calls on the same warmed broadphase and equivalent 200-body working set, measured with `ThreadMXBean.getThreadAllocatedBytes` on the calling thread. Body/shape creation, initial capacity growth, benchmark setup, and future solver/manifold storage are outside this assertion.

## Verification

- Shape/body bounds, movement, negative coordinates, invalid input.
- Brute-force AABB equivalence, multi-cell deduplication, touching cells/bounds, large bodies, rebuild clearing, self-pair exclusion.
- Identical pair sequences for shuffled insertion orders.
- Strict source architecture rules.
- 200-body correctness, allocation assertion after warm-up, and non-threshold timing report with median/p95.
- `:physics:check`, `:core:check`, and the repository-wide `test` before completion.
