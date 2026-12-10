package org.oncraft.pathfinding

import kotlin.math.min

/**
 * Precomputed flow field for a single goal cell.
 *
 * The field stores, for every reachable cell, the exact grid distance to [goal] and the next
 * cell on one shortest path. It is built once with a deterministic Dijkstra pass (binary heap,
 * same movement rules and tie-break as [GridPathfinder]) and can then serve many agents in
 * `O(1)` per cell.
 *
 * Conventions:
 * - [distanceAt] is `0.0` at the goal, a finite non-negative value for every reachable cell and
 *   [Double.POSITIVE_INFINITY] for blocked, out-of-bounds or unreachable cells.
 * - [directionAt] is the next cell toward the goal, or `null` at the goal, on blocked cells,
 *   out-of-bounds cells and unreachable cells.
 * - [pathFrom] returns `start...goal` inclusive, or an empty list when the start is blocked or
 *   unreachable. An out-of-bounds start throws [IllegalArgumentException].
 *
 * The goal must be in bounds and walkable; otherwise construction throws
 * [IllegalArgumentException]. If a [SearchBudget] is supplied and exhausted during the build,
 * the resulting field is deterministic but partial: [completed] is `false` and untouched cells
 * remain unreachable.
 *
 * Complexity for `V` cells and `E <= 8V` moves: build time `O(E log V)`, memory `O(V)`;
 * [distanceAt] and [directionAt] are `O(1)`.
 */
class FlowField private constructor(
    val map: GridMap,
    val goal: GridPoint,
    val options: GridSearchOptions,
    private val distances: DoubleArray,
    private val nextStep: IntArray,
    private val goalIndex: Int,
    val completed: Boolean,
) {

    /** Exact distance to the goal, or [Double.POSITIVE_INFINITY] for blocked/unreachable cells. */
    fun distanceAt(x: Int, y: Int): Double {
        if (!map.isWalkable(x, y)) return Double.POSITIVE_INFINITY
        return distances[y * map.width + x]
    }

    fun distanceAt(point: GridPoint): Double = distanceAt(point.x, point.y)

    /** True when the cell is walkable and can reach the goal. */
    fun isReachable(x: Int, y: Int): Boolean = distanceAt(x, y).isFinite()

    /** Next cell toward the goal, or `null` when there is no step (goal/blocked/unreachable). */
    fun directionAt(x: Int, y: Int): GridPoint? {
        if (!map.isWalkable(x, y)) return null
        val next = nextStep[y * map.width + x]
        return if (next < 0) null else map.pointAt(next)
    }

    fun directionAt(point: GridPoint): GridPoint? = directionAt(point.x, point.y)

    /**
     * Reconstructs a shortest path from [start] to [goal] by following next-step links.
     * Returns an empty list when [start] is blocked or does not reach the goal.
     */
    fun pathFrom(start: GridPoint): List<GridPoint> {
        require(map.inBounds(start)) { "start is outside the map: $start" }
        if (!map.isWalkable(start)) return emptyList()

        val points = ArrayList<GridPoint>()
        var index = map.indexOf(start)
        var steps = 0
        while (index >= 0 && steps <= map.cellCount) {
            points.add(map.pointAt(index))
            if (index == goalIndex) return points
            index = nextStep[index]
            steps++
        }
        return emptyList()
    }

    companion object {
        /** Builds a flow field that points every reachable cell at [goal]. */
        fun fromGoal(
            map: GridMap,
            goal: GridPoint,
            options: GridSearchOptions = GridSearchOptions.DEFAULT,
            budget: SearchBudget = SearchBudget.UNLIMITED,
        ): FlowField {
            require(map.inBounds(goal)) { "goal is outside the map: $goal" }
            require(map.isWalkable(goal)) { "goal must be walkable: $goal" }

            val cellCount = map.cellCount
            val distances = DoubleArray(cellCount) { Double.POSITIVE_INFINITY }
            val nextStep = IntArray(cellCount) { -1 }
            val closed = BooleanArray(cellCount)
            val goalIndex = map.indexOf(goal)
            distances[goalIndex] = 0.0

            val heap = SearchHeap(min(cellCount, 1024).coerceAtLeast(16))
            var sequence = 0L
            var expanded = 0
            var completed = true
            heap.push(0.0, 0.0, sequence++, goalIndex, goal.y, goal.x)

            while (!heap.isEmpty()) {
                val node = heap.pop()
                val entryG = heap.lastG
                if (closed[node] || entryG != distances[node]) continue
                if (expanded >= budget.maxExpandedNodes) {
                    completed = false
                    break
                }
                closed[node] = true
                expanded++

                val x = node % map.width
                val y = node / map.width
                val base = distances[node]
                forEachGridNeighbor(map, x, y, options) { nx, ny, stepCost ->
                    val neighbor = ny * map.width + nx
                    if (closed[neighbor]) return@forEachGridNeighbor
                    val candidate = base + stepCost
                    if (candidate < distances[neighbor]) {
                        distances[neighbor] = candidate
                        nextStep[neighbor] = node
                        heap.push(candidate, candidate, sequence++, neighbor, ny, nx)
                    }
                }
            }

            return FlowField(
                map = map,
                goal = goal,
                options = options,
                distances = distances,
                nextStep = nextStep,
                goalIndex = goalIndex,
                completed = completed,
            )
        }
    }
}
