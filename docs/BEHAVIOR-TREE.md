# Behavior trees (`:behavior-tree`)

Status: new additive module, 2026-12-10. Pure Kotlin/JVM decision logic for NPCs, enemies and
agents in any genre: sandbox NPCs, tactical squads, roguelike monsters, RTS units and racing AI
helpers. It is **not** an ECS, **not** a planner, and **not** a replacement for `:ecs-core`,
`:pathfinding` or `:ai-core`.

The module depends on `:core` only and uses the Kotlin/JVM standard library. It contains no Compose,
LWJGL, Jackson, reflection DI, coroutines, network, filesystem, wall clock or RNG. Node definitions
are ordinary Kotlin objects; there is no global registry or mutable singleton.

## 1. Module layout

```text
behavior-tree/src/main/kotlin/org/oncraft/behavior/
  BehaviorStatus.kt   SUCCESS / FAILURE / RUNNING
  BehaviorNode.kt     BehaviorNode, BaseNode, CompositeNode, DecoratorNode
  BehaviorContext.kt  per-tick blackboard + tick + trace + node stack
  BehaviorException.kt stable BehaviorErrorCode and exception
  BlackboardKey.kt    typed, named value key
  Blackboard.kt       agent-local typed state
  Leaves.kt           ActionNode, ConditionNode
  Composites.kt       RunningPolicy, Sequence, Selector, Parallel
  Decorators.kt       Inverter, AlwaysSucceed, AlwaysFail, Repeat, Retry, Cooldown, Timeout, Guard
  BehaviorTree.kt     tick counter, last status, reset, trace ownership
  BehaviorTrace.kt    bounded per-node diagnostics
```

## 2. Model

```kotlin
enum class BehaviorStatus { SUCCESS, FAILURE, RUNNING }

interface BehaviorNode {
    val id: String
    val description: String
    fun tick(context: BehaviorContext): BehaviorStatus
    fun reset() {}
}
```

- `tick` is synchronous and returns exactly one status. Nothing is suspended.
- `id` is non-blank and stable for diagnostics. `description` defaults to `id`.
- `reset()` clears runtime state so the node behaves as if it had never been ticked.
- Children are copied at construction time. A tree's **structure is immutable**; runtime state
  lives in the nodes and in the blackboard.
- Built-in nodes extend `BaseNode`, which validates the id, maintains the context node stack and
  records the result in the trace when tracing is on. Custom nodes may implement `BehaviorNode`
  directly; they are still ticked, but their per-node status is not recorded automatically.

Builder style:

```kotlin
val root = Selector(
    id = "npc.root",
    children = listOf(
        Sequence(
            id = "npc.attack",
            children = listOf(
                ConditionNode("npc.enemyVisible") { it.get(enemyVisible) == true },
                ActionNode("npc.fire") { context ->
                    context.set(ammo, context.require(ammo) - 1)
                    BehaviorStatus.SUCCESS
                },
            ),
        ),
        ActionNode("npc.patrol") { BehaviorStatus.SUCCESS },
    ),
)
val tree = BehaviorTree(root, tracing = true)
repeat(10) { tree.tick() }
```

## 3. Blackboard and typed keys

`BlackboardKey<T : Any>` mirrors `ComponentKey`/`ServiceKey`: a value key made of a `KClass` and an
optional qualifier.

```kotlin
val hp = BlackboardKey.of<Int>()
val enemyHp = BlackboardKey.named<Int>("enemy")
val allyHp = BlackboardKey.named<Int>("ally")
```

`Blackboard` API:

| Method | Semantics |
|---|---|
| `set(key, value): T?` | store or replace, return the previous value |
| `get(key): T?` | value or `null` |
| `require(key): T` | value or `MISSING_BLACKBOARD_VALUE` |
| `remove(key): T?` | remove, return the previous value |
| `contains(key)` | presence |
| `keys()` | immutable snapshot, ascending key name |
| `snapshot()` | immutable map snapshot, ascending key name |
| `toText()` | stable diagnostic dump |

