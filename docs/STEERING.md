# STEERING: deterministic local movement for RTS units, crowds, NPCs and vehicles

`docs/STEERING.md` describes `:steering`, the engine-level local steering module. It is pure
Kotlin/JVM, depends on `:core` only and has no Compose, LWJGL, physics, network, filesystem,
RNG or wall-clock dependency.

Status: foundation for RTS units, crowds, NPCs, boids and vehicles. `:pathfinding` computes
global routes; `:steering` converts a route or target into local forces and integrates them with
a caller-owned fixed step. It is **not** a physics engine: there is no collision resolution,
contact response, navmesh or terrain handling.

## 1. Module layout

```text
steering/src/main/kotlin/org/oncraft/steering/
  SteeringVec2.kt              immutable 2D vector; finite validation, limit, normalize, dot
  SteeringMath.kt              clamps, angle wrapping, StrictMath helpers, SplitMix64 sequence
  SteeringConfig.kt            validated tuning + SteeringObstacle circle
  SteeringAgent.kt             immutable agent state with stable non-negative id
  SingleAgentBehaviors.kt      Seek, Flee, Arrive, Pursue, Evade, WanderState/Wander
  GroupBehaviors.kt            SteeringNeighbors, Separation, Alignment, Cohesion
  ObstacleAndPathBehaviors.kt  ObstacleAvoidance, PathFollowState/Result/PathFollowing
  SteeringBlender.kt           SteeringContribution, SteeringBlender, SteeringPipeline
  SteeringSystem.kt            SteeringSystem, SteeringWorld, SteeringSnapshot
```

## 2. Model and units

```kotlin
data class SteeringAgent(
    val id: Long,                    // stable, >= 0; all collections sort by id
    val position: SteeringVec2,
    val velocity: SteeringVec2 = SteeringVec2.ZERO,
    val maxSpeed: Double = 1.0,      // world units / second, > 0
    val maxForce: Double = 1.0,      // force units, > 0
    val radius: Double = 0.5,        // world units, > 0
    val mass: Double = 1.0,          // > 0
)
```

`SteeringVec2(x, y)` is a local immutable value type. It validates that both components are
finite and exposes `+`, `-`, unary `-`, `*`, `/`, `dot`, `cross`, `length`, `lengthSquared`,
`normalizedOrZero`, `limited(maxLength)`, `distanceTo` and `distanceSquaredTo`. A vector shorter
than `SteeringMath.EPSILON` normalizes to zero instead of producing `NaN`.

| Quantity | Unit |
|---|---|
| position, radius, look-ahead, arrival/slow radii | world units |
| velocity, `maxSpeed` | world units / second |
| acceleration | world units / second squared |
| force, `maxForce` | `mass * acceleration` |
| tick | abstract simulation tick; the caller defines `tickSeconds` |
| step duration | `deltaTicks * tickSeconds` seconds |

All public state is validated with `IllegalArgumentException`: negative ids, non-positive
speed/force/radius/mass, `slowRadius <= arrivalRadius`, negative weights, non-finite values and
unordered snapshots are rejected rather than silently repaired.

`SteeringConfig` defaults:

| Field | Default | Used by |
|---|---|---|
| `arrivalRadius` | `1.0` | `Arrive`, `PathFollowing` |
| `slowRadius` | `4.0` | `Arrive` (must be `> arrivalRadius`) |
| `wanderRadius` | `1.5` | `Wander` |
| `wanderDistance` | `2.0` | `Wander` |
| `wanderJitter` | `0.5` | `WanderState.advance` |
| `separationRadius` | `2.0` | `Separation` |
| `neighborRadius` | `6.0` | `Alignment`, `Cohesion` |
| `maxNeighbors` | `12` | all neighbor queries |
| `obstacleLookAhead` | `3.0` | `ObstacleAvoidance` |
| `obstacleMargin` | `0.5` | `ObstacleAvoidance` |
| `pathLookAhead` | `1.0` | `PathFollowing` |
| `pathArrivalRadius` | `0.5` | `PathFollowing` |

## 3. Behaviors

Every behavior is a pure function that returns a force already limited to the agent's
`maxForce`. Behaviors do not mutate agents.

