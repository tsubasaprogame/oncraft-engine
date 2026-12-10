package org.oncraft.pathfinding

/**
 * Deterministic 6-neighbour A* on an unbounded axial hex grid.
 *
 * The heuristic is the exact cube distance from [HexCoord], which is admissible and consistent
 * for unit-cost hex movement. The open set uses the same stable ordering idea as the square
 * grid: `(f, g, insertion sequence, r, q)` ascending. Equal-cost hex paths are therefore
 * reproducible.
 *
 * Unit step cost is `1.0`. The path includes the start and the goal. A blocked start or goal
 * produces [PathStatus.BLOCKED_START] / [PathStatus.BLOCKED_GOAL]; an unreachable goal produces
 * [PathStatus.UNREACHABLE]; an exhausted [SearchBudget] produces
 * [PathStatus.BUDGET_EXHAUSTED].
 *
 * Complexity for `V` visited hexes and `E = 6V` edges: time `O(E log V)`, memory `O(V)`.
 * Hex coordinates are stored in maps because an unbounded world has no fixed array bounds.
 */
object HexPathfinder {

    /** A* search with cube-distance heuristic. */
    fun aStar(
        map: HexMap,
        start: HexCoord,
        goal: HexCoord,
        budget: SearchBudget = SearchBudget.DEFAULT,
    ): HexPath {
        if (map.isBlocked(start)) {
            return PathResult(PathStatus.BLOCKED_START, emptyList(), 0.0, 0)
        }
        if (map.isBlocked(goal)) {
            return PathResult(PathStatus.BLOCKED_GOAL, emptyList(), 0.0, 0)
        }
        if (start == goal) {
            return PathResult(PathStatus.FOUND, listOf(start), 0.0, 0)
        }

        // Node ids are assigned in deterministic discovery order. Maps are only used for
        // lookup; they are never iterated, so hash order cannot affect the search.
        val coordinates = ArrayList<HexCoord>()
        val ids = HashMap<HexCoord, Int>()
        val distance = ArrayList<Double>()
        val parent = ArrayList<Int>()
        val closed = ArrayList<Boolean>()

        fun idOf(coord: HexCoord): Int {
            ids[coord]?.let { return it }
            val id = coordinates.size
            ids[coord] = id
            coordinates.add(coord)
            distance.add(Double.POSITIVE_INFINITY)
            parent.add(-1)
            closed.add(false)
            return id
        }

        val startId = idOf(start)
        val goalId = idOf(goal)
        distance[startId] = 0.0

        val heap = SearchHeap(64)
        var sequence = 0L
        var expanded = 0
        heap.push(
            start.distanceTo(goal).toDouble(),
            0.0,
            sequence++,
            startId,
            start.r,
            start.q,
        )

        while (!heap.isEmpty()) {
            val id = heap.pop()
            val entryG = heap.lastG
            if (closed[id] || entryG != distance[id]) continue
            if (expanded >= budget.maxExpandedNodes) {
                return PathResult(PathStatus.BUDGET_EXHAUSTED, emptyList(), 0.0, expanded)
            }
            closed[id] = true
            expanded++
            if (id == goalId) {
                return reconstruct(coordinates, parent, distance[goalId], goalId, expanded)
            }

            val current = coordinates[id]
            val base = distance[id]
            for (direction in HexCoord.DIRECTIONS) {
                val neighbor = current + direction
                if (map.isBlocked(neighbor)) continue
                val neighborId = idOf(neighbor)
                if (closed[neighborId]) continue
                val candidate = base + 1.0
                if (candidate < distance[neighborId]) {
                    distance[neighborId] = candidate
                    parent[neighborId] = id
                    heap.push(
                        candidate + neighbor.distanceTo(goal),
                        candidate,
                        sequence++,
                        neighborId,
                        neighbor.r,
                        neighbor.q,
                    )
                }
            }
        }

        return PathResult(PathStatus.UNREACHABLE, emptyList(), 0.0, expanded)
    }

    private fun reconstruct(
        coordinates: List<HexCoord>,
        parent: List<Int>,
        cost: Double,
        goalId: Int,
        expanded: Int,
    ): HexPath {
        val points = ArrayList<HexCoord>()
        var cursor = goalId
        while (cursor >= 0) {
            points.add(coordinates[cursor])
            cursor = parent[cursor]
        }
        points.reverse()
        return PathResult(PathStatus.FOUND, points, cost, expanded)
    }
}