The runtime type is checked on `set`; a forged key cannot store or read an unrelated type
(`INVALID_BLACKBOARD_TYPE`). `require` on an absent key raises `MISSING_BLACKBOARD_VALUE`.
`keys()`, `snapshot()` and `toText()` are deterministic copies, never live views.

**Important JVM erasure rule.** Unqualified keys of the same class are the *same slot*:
`BlackboardKey.of<Int>()` addresses one `Int` for the whole blackboard. A tree that needs several
`Int` values (ammo, patrol count, shots) must use named keys, exactly like ECS components:

```kotlin
val ammo = BlackboardKey.named<Int>("ammo")
val shots = BlackboardKey.named<Int>("shots")
```

The same applies to `List<Enemy>` / `List<Ally>`: use a qualifier. Blank qualifiers are rejected.

A blackboard belongs to one agent. It is mutable runtime state, is not serialized by this module,
and is **not** thread-safe.

## 4. Leaves

`ActionNode(id, description = "", action: (BehaviorContext) -> BehaviorStatus)`

- Runs a synchronous action and returns its status directly, including `RUNNING`.
- The node is stateless. Keep persistent data in the blackboard (preferred) or in the captured
  lambda, and keep it deterministic.

`ConditionNode(id, description = "", predicate: (BehaviorContext) -> Boolean)`

- `true` -> `SUCCESS`, `false` -> `FAILURE`. Conditions never return `RUNNING`.
- Use `Guard` when a whole subtree, not just a predicate, must be protected.

## 5. Composites

All composites copy their children and reject an empty list with `INVALID_NODE`.

### Sequence

Ticks children in order:

- all `SUCCESS` -> `SUCCESS`;
- first `FAILURE` -> `FAILURE`, later children are not ticked;
- first `RUNNING` -> `RUNNING`.

`runningPolicy` controls the next tick:

- `RunningPolicy.RESUME` (default): remember the running child's index and resume there. Children
  that already succeeded are not re-ticked. If the running child later succeeds, evaluation
  continues with the next child in the same tick.
- `RunningPolicy.RESTART`: at the start of the next tick, reset (abort) the previously running child
  and evaluate again from index `0`.

### Selector

Same contract with success and failure exchanged:

- first `SUCCESS` -> `SUCCESS`;
- all `FAILURE` -> `FAILURE`;
- first `RUNNING` -> `RUNNING`.

`runningPolicy` has the same `RESUME` / `RESTART` meaning. `RESUME` skips earlier failing children.

A terminal result clears the saved running index. `reset()` clears it and resets every child.

### Parallel

`Parallel(id, description, children, successThreshold, failureThreshold)` ticks every unfinished
child in ascending index order. A child that completed is not re-ticked until the parallel itself
finishes; a `RUNNING` child is ticked again next pass. After the pass:

1. `failures >= failureThreshold` -> `FAILURE`;
2. `successes >= successThreshold` -> `SUCCESS`;
3. otherwise, if any child is running -> `RUNNING`;
4. otherwise, all children finished but neither threshold was reached -> `FAILURE`.

If both thresholds are reachable in one pass, **failure wins**; this precedence is fixed and does
not depend on child order. Each threshold must be in `1..children.size`. On a terminal result, any
still-running child is reset (aborted) and completion bookkeeping is cleared so the parallel can
run again. A completed child is not reset, which preserves intentionally long-lived state such as a
`Cooldown` timer.

## 6. Decorators

| Node | Behaviour |
|---|---|
| `Inverter` | swaps `SUCCESS`/`FAILURE`, passes `RUNNING` |
| `AlwaysSucceed` | terminal failure becomes success, `RUNNING` passes |
| `AlwaysFail` | terminal success becomes failure, `RUNNING` passes |
| `Repeat(count)` | needs `count` consecutive successful completions; failure resets progress; `RUNNING` resumes; bounded loop |
| `Retry(maxAttempts)` | retries failed completions up to `maxAttempts`; success ends; `RUNNING` keeps attempts; bounded loop |
| `Cooldown(ticks)` | allows the child at most once per `ticks` tree ticks |
| `Timeout(ticks)` | runs the child for at most `ticks` ticks, then resets it and fails |
| `Guard(predicate)` | ticks the child only while the predicate is true; otherwise aborts a running child and fails |