| Behavior | API | Result |
|---|---|---|
| Seek | `Seek.force(agent, target)` | desired velocity at `maxSpeed` minus current velocity |
| Flee | `Flee.force(agent, target)` | opposite of Seek |
| Arrive | `Arrive.force(agent, target, config)` | zero inside `arrivalRadius`; linear slowdown inside `slowRadius` |
| Pursue | `Pursue.force(agent, target, predictionTicks, tickSeconds)` | Seek to `target.position + target.velocity * predictionTicks * tickSeconds` |
| Evade | `Evade.force(agent, target, predictionTicks, tickSeconds)` | Flee from the same linear prediction |
| Wander | `Wander.force(agent, state, config)` | Seek to a point on the wander circle; advances state once |
| Separation | `Separation.force(agent, neighbors, config)` | sum of id-stable repulsion vectors |
| Alignment | `Alignment.force(agent, neighbors, config)` | steer toward average neighbor velocity |
| Cohesion | `Cohesion.force(agent, neighbors, config)` | Seek the centroid of in-range neighbors |
| Obstacle avoidance | `ObstacleAvoidance.force(agent, obstacles, config, heading = null)` | lateral push away from the nearest inflated circle ahead |
| Path following | `PathFollowing.follow(agent, path, state, config)` | `PathFollowResult(force, state, finished)` |

`Pursue` and `Evade` take prediction in **ticks**, not seconds. The caller supplies both the
tick horizon and `tickSeconds`; there is no implicit frame rate.

`ObstacleAvoidance` considers a circle whose radius is
`agent.radius + obstacle.radius + config.obstacleMargin`. Obstacles behind the agent, wider than
the inflated radius from the forward axis, or farther than `obstacleLookAhead` beyond that
radius are ignored. The nearest forward obstacle wins. A dead-on obstacle has no lateral side,
so the force picks the left perpendicular deterministically. This is a steering hint, not a
swept collision test.

## 4. Blending, priority and final clamping

```kotlin
val force = SteeringBlender.blend(
    listOf(
        SteeringContribution("path", pathForce, weight = 1.0, priority = 0),
        SteeringContribution("separation", separationForce, weight = 1.5, priority = 1),
        SteeringContribution("obstacle", obstacleForce, weight = 2.0, priority = 2),
    ),
    maxForce = agent.maxForce,
)
```

Contributions are accumulated in ascending `priority`, then `label`, then their position in the
caller list. The final vector is limited to the supplied `maxForce`. Weights must be finite and
non-negative and labels must be non-blank. `SteeringPipeline` is an immutable wrapper around the
same operation.

Priority controls **accumulation order**, not a hard override: all non-zero contributions add.
If a behavior must win outright, give it a large weight or run a separate decision layer before
building the contribution list. Lower numbers run first.

## 5. Neighbor queries and deterministic ordering

`SteeringNeighbors.query(agent, candidates, radius, maxNeighbors)` scans the caller-supplied
candidate list, excludes the agent by id, keeps entries within `radius` (inclusive) and sorts by:

```text
(squared distance, agent id) ascending
```

It returns at most `maxNeighbors` entries. `separationNeighbors` and `flockNeighbors` apply
`separationRadius` and `neighborRadius` respectively. Exact distance ties therefore never
depend on list order or hash iteration. There is no `HashMap` iteration in any decision.

The current implementation is a linear scan over candidates: `O(C log C)` for the sort and
`O(C)` to scan. That is intentional for the foundation; a stable spatial grid can be added
behind the same API later without changing behavior semantics. `maxNeighbors` bounds the
behavior cost, not the scan.

Separation excludes exact overlaps from division by zero: an id-pair-derived fixed axis is used
when two agents share a position. The direction is symmetric for the pair.

## 6. Fixed-step integration

```kotlin
val system = SteeringSystem(tickSeconds = 1.0 / 60.0)
var agents = system.step(agents, deltaTicks = 1) { agent, snapshot ->
    SteeringBlender.blend(forcesFor(agent, snapshot), agent.maxForce)
}
```

Per step, for each agent:

```text
force    = clamp(forceProvider(agent, snapshot), agent.maxForce)
accel    = force / agent.mass
velocity = clamp(agent.velocity + accel * dt, agent.maxSpeed)
position = agent.position + velocity * dt
dt       = deltaTicks * tickSeconds
```

All agents are processed in ascending id order against one immutable snapshot, so the result
is simultaneous and independent of caller list order. `deltaTicks` must be non-negative.
`deltaTicks == 0` returns the ordered agents unchanged and does not call the force provider.
The system accumulates `tick` by explicit ticks only; it never reads a clock.

