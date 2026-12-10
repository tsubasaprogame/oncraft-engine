package org.oncraft.pathfinding

import kotlin.math.min

/**
 * Deterministic grid pathfinding on an immutable [GridMap].
 *
 * All searches are best-first searches over the same primitive arrays and use the same stable
 * open set ordering: `(f, g, insertion sequence, y, x)` ascending. Equal-cost paths are
 * therefore reproducible across runs and machines.
 *
 * Path points include the start and the goal. A blocked start or goal yields an empty path with
 * [PathStatus.BLOCKED_START] or [PathStatus.BLOCKED_GOAL]; an unreachable goal yields
 * [PathStatus.UNREACHABLE]; an exhausted [SearchBudget] yields
 * [PathStatus.BUDGET_EXHAUSTED]. Out-of-bounds start/goal coordinates throw
 * [IllegalArgumentException].
 *
 * Complexity for `V` cells and `E` legal moves (at most `8V`):
 * time `O(E log V)`, memory `O(V)`. A* with an admissible, consistent heuristic is
 * cost-optimal. [dijkstra] always uses a zero heuristic and is optimal. [bestFirst] uses the
 * heuristic alone as priority: it is fast but not guaranteed to return a minimum-cost path.
 */
object GridPathfinder {

    /**
     * A* search. [options] selects movement rules and the heuristic; [budget] caps expansions.
     */
    fun aStar(
        map: GridMap,
        start: GridPoint,
        goal: GridPoint,
        options: GridSearchOptions = GridSearchOptions.DEFAULT,
        budget: SearchBudget = SearchBudget.DEFAULT,
    ): GridPath = search(map, start, goal, options, budget, SearchMode.A_STAR)

    /** Dijkstra search (A* with a zero heuristic); always cost-optimal. */
    fun dijkstra(
        map: GridMap,
        start: GridPoint,
        goal: GridPoint,
        options: GridSearchOptions = GridSearchOptions.DEFAULT,
        budget: SearchBudget = SearchBudget.DEFAULT,
    ): GridPath = search(map, start, goal, options, budget, SearchMode.DIJKSTRA)

    /**
     * Greedy best-first search. Uses the configured heuristic as the only priority, so the
     * returned path is not guaranteed to be cost-optimal. Movement rules, tie-breaking and the
     * budget behave exactly like [aStar].
     */
    fun bestFirst(
        map: GridMap,
        start: GridPoint,
        goal: GridPoint,
        options: GridSearchOptions = GridSearchOptions.DEFAULT,
        budget: SearchBudget = SearchBudget.DEFAULT,
    ): GridPath = search(map, start, goal, options, budget, SearchMode.BEST_FIRST)

    private enum class SearchMode { A_STAR, DIJKSTRA, BEST_FIRST }

    private fun search(
        map: GridMap,
        start: GridPoint,
        goal: GridPoint,
        options: GridSearchOptions,
        budget: SearchBudget,
        mode: SearchMode,
    ): GridPath {
        require(map.inBounds(start)) { "start is outside the map: $start" }
        require(map.inBounds(goal)) { "goal is outside the map: $goal" }
        if (map.isBlocked(start)) {
            return PathResult(PathStatus.BLOCKED_START, emptyList(), 0.0, 0)
        }
        if (map.isBlocked(goal)) {
            return PathResult(PathStatus.BLOCKED_GOAL, emptyList(), 0.0, 0)
        }

        val startIndex = map.indexOf(start)
        val goalIndex = map.indexOf(goal)
        if (startIndex == goalIndex) {
            return PathResult(PathStatus.FOUND, listOf(start), 0.0, 0)
        }

        val cellCount = map.cellCount
        val distance = DoubleArray(cellCount) { Double.POSITIVE_INFINITY }
        val parent = IntArray(cellCount) { -1 }
        val closed = BooleanArray(cellCount)
        val heap = SearchHeap(min(cellCount, 1024).coerceAtLeast(16))
        var sequence = 0L
        var expanded = 0

        fun priority(x: Int, y: Int, g: Double): Double {
            if (mode == SearchMode.DIJKSTRA) return g
            val h = options.estimate(goal.x - x, goal.y - y)
            return if (mode == SearchMode.BEST_FIRST) h else g + h
        }

        distance[startIndex] = 0.0
        heap.push(
            priority(start.x, start.y, 0.0),
            0.0,
            sequence++,
            startIndex,
            start.y,
            start.x,
        )

        while (!heap.isEmpty()) {
            val node = heap.pop()
            val entryG = heap.lastG
            if (closed[node] || entryG != distance[node]) continue
            if (expanded >= budget.maxExpandedNodes) {
                return PathResult(PathStatus.BUDGET_EXHAUSTED, emptyList(), 0.0, expanded)
            }
            closed[node] = true
            expanded++
            if (node == goalIndex) {
                return reconstruct(map, parent, distance, goalIndex, expanded)
            }

            val x = node % map.width
            val y = node / map.width
            val base = distance[node]
            forEachGridNeighbor(map, x, y, options) { nx, ny, stepCost ->
                val neighbor = ny * map.width + nx
                if (closed[neighbor]) return@forEachGridNeighbor
                val candidate = base + stepCost
                if (candidate < distance[neighbor]) {
                    distance[neighbor] = candidate
                    parent[neighbor] = node
                    heap.push(
                        priority(nx, ny, candidate),
                        candidate,
                        sequence++,
                        neighbor,
                        ny,
                        nx,
                    )
                }
            }
        }

        return PathResult(PathStatus.UNREACHABLE, emptyList(), 0.0, expanded)
    }

    private fun reconstruct(
        map: GridMap,
        parent: IntArray,
        distance: DoubleArray,
        goalIndex: Int,
        expanded: Int,
    ): GridPath {
        val points = ArrayList<GridPoint>()
        var cursor = goalIndex
        while (cursor >= 0) {
            points.add(map.pointAt(cursor))
            cursor = parent[cursor]
        }
        points.reverse()
        return PathResult(PathStatus.FOUND, points, distance[goalIndex], expanded)
    }
}
