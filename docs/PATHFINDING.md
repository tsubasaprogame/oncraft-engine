# PATHFINDING: deterministic navigation for grids, hexes and graphs

`docs/PATHFINDING.md` describes `:pathfinding`, the engine-level gameplay navigation module.
It is pure Kotlin/JVM, depends on `:core` only (for hex pixel conversion) and has no Compose,
LWJGL, physics, network, filesystem or wall-clock dependency.

Status: foundation for NPCs, RTS units, roguelikes and space/sandbox agents. It computes paths
and distance fields; steering, local avoidance and physics movement are intentionally out of
scope.

## 1. Module layout

```text
pathfinding/src/main/kotlin/org/oncraft/pathfinding/
  GridPoint.kt          immutable (x, y) cell, y grows downward
  GridMap.kt            Walkability + immutable snapshot grid
  GridSearchOptions.kt  neighbour mode, diagonal cost, corner policy, heuristics
  GridMoves.kt          fixed direction order and legal-move helper (internal)
  GridPathfinder.kt     A*, Dijkstra, greedy best-first
  PathSmoothing.kt      supercover line of sight and string-pulling
  SearchHeap.kt         deterministic primitive binary heap (internal)
  HexCoord.kt           axial (q, r) / cube distance; HexWalkability + HexMap
  HexPathfinder.kt      6-neighbour A* with cube-distance heuristic
  WeightedGraph.kt      GraphEdge<N> and WeightedGraph<N>
  WeightedGraphSearch.kt generic A*/Dijkstra over WeightedGraph<N>
  FlowField.kt          per-goal distance field and next-step directions
  PathResult.kt         PathStatus, PathResult<N>, GridPath/HexPath/GraphPath
  SearchBudget.kt       expansion cap shared by every search
```

## 2. Results and budgets

Every search returns `PathResult<N>`:

```kotlin
enum class PathStatus {
    FOUND, UNREACHABLE, BLOCKED_START, BLOCKED_GOAL, BUDGET_EXHAUSTED
}

data class PathResult<N>(
    val status: PathStatus,
    val points: List<N>,
    val cost: Double,
    val expandedNodes: Int,
)
```

- `FOUND`: `points` includes **both start and goal**, in that order. `start == goal` returns a
  one-point path with cost `0.0`.
- Any other status: `points` is empty and `cost` is `0.0`.
- `expandedNodes` is the deterministic number of finalized nodes counted against the budget.
- `GridPath` is `PathResult<GridPoint>`, `HexPath` is `PathResult<HexCoord>`, and
  `GraphPath<N>` is `PathResult<N>`.

`SearchBudget(maxExpandedNodes)` is an expansion cap, not a timeout. It produces the same
`BUDGET_EXHAUSTED` result on every machine. The default is 1,000,000 expansions; use
`SearchBudget.UNLIMITED` when a pass must cover a whole map. A budget of `1` allows exactly one
expansion. A `start == goal` search succeeds without expanding anything.

Invalid input is reported with `IllegalArgumentException`:

- grid start/goal outside the map;
- a flow-field goal that is blocked or outside the map;
- non-positive `SearchBudget`, non-finite/`< 1.0` diagonal cost;
- graph start/goal missing from `WeightedGraph.nodes()`, duplicate nodes, negative or
  non-finite edge costs, negative/non-finite heuristic values;
- `GridMap` dimensions that are not positive or whose cell count overflows an `Int` array.

A blocked (but in-bounds) grid start/goal is not an exception: it is the explicit
`BLOCKED_START` / `BLOCKED_GOAL` status.

## 3. Square grids

### 3.1 Map

```kotlin
val map = GridMap(64, 48) { x, y -> wallCells.contains(GridPoint(x, y)) }
val open = GridMap.open(64, 48)
val fromSet = GridMap.of(64, 48, wallCells)
```

`GridMap` evaluates the `Walkability` predicate once per cell at construction and copies the
result into a private bitmap. It is immutable afterwards; later mutations of the caller's data
do not affect the map. Out-of-bounds coordinates report `isBlocked == true` and
`isWalkable == false`. `y` grows downward.

### 3.2 Movement rules

`GridSearchOptions`:

| Field | Default | Meaning |
|---|---|---|
| `neighborMode` | `EIGHT` | `FOUR` = E/N/W/S, `EIGHT` = plus diagonals |
| `diagonalCost` | `sqrt(2)` (`DIAGONAL_COST_SQRT_2`) | cost of one diagonal step; must be `>= 1.0` |
| `cornerPolicy` | `NEVER` | how diagonals interact with the two orthogonal side cells |
| `heuristic` | `OCTILE` | `MANHATTAN`, `OCTILE`, `CHEBYSHEV`, `ZERO` |