`Repeat` and `Retry` attempt as many *bounded* iterations as possible in one tick while the child
keeps returning a terminal status, mirroring `Sequence`. `Repeat(0)`, `Retry(0)`, `Timeout(0)` and
negative counts are rejected.

`Cooldown` uses `BehaviorContext.tick`, never wall-clock time. The first evaluation is always
allowed. The timer starts when the child finishes (`SUCCESS` or `FAILURE`), so a blocked attempt is
returned as `FAILURE` without ticking the child and a selector can fall through. A running child is
never blocked. `Cooldown(0)` means no limiting.

`Timeout` measures explicit ticks. With `Timeout(3)` the child may run on three ticks; on the fourth
the timeout resets it and returns `FAILURE`. Early completion passes through and clears the timer.

## 7. Tick ownership, running, reset and abort

`BehaviorTree(root, blackboard = Blackboard(), tracing = false, traceCapacity = 1024)` owns:

- the root node and its runtime state;
- one blackboard;
- an explicit `tickCount` (`0` before the first tick, first tick is `1`);
- the optional trace.

Only `tree.tick()` advances the tree. Every node receives the same `BehaviorContext` with the
current tick number and blackboard. There is no wall clock and no implicit timer.

`tree.reset()`:

1. calls `root.reset()`, which recursively resets composites, decorators and stateful custom nodes;
2. sets `tickCount` back to `0`;
3. clears `lastStatus`;
4. clears the trace.

It does **not** clear the blackboard. The blackboard is game state owned by the caller, not tree
runtime. Between agents, call `tree.reset()`, clear or refill the blackboard explicitly, and then
tick again.

Abort/interrupt points:

- an explicit `reset()` on the tree or a node;
- `Sequence`/`Selector` with `RunningPolicy.RESTART` resets the previously running child before the
  next pass;
- `Parallel` resets still-running children when a threshold terminates the pass;
- `Guard` resets a running child when its predicate becomes false;
- `Timeout` resets a child that exceeded its tick budget.

Reset is deterministic and parent-driven: a composite resets all children, a decorator resets its
child. Custom stateful nodes must override `reset()`.

A `BehaviorTree` instance is a per-agent runtime. Separate agents need separate tree instances (or
sequential reuse with `reset()`), because running indexes, cooldown timers and repeat counters live
in the nodes. The immutable *structure* may be built from the same factory code. Everything is
single-threaded: do not tick one tree from multiple threads and do not share a `BehaviorContext`
between agents.

## 8. Diagnostics

Tracing is opt-in:

```kotlin
val tree = BehaviorTree(root, tracing = true, traceCapacity = 1024)
tree.tick()
println(tree.toText())
println(tree.trace?.runningPath())
```

`BehaviorTrace` records one entry per built-in node tick: tick number, node id, status and the
root-to-node id path. It keeps the newest `capacity` entries (default 1024); `recorded` counts all
accepted records, including evicted ones. The latest status per node survives eviction.

Stable views:

- `entries()` — retained entries in recording order;
- `lastStatuses()` / `lastStatus(id)` — newest status per node, sorted by node id;
- `lastTick()` — newest retained tick;
- `runningPaths()` — distinct **maximal** running paths of the newest tick, lexicographically
  sorted; ancestor paths are omitted when a deeper path contains them;
- `runningPath()` — first `runningPaths()` entry;
- `toText()` — stable text without time, addresses or identity hashes.

Example:

```text
behavior tree: npc.root
tick: 2
last: RUNNING
trace: recorded=12 buffered=12 lastTick=2
last:
  npc.aim=RUNNING
  npc.attack=RUNNING
  npc.root=RUNNING
runningPath: npc.root > npc.attack > npc.ranged > npc.aim
```

