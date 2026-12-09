# Physics Jolt (3D)

`:physics-jolt` is an **opt-in 3D physics backend** built on
[Jolt Physics] through Stephen Gold's [Jolt JNI] bindings. It is additive: the existing
deterministic 2D `:physics` module and its types are unchanged. Nothing in gameplay, saves,
replay, the editor, the renderer or the wire protocol depends on this module yet.

## Gradle coordinates

```kotlin
implementation("com.github.stephengold:jolt-jni-Windows64:8.0.0")
runtimeOnly("com.github.stephengold:jolt-jni-Windows64:8.0.0:ReleaseSp")
implementation("io.github.electrostat-lab:snaploader:1.2.0-stable")
```

The first artifact is the JVM library. The `ReleaseSp` classifier contains the Windows
x86-64 native DLL (`windows/x86-64/com/github/stephengold/joltjni.dll`). `sp` means
single-precision (the default); use the `Dp` flavor only if a world larger than roughly 10 km
is required. `:physics-jolt` currently wires the Windows x86-64 native because that is the CI
target.

## Native loading and availability

`JoltRuntime` loads the DLL once per JVM through jSnapLoader:

```kotlin
val availability: JoltAvailability = JoltRuntime.availability()
if (!availability.available) {
    println("Jolt unavailable: ${availability.reason}")
    return
}
println("Jolt ${availability.version} on ${availability.platform}")
```

* The DLL is extracted under `%TEMP%/oncraft-jolt/8.0.0` (or the platform temp directory).
* Extraction and loading are idempotent and synchronised; repeated calls do not re-extract.
* On first successful load the runtime starts Jolt's cleaner, registers the default
  allocator, installs the default assert/trace callbacks, creates the factory and registers
  the standard types.
* On a non-Windows or non-x86-64 platform, `available` is `false`, `reason` explains why, and
  no native code is touched. No `System.exit` is called anywhere.
* `JoltPhysicsWorld(...)` throws `JoltUnavailableException` with the same reason instead of
  crashing the process. Tests use JUnit assumptions on unsupported hosts.
* The factory, type registry and cleaner are process-scoped and intentionally not torn down
  when a world closes. Creating a world after all worlds have closed reuses them.

Jolt's cleaner is a daemon thread; it does not keep the JVM alive and cannot be stopped through
the public JNI API. The module starts no other threads: each world uses
`JobSystemSingleThreaded`, so simulation work runs on the caller's thread.

## API

All coordinates are metres, angles are radians, and rotations use Jolt's `(x, y, z, w)`
quaternion layout. `Vec3`, `Quat` and `PhysicsTransform3` reject non-finite components.

```kotlin
JoltPhysicsWorld(
    JoltPhysicsConfig(
        gravity = Vec3(0f, -9.81f, 0f),
        fixedStepSeconds = 1f / 60f,
        maxSubSteps = 8,
        maxBodies = 1024,
        maxBodyPairs = 8192,
        maxContactConstraints = 4096,
        maxCollisionFilterSlots = 32,
        allowSleeping = true,
    ),
).use { world ->
    val ground = world.createBody(
        JoltBodyDef(
            shape = JoltShape.Plane(),
            type = JoltBodyType.STATIC,
            material = PhysicsMaterial3(friction = 0.6f, restitution = 0.1f),
        ),
    )
    val ball = world.createBody(
        JoltBodyDef(
            shape = JoltShape.Sphere(0.5f),
            type = JoltBodyType.DYNAMIC,
            transform = PhysicsTransform3(Vec3(0f, 5f, 0f)),
            filter = CollisionFilter3(layer = 1, mask = -1),
        ),
    )

    val alpha = world.step(1f / 60f) // accumulator, no wall clock
    // or world.stepFixed() for exactly one fixed tick
}
```

### Shapes and materials

| Shape | Description |
|---|---|
| `JoltShape.Box(halfExtents)` | Axis-aligned box in local space |
| `JoltShape.Sphere(radius)` | Sphere |
| `JoltShape.Capsule(radius, halfHeight)` | Y-axis capsule; `halfHeight` excludes the caps |
| `JoltShape.Plane(normal, constant)` | Infinite plane `dot(normal, point) = constant`; the default is `y = 0` |
| `JoltShape.ConvexHull(points)` | Convex hull from at least four points; native creation errors are surfaced |

`PhysicsMaterial3(friction, restitution)` is applied to the body. Density is Jolt's built-in
shape density; there is no explicit mass override yet. `JoltBodyDef` also exposes linear and
angular damping, `allowSleeping`, and the CCD flag.

### Bodies and stable handles

`createBody(JoltBodyDef)` returns a `BodyId(index, generation)`. Destroying a body bumps the
slot generation, so an old handle is rejected by `IllegalStateException` even after the slot is
reused. The following operations are supported:

* `destroyBody`, `isAlive`, `bodyType`, `bodyCount`
* `transform` / `setTransform`
* `linearVelocity` / `setLinearVelocity`, `angularVelocity` / `setAngularVelocity`
* `applyImpulse(id, impulse, worldPoint?)`, `applyForce(id, force, worldPoint?)`
* `activate`, `sleep`, `isActive`