Fixed neighbour order (clockwise from east): `E, NE, N, NW, W, SW, S, SE`; `FOUR` uses
`E, N, W, S`. The order is part of the deterministic contract.

Corner policies for a diagonal step from `(x, y)` to `(x+dx, y+dy)`, with side cells
`(x+dx, y)` and `(x, y+dy)`:

- `NEVER` (default): both side cells must be walkable. Units never cut a corner or squeeze
  between two blocked cells.
- `ONLY_WHEN_ONE_OPEN`: the diagonal is allowed unless **both** side cells are blocked.
- `ALWAYS`: the diagonal is allowed even when both side cells are blocked.

Heuristics are lower bounds when `diagonalCost >= 1.0`:

- `MANHATTAN`: `|dx| + |dy|`; admissible for `FOUR`, and for `EIGHT` only when the diagonal
  cost is at least `2.0`;
- `OCTILE`: `|dx| + |dy| + (diagonalCost - 2) * min(|dx|, |dy|)`; exact for the default
  diagonal cost;
- `CHEBYSHEV`: `max(|dx|, |dy|)`; an admissible lower bound for `EIGHT`;
- `ZERO`: turns A* into Dijkstra.

### 3.3 Search API

```kotlin
val path: GridPath = GridPathfinder.aStar(map, start, goal, options, budget)
val optimal: GridPath = GridPathfinder.dijkstra(map, start, goal, options, budget)
val fast: GridPath = GridPathfinder.bestFirst(map, start, goal, options, budget)
```

`aStar` is cost-optimal for an admissible, consistent heuristic. `dijkstra` forces a zero
heuristic and is always optimal. `bestFirst` uses the heuristic alone and is **not** guaranteed
to be optimal; all three share movement rules, tie-breaking and the budget.

## 4. Deterministic tie-breaking

All searches are best-first searches with a total order on open-set entries. Square grids use:

```text
(f, g, insertion sequence, y, x)  ascending
```

Hex grids use `(f, g, insertion sequence, r, q)`. Generic graphs use
`(f, g, caller node order, insertion sequence)` where the node order comes from
`WeightedGraph.nodes()`.

`f` is the priority (`g + h` for A*, `g` for Dijkstra, `h` for best-first). Insertion sequence
is a monotonically increasing `Long` unique within a search, so no two entries compare equal.
There is no RNG, wall clock, hash iteration or floating-point non-determinism involved (costs
are sums of `1.0` and `sqrt(2)` in a fixed order). Repeating a search on the same immutable map
produces the same points, cost and `expandedNodes`.

When two shortest paths exist, the one whose moves are discovered earlier in the fixed
neighbour order wins. For example, a 2x2 open grid in `FOUR` mode from `(0,0)` to `(1,1)`
returns `(0,0) -> (1,0) -> (1,1)` because east is discovered before south.

## 5. Smoothing and line of sight

```kotlin
val visible = PathSmoothing.hasLineOfSight(map, from, to)
val smoothed = PathSmoothing.smooth(path.points, map)
```

Line of sight uses the integer supercover variant of Bresenham: every cell touched by the
segment is visited, including both orthogonal side cells of a diagonal step. A shortcut is
accepted only when every visited cell is walkable, with the requested `CornerPolicy`
(`NEVER` by default). Smoothing is greedy string-pulling: it preserves the first and last
points and only removes intermediate waypoints covered by a valid supercover line.

`smooth` therefore never cuts through a blocked cell and never squeezes through a blocked
corner under `NEVER`. The result stays reachable under the same (or stricter) movement rules.
Passing an invalid path containing blocked or out-of-bounds cells throws
`IllegalArgumentException`.

## 6. Hex grids

```kotlin
val map = HexMap.of(setOf(HexCoord(1, 0), HexCoord(2, 0)))
val path = HexPathfinder.aStar(map, HexCoord(0, 0), HexCoord(3, 0))
```

`HexCoord(q, r)` uses axial coordinates with cube coordinate `s = -q - r`. Cube distance is
`(|dq| + |dr| + |ds|) / 2`, which is used directly as the A* heuristic. Movement cost is `1.0`
per step and the six neighbours are fixed clockwise: `(1,0), (1,-1), (0,-1), (-1,0), (-1,1),
(0,1)`.