Tracing never changes evaluation results. With `tracing = false`, `tree.trace` is `null` and no
diagnostic entries are allocated. `toText()` then reports `trace: disabled`.

## 9. Determinism

- No `System.nanoTime`, `System.currentTimeMillis`, `Instant.now`, `Random` or wall clock.
- `Cooldown` and `Timeout` compare `BehaviorContext.tick`, which `BehaviorTree` increments by one.
- Children are evaluated in list order; `Parallel` iterates indices ascending.
- Blackboard iteration uses a `TreeMap` by key name; snapshots and `toText()` are sorted.
- No hash-order is used for evaluation or diagnostics.
- Given the same tree structure, blackboard inputs and tick sequence, statuses, running paths and
  trace text are identical across machines.
- Determinism of action lambdas is the caller's responsibility: actions must not read a wall
  clock, unseeded RNG or unstable collection order.

## 10. Differences from full behavior trees, utility AI and planners

| Topic | `:behavior-tree` | Classic/full BT frameworks | Utility AI | Planner (GOAP/HTN) |
|---|---|---|---|---|
| Tree shape | code-defined immutable composites/decorators | often data/editor driven | scoring of options | generated plan |
| Selection | ordered status propagation | same core idea | weighted score | search over preconditions/effects |
| State | node runtime + blackboard | node runtime + blackboard | scores + world state | plan + world state |
| Tooling | none; Kotlin builders | visual editors | curve editors | domain authoring |
| Determinism | explicit ticks, ordered children | varies | varies | varies by search |
| Scope | local agent decisions | full framework | decision scoring | long-horizon planning |

This module deliberately stops at local, tick-based decision logic. It does not score competing
options, search for a plan, reason about preconditions/effects, learn, or run perception.

## 11. Integration notes

### ECS

Tick behavior trees from an ECS system, one tree per agent entity, but keep the two layers
separate: `:behavior-tree` has no dependency on `:ecs-core`.

- Read component state into the blackboard at the start of a tree tick.
- Actions enqueue ECS structural commands (`EcsCommands`) and apply them at the normal tick
  boundary instead of mutating the ECS world mid-traversal.
- The blackboard is the adapter boundary, not a second component store.

### Pathfinding

Actions request a path by writing a goal/request to the blackboard and returning `RUNNING` until a
path is available. `:pathfinding` remains pure; steering, local avoidance, movement and physics are
outside both modules.

### AI core

`:ai-core` can choose a high-level intent (talk, flee, patrol) on a slower cadence. The behavior
tree executes the deterministic local decision each tick. Do not perform model or network calls
inside `tick`; use an action that reports `RUNNING` while an external result is pending.

## 12. Limits and non-goals

- No ECS, components, queries, systems or spatial index.
- No planner, utility scoring, goal selection, precondition/effect search or learning.
- No perception, navigation, steering, physics, animation or rendering.
- No serialization, snapshot/restore or data-driven authoring format. Trees are Kotlin code.
- No hot reload, reflection-based node discovery, editor integration or visual graph.
- No coroutines, async, threads, parallel branch execution or job system.
- No infinite repeat/decorator nodes. Counts and tick budgets are finite `Int`s.
- No automatic cloning: a stateful node instance belongs to one `BehaviorTree` runtime.
- `Blackboard` is single-threaded and not thread-safe.
- Blackboard values are not persisted or versioned.
- Trace is bounded and diagnostic only; it is not an event log or replay format.
- JVM generic erasure applies to keys; use `named(...)` for multiple values of the same class.

## 13. Validation

```bash
./gradlew :behavior-tree:test :behavior-tree:check
```

Tests cover: Sequence/Selector success, failure, running and resume/restart; Parallel thresholds,
order, abort and reset; every decorator including cooldown/timeout boundaries; typed blackboard
access, wrong type, missing value and immutable diagnostics; tick counter, trace, running paths,
reset/abort propagation, determinism and separate blackboards; rejected invalid trees; and a small
integrated NPC tree that reads blackboard state and resumes a running action across several ticks.
