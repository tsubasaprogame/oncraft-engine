package org.oncraft.pathfinding

/**
 * Fixed neighbour orders used by all grid searches.
 *
 * The order is part of the public deterministic contract: when two moves have the same
 * priority, the earlier direction is discovered first and gets the lower insertion sequence.
 * Directions are listed clockwise starting at east; `y` grows downward.
 */
internal object GridMoves {
    val FOUR: IntArray = intArrayOf(
        1, 0, // east
        0, -1, // north
        -1, 0, // west
        0, 1, // south
    )

    val EIGHT: IntArray = intArrayOf(
        1, 0, // east
        1, -1, // north-east
        0, -1, // north
        -1, -1, // north-west
        -1, 0, // west
        -1, 1, // south-west
        0, 1, // south
        1, 1, // south-east
    )
}

/**
 * True when a diagonal step from `(x, y)` by `(dx, dy)` is allowed by [policy].
 *
 * The destination itself is checked by the caller.
 */
internal fun cornerAllowed(
    map: GridMap,
    x: Int,
    y: Int,
    dx: Int,
    dy: Int,
    policy: CornerPolicy,
): Boolean = when (policy) {
    CornerPolicy.NEVER -> map.isWalkable(x + dx, y) && map.isWalkable(x, y + dy)
    CornerPolicy.ONLY_WHEN_ONE_OPEN -> map.isWalkable(x + dx, y) || map.isWalkable(x, y + dy)
    CornerPolicy.ALWAYS -> true
}

/**
 * Visits legal neighbours of a walkable cell in the fixed direction order.
 *
 * The callback receives the destination coordinates and the exact step cost. Out-of-bounds and
 * blocked destinations are skipped. The function is inline so the hot grid/flow-field loops do
 * not allocate a lambda per expansion.
 */
internal inline fun forEachGridNeighbor(
    map: GridMap,
    x: Int,
    y: Int,
    options: GridSearchOptions,
    action: (nx: Int, ny: Int, stepCost: Double) -> Unit,
) {
    val directions =
        if (options.neighborMode == NeighborMode.FOUR) GridMoves.FOUR else GridMoves.EIGHT
    var i = 0
    while (i < directions.size) {
        val dx = directions[i]
        val dy = directions[i + 1]
        i += 2
        val nx = x + dx
        val ny = y + dy
        if (!map.isWalkable(nx, ny)) continue
        val diagonal = dx != 0 && dy != 0
        if (diagonal && !cornerAllowed(map, x, y, dx, dy, options.cornerPolicy)) continue
        action(nx, ny, if (diagonal) options.diagonalCost else 1.0)
    }
}
