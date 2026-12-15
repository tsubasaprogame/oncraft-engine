# Race Physics (Jolt)

`:physics-jolt` now contains a wheeled-vehicle and race-simulation foundation on top of the
existing `JoltPhysicsWorld`. It is still physics-only: there is no renderer, render protocol,
editor, gameplay or save/replay integration. The module remains opt-in and Windows x86-64
only, and the existing world API is unchanged apart from additive vehicle helpers and the
optional `JoltBodyDef.mass` field.

## Vehicle API

```kotlin
JoltPhysicsWorld().use { world ->
    val car = world.createVehicle(
        JoltVehicleConfig(
            chassis = JoltVehicleChassis.Box(Vec3(0.9f, 0.35f, 1.9f)),
            mass = 1200f,
            driveMode = JoltDriveMode.REAR_WHEEL_DRIVE,
        ),
        transform = PhysicsTransform3(Vec3(0f, 1.15f, 0f)),
    )

    car.input = JoltVehicleInput(throttle = 1f, steer = 0.25f)
    repeat(60) { world.stepFixed() }

    println(car.transform)
    println("speed=${car.speed} forward=${car.forwardSpeed}")
    car.close()
}
```

`createVehicle` creates a dynamic chassis body, a Jolt `VehicleConstraint` with a
`WheeledVehicleController`, and registers the constraint's step listener with the physics
system. The chassis is created with CCD enabled, the configured mass and the configured
collision filter. The controller input is applied before the next fixed step.

| Type | Purpose |
|---|---|
| `JoltVehicleConfig` | Chassis shape, mass, wheels, friction, steer limit, engine/brake torque, drive mode, pitch/roll limit and collision filter |
| `JoltVehicleChassis.Box` / `Capsule` | Chassis collision shape; the box is the intended car shape |
| `JoltWheelConfig` | Position in chassis space, radius/width, suspension min/max length, spring frequency and damping ratio |
| `JoltDriveMode` | `REAR_WHEEL_DRIVE`, `FRONT_WHEEL_DRIVE` or `ALL_WHEEL_DRIVE` |
| `JoltVehicleInput` | `throttle` and `steer` in `-1..1`, `brake` and `handbrake` in `0..1` |
| `VehicleId` | Stable `(index, generation)` handle; stale handles throw `IllegalStateException` |

`JoltVehicle` exposes `id`, `chassis` (a `BodyId`), `transform`, `linearVelocity`,
`angularVelocity`, `speed`, `forward`, `forwardSpeed`, mutable `input`, `reset(transform)` and
`close()`. `close()` detaches the native constraint and destroys the chassis body; it is
idempotent. The world also closes all live vehicles before destroying bodies on
`JoltPhysicsWorld.close()`.

Low-level id-based helpers are available on the world for replay or snapshot publication:
`vehicleChassis`, `vehicleTransform`, `vehicleLinearVelocity`, `vehicleAngularVelocity`,
`vehicleInput`, `setVehicleInput`, `resetVehicle`, `destroyVehicle`, `isVehicleAlive` and
`vehicleCount`.

### Mass

Jolt normally derives mass from the shape density. `JoltVehicleConfig.mass` (and the additive
`JoltBodyDef.mass` field) scale the shape's computed inertia tensor to an explicit mass. Jolt's
suspension effective-mass calculation then sees the configured mass.

## Wheel setup

Coordinates follow the rest of the module: metres, local +Y up, local +Z forward, Jolt
quaternion layout `(x, y, z, w)`.

* A wheel with `position.z > 0` is a front wheel and receives `maxSteerAngle`; rear wheels
  (`position.z < 0`) get zero steer and the hand brake.
* Each axle is determined from the wheel Z coordinates. The left/front or left/rear wheel is
  the one with the smallest X; the right wheel is the one with the largest X.
* Drive modes create one differential per driven axle. All-wheel drive creates a front and a
  rear differential with equal engine-torque ratios.
* The default wheel set is front-left, front-right, rear-left, rear-right around a
  `0.9 x 0.35 x 1.9` half-extent box. The default suspension travel is `0.12..0.45 m`, spring
  frequency `2.5 Hz`, damping ratio `0.5`, wheel radius `0.35 m`.
* `wheelFriction` multiplies Jolt's default longitudinal and lateral friction curves. The
  curves are copied into the native wheel settings, so the temporary `LinearCurve` objects are
  closed immediately.
* Wheels are collision **casts**, not rigid bodies. The constraint uses
  `VehicleCollisionTesterRay` with the vehicle's own Jolt object layer, so wheel contact obeys
  the same collision filter as the chassis.

Changing the wheel layout is allowed, but the front/rear and left/right heuristics require
positions on both sides of the chassis origin. A drive mode that needs an axle with no wheels
is rejected with `IllegalArgumentException`.

## Track and simulation

`RaceTrack` describes a deterministic venue:

