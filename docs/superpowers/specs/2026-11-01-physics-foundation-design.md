# Universal 2D physics: collisions, impulses, and destruction

- **Date:** 2026-11-01
- **Status:** approved expanded scope, implementation in isolated worktree
- **Authority:** `docs/adr/001-custom-physics.md`, `docs/3D-ROADMAP.md` phase 2

## Intent

Build an independent, deterministic 2D physics engine and integrate it without replacing OnCraft's arcade ship controls. The same body/shape/material contracts must serve spacecraft, celestial bodies, planetary vehicles, asteroids, fragments, and other top-down mechanics. Game-specific rules stay in adapters, not in genre-specific physics classes.

## Architecture

- `:physics` has no production dependencies and contains geometry, bodies, broadphase/narrowphase, dynamics, CCD, and generic lifecycle events.
- `SystemPhysicsAdapter` in `:slices-session` maps domain entities and translates ordered physics events.
- `FlightEngine` remains the sole owner of player/NPC ship arcade velocity, heading, autopilot, and acceleration.
- Planets and moons follow existing ephemerides; physics does not simulate their orbits.
- Combat/domain code owns HP, damage, weapon knockback values, destruction decisions, and fragment recipes.
- `GameLoop` keeps logical 30 Hz ticks. Two fixed physics substeps run inside a logical tick; no variable-dt API.

No `ShipBody`, `VehicleBody`, `AsteroidBody`, `BulletBody`, or `PlanetBody` classes and no mechanic-specific solver branches.

## Body model

- `BodyType`: `STATIC`, `KINEMATIC`, `DYNAMIC`.
- Static bodies are immovable. Kinematic bodies follow external poses and ignore impulses. Dynamic bodies receive forces, impulses, damping, friction, and collision response.
- Ships and ephemeris-driven celestial bodies are kinematic. Planetary vehicles, free asteroids, and fragments can be dynamic without separate vehicle/asteroid APIs.
- `Transform(x, y, angle)` supports rotated boxes and convex polygons.
- `PhysicsMaterial(density, friction, restitution)` determines mass properties and pair response. Damping belongs to the body.
- `CollisionFilter(categoryBits, maskBits)` requires mutual inclusion.
- `MotionMode`: `DISCRETE`, `CONTINUOUS`.

Target world contract:

- `PhysicsWorld.addBody/removeBody/body`.
- `setKinematicPose` for authoritative external poses; `moveKinematic` for a desired pose that CCD may constrain.
- `applyForce/applyImpulse`, including optional world point for angular response.
- `step()` advances exactly one configured fixed step.
- `drainEvents()` returns ordered impact/lifecycle events.
- `destroyBody/spawnFragment` apply only at step boundaries.

## Geometry and broadphase

- `Vec2`, `Circle`, `Box`, `Polygon`; polygon input is convex, copied, finite, and has at least three vertices.
- `PhysicsBody` caches world AABB on pose changes, including rotated geometry.
- `UniformHashGridBroadphase.rebuild` inserts bodies into every overlapped cell and returns actual-AABB candidate pairs, not contacts.
- Pairs are deduplicated and sorted lexicographically by entity ID, independent of insertion order.
- Warmed 200-body broadphase rebuild allocates zero bytes on the calling thread.

## Narrowphase and dynamics

- Circle–circle analytically; circle–box/polygon by closest features; convex pairs by SAT with reference/incident clipping where needed.
- Canonical pair order determines contact normal and stable feature ordering.
- Single-threaded sequential impulses with fixed velocity/position iteration counts, friction, restitution, damping, and penetration correction.
- Dynamic mass/inertia derive from shape and density. Static/kinematic inverse mass and inertia are zero.
- A ground vehicle is a dynamic body controlled by force/torque with material friction and body damping; no special vehicle solver.
- Kinematic bodies can push dynamic bodies but receive no solver impulse.

## CCD

- Swept AABB broadphase and deterministic conservative advancement for translating convex shapes.
- Fixed iteration/impact caps and lexicographic tie-breaking.
- Fast dynamic bodies and moving kinematic bodies cannot tunnel through thin obstacles.
- `moveKinematic` constrains only the physical path; it does not alter `FlightEngine` velocity or acceleration.
- Full rotational CCD, adaptive substep counts, islands, sleeping, and multithreading are outside this slice.

## Impacts, knockback, and destruction

`PhysicsEvent` includes ordered `Impact`, `BodyDestroyed`, and `FragmentSpawned` events with step index and stable IDs.

- Impact reports physical data; physics has no HP and does not decide destruction.
- Weapon knockback comes from an explicit optional weapon/module value, never inferred from damage.
- The combat adapter derives direction from the confirmed shot/hit and applies impulse to a dynamic target at the step boundary. A kinematic player ship receives no hidden knockback.
- Existing weapons default to zero knockback, preserving behavior.
- Destruction consumes an external deterministic fragment recipe. No runtime Voronoi fracture or internal RNG.
- Fragment IDs, poses, shapes, materials, filters, and velocities are supplied by the adapter and replayed deterministically.

## Integration order

Within one logical tick:

1. Run existing AI/combat/autopilot/`FlightEngine` unchanged and capture desired ship poses.
2. Evaluate celestial ephemerides and interpolate kinematic poses across two physics substeps.
3. Apply sorted external forces/impulses.
4. Run two fixed `PhysicsWorld.step()` calls at 60 Hz.
5. Write dynamic transforms back; leave no-contact kinematic ship state byte-identical to the baseline.
6. Translate ordered events and apply destruction/spawn commands at the allowed boundary.
7. Advance existing game time.

Combat and non-combat paths use the same hook. Replace-state, system transitions, ship removal, save, and replay must not leave stale bodies. Physics snapshot/restore stores sorted dynamic poses and velocities.

## Asteroids

`AsteroidField` remains content input; the adapter creates stable individual bodies from explicit specs or a deterministic default recipe keyed by field ID. Reload produces identical IDs/shapes. Dynamic asteroids can receive weapon impulse and collide; destruction removes the source body and spawns deterministic fragments on the next allowed boundary.

## Determinism and math policy

- Canonical entity/pair/event ordering is mandatory. No hash-order dependence, wall clock, parallel streams, or internal random source.
- Float remains the initial representation; fixed-point is allowed only after the prescribed cross-machine experiment.
- Nontrivial math is centralized in `PhysicsMath` using `StrictMath`; all other production files are checked for forbidden `Math.`/`kotlin.math.` usage.
- Full cross-machine acceptance compares ordered state/events over 100k ticks on two JVMs/machines and records the verdict in ADR-001.

## Non-goals

- 3D physics, concave decomposition, compound fixtures, runtime fracture, orbital gravity simulation.
- Vehicle-specific, ship-specific, or asteroid-specific physics classes.
- UI/HUD/Activity/Compose/OpenGL/Vulkan changes.
- Replacing arcade ship controls or inferring physical impulse from weapon damage.

## Verification

Each stage uses failing-first tests: geometry/bounds, brute-force broadphase equivalence, permutation determinism, allocation measurement, mass/filtering, all shape-pair manifolds, impulses/friction/damping, CCD/tunneling, lifecycle ordering, ephemeris integration, asteroid/knockback behavior, save/replay, and no-contact baseline equality. Final gates are `:physics:check`, `:slices-session:check`, `:core:check`, repository-wide `test`, and recorded performance/determinism evidence.