`SteeringWorld` is an optional mutable container that keeps agents sorted by id, rejects
duplicate ids, computes a step before replacing its contents and exposes
`step(deltaTicks, forceProvider)` plus `snapshot()`.

`SteeringSnapshot(tick, agents)` requires strictly increasing ids and produces stable
diagnostics:

```text
tick=4 agents=2
agent(id=2, pos=(2, 0), vel=(0, 0), maxSpeed=1, maxForce=1, radius=0.5, mass=1)
agent(id=5, pos=(5, 0), vel=(0, 0), maxSpeed=1, maxForce=1, radius=0.5, mass=1)
```

`toText()` has no timestamps, durations or wall-clock values.

## 7. Integration with `:pathfinding`

`:steering` deliberately does not depend on `:pathfinding`; both depend on `:core` only. The
caller converts route points to world units:

```kotlin
val path = gridPath.points.map { SteeringVec2(it.x.toDouble(), it.y.toDouble()) }
val follow = PathFollowing.follow(agent, path, PathFollowState(index), config)
index = follow.state.waypointIndex
val blend = SteeringBlender.blend(
    listOf(
        SteeringContribution("path", follow.force, priority = 0),
        SteeringContribution("separation", Separation.force(agent, agents, config), priority = 1),
        SteeringContribution(
            "obstacle",
            ObstacleAvoidance.force(agent, obstacles, config),
            priority = 2,
        ),
    ),
    agent.maxForce,
)
```

The global route supplies the long-range direction. Local separation and obstacle avoidance
only perturb it. `PathFollowing` advances through points within `pathArrivalRadius`, aims at the
current point, and looks one point ahead when the current point is within `pathLookAhead`. It
assumes the route is already walkable and smoothed; it does not validate or repair it. Dynamic
replanning belongs to the caller: run `:pathfinding` again and replace the point list when the
world changes.

## 8. Wander determinism

`WanderState(seed, initialAngle)` owns the only mutable wander state. `advance(jitter)` adds

```text
jitter * SteeringMath.signedUnit(seed, step)
```

and increments `step` exactly once. `signedUnit` is a SplitMix64-style integer mix reduced to
`[-1, 1)`; it is not a random generator and has no shared or global state. The angle is wrapped
to `[-PI, PI)` and the resulting point is always exactly `wanderRadius` from the circle centre.

Call `Wander.target` or `Wander.force` exactly once per agent per tick. Both advance the state.
Two states with the same seed and initial angle produce identical sequences; `reset()` restores
the initial angle and step `0` for replay comparisons. There is no use of `Random.Default`,
`System.nanoTime`, `HashMap` order or a hidden clock anywhere in the module.

## 9. Determinism and complexity

Determinism contract:

- double-precision IEEE arithmetic in a fixed order;
- `StrictMath` for sqrt/trig/atan2 so results do not depend on platform intrinsics;
- no RNG, wall clock, threads, parallel streams or hash iteration in decisions;
- agents, neighbors and snapshots sorted by stable non-negative id;
- behaviors blended by `(priority, label, list index)`;
- exact overlaps resolved by a symmetric id-derived axis;
- the same agents, config and `deltaTicks` produce the same state on repeated runs.

Complexity for `N` agents and `C` candidates per query:

| Operation | Time | Memory |
|---|---|---|
| single behavior | `O(1)` or `O(C log C)` for neighbor-based | `O(C)` |
| `SteeringBlender.blend` | `O(B log B)` | `O(B)` |
| `SteeringSystem.step` | `O(N * cost(forceProvider))` | `O(N)` |
| `SteeringWorld` lookup/add/remove | `O(N)` / `O(N log N)` | `O(N)` |
| `SteeringSnapshot.toText` | `O(N)` | `O(N)` |

`B` is the number of contributions. There is no incremental broadphase yet.

## 10. Limits and non-goals

- No collision detection, collision resolution, contact response, friction or restitution.
- No rigid-body physics, mass-spring integration, CCD or terrain/heightfield queries.
- No navmesh, grid search, route repair or flow-field generation; use `:pathfinding`.
- No 3D steering, 3D agent orientation or vehicle suspension/steering geometry.
- No dynamic obstacle motion prediction beyond the caller's explicit linear `Pursue`/`Evade`
  horizon.
- No spatial index, job system, multithreading or wall-clock timeouts.
- No integration with render, network, ECS, race, UI or asset code.
- Behaviors are hints, not guarantees: clamps can prevent an agent from clearing an obstacle,
  and callers that need guaranteed avoidance must add a physics/contact layer.