The module owns axial distance/neighbour rules because `org.oncraft.core.hex.HexGeometry` only
converts between axial and pixel coordinates. Pixel conversion is delegated to `HexGeometry`
(`HexCoord.pixelCenter`, `HexCoord.fromPixel`), so layout and rounding stay consistent.

A hex world is unbounded, so `HexMap` cannot snapshot every cell. Its predicate must stay
stable for the duration of a search. Blocked start/goal and unreachable goals use the same
`PathStatus` values as square grids.

## 7. Weighted graphs

```kotlin
interface WeightedGraph<N> {
    fun nodes(): List<N>
    fun neighbors(node: N): List<GraphEdge<N>>
}

data class GraphEdge<N>(val to: N, val cost: Double)

val result = WeightedGraphSearch.aStar(graph, start, goal, heuristic = { n -> estimate(n) })
```

`GraphEdge.cost` must be finite and non-negative; zero-cost edges are allowed. `nodes()` must
contain every node exactly once in the caller's canonical tie-break order and `neighbors()`
must only reference those nodes. `N` must have stable `equals`/`hashCode` (immutable value
types are ideal). The search uses maps for lookup only and never iterates them.

The heuristic is caller-supplied and must be finite and non-negative; for optimality it must
be admissible and consistent with the edge costs. `WeightedGraphSearch.dijkstra` is the
zero-heuristic convenience form. The start and goal must appear in `nodes()`.

## 8. Flow fields

```kotlin
val field = FlowField.fromGoal(map, goal, options)
val dist: Double = field.distanceAt(x, y)        // +Infinity when blocked/unreachable
val next: GridPoint? = field.directionAt(x, y)   // null at the goal/blocked/unreachable
val path: List<GridPoint> = field.pathFrom(start)
```

A flow field is built with one deterministic Dijkstra pass from the goal using the same
movement rules and tie-breaking as `GridPathfinder`. Distances are exact grid costs; next-step
links always reduce the distance by the cost of one legal move. Many agents can then query
`O(1)` directions without running a search each.

The goal must be in bounds and walkable. `completed` is `false` only when a supplied budget
was exhausted; the field is then deterministic but partial. `pathFrom` returns the full
inclusive path or an empty list when the start is blocked/unreachable.

## 9. Determinism, limits and complexity

Determinism rules:

- immutable `GridMap` snapshot; search never mutates the map;
- fixed direction order, fixed neighbour lists, fixed caller node order;
- total open-set order with a unique insertion sequence;
- no wall clock, RNG, `Random.Default`, parallel streams or hash iteration in decisions;
- costs computed by summing `1.0`, `sqrt(2)` and caller-provided finite doubles in a fixed
  order;
- the same inputs produce the same `PathResult`, including `expandedNodes`.

Complexity (`V` cells/nodes, `E` legal moves, at most `8V` on a grid, `6V` on hex):

| Operation | Time | Memory |
|---|---|---|
| `GridPathfinder.aStar` / `dijkstra` / `bestFirst` | `O(E log V)` | `O(V)` |
| `HexPathfinder.aStar` | `O(E log V)` | `O(V)` (boxed hex keys) |
| `WeightedGraphSearch.aStar` / `dijkstra` | `O((V + E) log V)` | `O(V + E)` |
| `FlowField.fromGoal` | `O(E log V)` | `O(V)` |
| `distanceAt` / `directionAt` | `O(1)` | — |
| `PathSmoothing.smooth` | `O(P^2 * L)` worst case | `O(P)` |

`P` is the number of path points and `L` the maximum segment length. Smoothing input is
normally a short path, not the whole grid.

Limits:

- expansion count, not elapsed time, bounds every search;
- `GridMap` cell count must fit into an `Int` array and is snapshotted eagerly;
- `HexMap` and `WeightedGraph` are caller-owned and must not change during a search;
- `PathSmoothing` assumes a valid walkable path and does not repair invalid input;
- all coordinates are `Int`; extreme values can overflow caller-supplied deltas/heuristics.

## 10. Non-goals

- No physics steering, velocity integration, local avoidance, flocking or crowd simulation.
- No dynamic obstacle invalidation, incremental repair or path caching yet.
- No navigation mesh generation, terrain heightfields or 3D volume navigation.
- No integration with NPC AI, RTS engines or the render protocol in this module.
- No wall-clock timeouts; callers own scheduling and tick budgets.
