package org.oncraft.pathfinding

import kotlin.math.abs

/**
 * Deterministic line-of-sight and path smoothing for grid paths.
 *
 * Line of sight is computed with the integer supercover variant of Bresenham: every cell the
 * segment touches is visited, including both orthogonal cells of a diagonal step. A shortcut is
 * accepted only when every visited cell is walkable, so smoothing can never cut through a wall
 * or squeeze through a blocked corner.
 *
 * Smoothing is greedy string-pulling. It preserves the first and last points and only removes
 * intermediate waypoints whose removal is covered by a valid line of sight. The smoothed path
 * therefore stays reachable under the same movement rules (in fact under the stricter
 * [CornerPolicy.NEVER] rules).
 *
 * Complexity for a path with `P` points and maximum segment length `L`: `O(P^2 * L)` worst case;
 * `P` is normally small compared to the grid.
 */
object PathSmoothing {

    /** True when a supercover segment between [from] and [to] touches only walkable cells. */
    fun hasLineOfSight(
        map: GridMap,
        from: GridPoint,
        to: GridPoint,
        cornerPolicy: CornerPolicy = CornerPolicy.NEVER,
    ): Boolean = hasLineOfSight({ x, y -> map.isWalkable(x, y) }, from, to, cornerPolicy)

    /**
     * True when a supercover segment between [from] and [to] touches only cells accepted by
     * [walkable]. The predicate must return `false` for out-of-bounds coordinates.
     */
    fun hasLineOfSight(
        walkable: (Int, Int) -> Boolean,
        from: GridPoint,
        to: GridPoint,
        cornerPolicy: CornerPolicy = CornerPolicy.NEVER,
    ): Boolean {
        if (!walkable(from.x, from.y) || !walkable(to.x, to.y)) return false

        var x = from.x
        var y = from.y
        val dx = to.x - from.x
        val dy = to.y - from.y
        val nx = abs(dx)
        val ny = abs(dy)
        val sx = if (dx > 0) 1 else if (dx < 0) -1 else 0
        val sy = if (dy > 0) 1 else if (dy < 0) -1 else 0
        var ix = 0
        var iy = 0

        while (ix < nx || iy < ny) {
            val decision = (1L + 2L * ix) * ny - (1L + 2L * iy) * nx
            if (decision == 0L) {
                // The segment passes exactly through the shared corner of two cells. Check both
                // orthogonals according to the corner policy before stepping diagonally.
                when (cornerPolicy) {
                    CornerPolicy.NEVER -> {
                        if (!walkable(x + sx, y) || !walkable(x, y + sy)) return false
                    }
                    CornerPolicy.ONLY_WHEN_ONE_OPEN -> {
                        if (!walkable(x + sx, y) && !walkable(x, y + sy)) return false
                    }
                    CornerPolicy.ALWAYS -> Unit
                }
                x += sx
                y += sy
                ix++
                iy++
            } else if (decision < 0L) {
                x += sx
                ix++
            } else {
                y += sy
                iy++
            }
            if (!walkable(x, y)) return false
        }
        return true
    }

    /** Smooths [path] using the cells of [map] as the walkability source. */
    fun smooth(
        path: List<GridPoint>,
        map: GridMap,
        cornerPolicy: CornerPolicy = CornerPolicy.NEVER,
    ): List<GridPoint> = smooth(path, { x, y -> map.isWalkable(x, y) }, cornerPolicy)

    /**
     * Greedily removes intermediate points from [path] while a supercover line of sight between
     * the previous kept point and the candidate remains walkable.
     *
     * [path] is expected to be a valid walkable path, normally the result of [GridPathfinder].
     * Empty and single-point paths are returned unchanged. The first and last points are always
     * preserved.
     */
    fun smooth(
        path: List<GridPoint>,
        walkable: (Int, Int) -> Boolean,
        cornerPolicy: CornerPolicy = CornerPolicy.NEVER,
    ): List<GridPoint> {
        if (path.size <= 2) return path.toList()
        require(path.all { walkable(it.x, it.y) }) {
            "path contains a blocked or out-of-bounds cell"
        }

        val result = ArrayList<GridPoint>(path.size)
        result.add(path.first())
        var anchor = 0
        while (anchor < path.lastIndex) {
            var next = anchor + 1
            for (candidate in path.lastIndex downTo anchor + 1) {
                if (hasLineOfSight(walkable, path[anchor], path[candidate], cornerPolicy)) {
                    next = candidate
                    break
                }
            }
            result.add(path[next])
            anchor = next
        }
        return result
    }
}