```kotlin
val track = RaceTrack(
    startPose = PhysicsTransform3(Vec3(0f, 1.15f, -30f)),
    arenaHalfExtentX = 60f,
    arenaHalfExtentZ = 40f,
    wallHeight = 1.5f,
    wallThickness = 0.5f,
    obstacles = listOf(
        RaceObstacle(Vec3(10f, 1f, 5f), Vec3(2f, 1f, 6f)),
    ),
    checkpoints = listOf(
        RaceCheckpoint("east", Vec3(45f, 1f, 0f), order = 0),
        RaceCheckpoint("north", Vec3(0f, 1f, 30f), order = 1,
            trigger = RaceCheckpointTrigger.Box(Vec3(6f, 2f, 6f))),
    ),
)
```

`build(world)` creates one infinite static ground plane, four static boundary walls and any
configured static box obstacles. Everything is created in a fixed order with no randomness.
`RaceTrackInstance` exposes the ground/wall/obstacle `BodyId`s.

`RaceCheckpoint` has a stable `id`, a centre position, a unique `order` and either a sphere or
an axis-aligned box trigger. Checkpoints are evaluated by `order`. Only the next checkpoint in
the sequence can advance progress, so skipping one does not reorder the track.

`RaceSimulation` owns the world, the track bodies and one car:

```kotlin
RaceSimulation(track = track).use { race ->
    race.input = JoltVehicleInput(throttle = 1f, steer = 0.1f)
    val steps = race.step(frameDeltaSeconds)   // whole 1/60 s ticks, no wall clock
    val state = race.snapshot()
}
```

`step(delta)` accumulates caller time in a `Double` accumulator, runs at most `maxSubSteps`
fixed ticks and returns how many ticks ran. It never reads a clock or `Random.Default`, and it
drops excess backlog instead of spiralling. `snapshot()` returns:

* `tick` and the chassis `carTransform`, `carVelocity`, `speed`, `forwardSpeed`;
* `nextCheckpoint`, `nextCheckpointIndex`, `checkpointCount`;
* `lapsCompleted` and `lapProgress` (passed checkpoints in the current lap divided by the
  checkpoint count).

`reset(transform)` teleports the car (the track start pose by default), clears its velocity,
driver input and controller state, discards buffered accumulator time and restarts the tick
counter, checkpoint progress and lap count. `groundContact()` casts a short ray straight down
from the chassis centre and `isGrounded` reports whether the ray hits the ground or an obstacle.

### Collision layers

`RaceCollisionLayers` reserves three layers:

| Layer | Bodies | Mask |
|---|---|---|
| `GROUND` | ground plane | car, obstacle |
| `OBSTACLE` | walls, obstacles | car, ground |
| `CAR` | chassis | ground, obstacle |

The car mask does not include the car layer, so a car never collides with its own chassis or
another car. Wheel casts use the car's object layer, so they see ground and obstacles. Use
`RaceCollisionLayers.DRIVABLE_MASK` for ground/obstacle raycasts.

## Determinism

The vehicle and race layers inherit Jolt's determinism contract:

* The same native binary, platform, build type (`Release`), flavour (`Sp`), CPU feature set
  and worker count are required. The module still uses `JobSystemSingleThreaded`.
* Body, wall, obstacle, wheel and vehicle creation order is fixed by the track and config.
* Input is applied explicitly before fixed steps. No wall clock, thread scheduling or unordered
  collections influence the simulation.
* Two `RaceSimulation` instances with the same track, vehicle config and input sequence produce
  bit-identical chassis transforms over 300 fixed steps on the same machine. The test suite
  asserts exact transform equality.
* Cross-platform or cross-Jolt-version bit-exactness is not promised. Do not use the native
  state as a save fingerprint or cross-machine replay source.

## Limits

* No damage, deformation, detachable parts or vehicle-to-vehicle collisions.
* No tyre model tuning beyond a global friction multiplier on Jolt's default curves; no
  per-wheel compounds, temperature or wear.
* No gearbox tuning UI or manual shifting; the automatic gearbox uses Jolt's default ratios and
  shift points.
* No terrain, mesh track, ramps or banked corners yet; the track is a flat plane with box
  walls/obstacles.
* No engine/vehicle sound, editor or gameplay wiring; the visual race slice lives in
  `:race-demo` and publishes entities/camera through the JSON render contract.
* No native state serialization, save or replay integration.
* Windows x86-64 only; other platforms report Jolt as unavailable.
* `RaceSimulation` is single-car and single-threaded. Multiple vehicles are possible through
  `JoltPhysicsWorld` directly, but the car layer intentionally disables car-vs-car contact.

## Tests

```bash
./gradlew :physics-jolt:test
```

The suite covers ground settling, throttle/brake/steer, boundary-wall contact, checkpoint order
and lap progress, 300-step determinism, reset/teleport, stale `VehicleId` rejection and
idempotent close. Tests use a JUnit assumption on unsupported native hosts.

## Next step

The runnable slice is `:race-demo` + `play-race.bat` (see
[docs/RUNNING-RACE.md](RUNNING-RACE.md)): `RaceSnapshot` is mapped onto the
existing `RenderSnapshot` entity/camera channel and drawn by the native client.
Tick-driven countdown/lap/standings and the opt-in ghost-car AI live in the pure
`:race-rules` module (see [docs/RACE-RULES.md](RACE-RULES.md)); physics tuning
stays in `:physics-jolt`. The next step is a race HUD (speed, next checkpoint,
lap timer) and replacing the primitive box car with a real model.