Static bodies accept poses but reject velocity changes, impulses and forces. Kinematic bodies
accept velocity changes but reject impulses and forces. Dynamic bodies accept everything.

### Collision filters

`CollisionFilter3(layer, mask)` uses 32 layers. Two bodies collide only when each mask contains
the other's layer. The world assigns one Jolt object layer to each distinct `(layer, mask)`
pair; at most `maxCollisionFilterSlots` (default 32) distinct pairs may be used per world.
Exceeding the limit throws a clear `IllegalStateException`.

### Fixed-step accumulator

`step(deltaSeconds)` adds the caller-supplied delta to a `Double` accumulator and runs whole
fixed steps; it returns the interpolation alpha in `[0, 1)`. It never reads a wall clock and
never touches `Random.Default`. If the caller falls more than `maxSubSteps` behind, the extra
backlog is dropped instead of spiralling. `stepFixed()` bypasses the accumulator and is useful
for replays and deterministic tests.

### Raycasts

`raycast(origin, direction, maxDistance, layerMask)` normalises `direction`, treats
`maxDistance` as the ray length, filters candidates by the body's collision layer bit, and
returns the closest `JoltRaycastHit(point, normal, distance, body)`. The normal comes from
Jolt's world-space surface normal; if it cannot be queried, the negated ray direction is used
as a fallback. A zero direction or a non-positive max distance is rejected.

### Contact events

A world installs a Jolt contact listener and exposes `drainContactEvents()`. Events are
deduplicated per body pair and reported only when at least one body is dynamic:

```kotlin
for (event in world.drainContactEvents()) {
    when (event.type) {
        JoltContactType.BEGIN -> { /* event.first, event.second */ }
        JoltContactType.END -> { /* ... */ }
    }
}
```

Explicitly destroying a body also emits `END` events for its active contacts. Events are
produced synchronously during `step`/`stepFixed` on the calling thread.

## Determinism

Jolt's own guarantees are narrower than the `:physics` module's:

* Deterministic on the **same** Jolt native binary, platform, build type (`Release`/`Debug`),
  flavor (`Sp`/`Dp`), CPU feature set and worker count.
* The module always uses one worker (`JobSystemSingleThreaded`) and never introduces wall clock,
  hashing-order or thread-scheduling inputs. Two worlds created with the same body order and
  advanced with the same inputs therefore produce identical transforms and rotations.
* Jolt does **not** promise cross-platform bit-exactness, and a different Jolt version, build
  type, compiler or SIMD path may produce different bits. Do not use this backend as a source
  of truth for a cross-machine replay or a save fingerprint.
* Gameplay must still use seeded RNG and fixed ticks on the JVM side; determinism of physics
  does not make a gameplay loop deterministic by itself.
* Native state is not serialized here. Save/replay integration is deliberately out of scope.

The determinism test in `:physics-jolt` creates two worlds with identical body order, advances
120 fixed steps with identical impulses/forces, and compares every body transform exactly.

## Lifecycle

* A world owns its Jolt `PhysicsSystem`, temp allocator, job system, layer filters, native
  shapes and contact listener.
* `close()` destroys all bodies, closes native objects and is idempotent. Every public method
  checks for a closed world; use-after-close throws `IllegalStateException`.
* The world is single-threaded and not thread-safe. Do not call it from multiple threads.
* The process-wide Jolt runtime (factory, allocator, type registry, daemon cleaner) stays alive
  after all worlds close. No non-daemon threads are left behind.
* There is no shutdown hook; `close()` is safe to call from one if an application chooses to.

## Limits and next steps

Current limits:

* Native support is Windows x86-64 only in this module; other platforms report unavailable.
* No character controllers, soft bodies, generic joints/constraints, sensors, compound shapes,
  terrains or mesh shapes yet. Wheeled vehicles and the race simulation are covered by
  [RACE-PHYSICS.md](RACE-PHYSICS.md).
* Mass comes from Jolt's shape density by default; `JoltBodyDef.mass` optionally overrides it.
* No serialization / save / replay integration and no engine-loop or render-scene wiring.
* At most 32 distinct collision filter combinations per world.
* Contact events cover begin/end per body pair, not per contact point or impulse magnitude.

Planned next steps, in order:

1. Wrap Jolt's `CharacterVirtual` (or `Character` constraints) in the same `BodyId`/world
   lifecycle.
2. Publish race snapshots and add a native chase camera; see the next step in
   [RACE-PHYSICS.md](RACE-PHYSICS.md).
3. Add an opt-in bridge from the engine loop (`:slices-session` / `:render-bridge`) so a 3D
   scene can advance the world without making `:physics-jolt` a required dependency.
4. Add deterministic scene serialization only after defining a versioned format outside
   GameSave v1; the native Jolt state is not a save format.

[Jolt Physics]: https://github.com/jrouwe/JoltPhysics
[Jolt JNI]: https://github.com/stephengold/jolt-jni
