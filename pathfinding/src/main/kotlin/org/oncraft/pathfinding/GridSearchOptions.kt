package org.oncraft.pathfinding

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Default cost of one diagonal step on a unit-cost grid: `sqrt(2)`. */
val DIAGONAL_COST_SQRT_2: Double = sqrt(2.0)

/** Movement rules for [GridPathfinder] and [FlowField]. */
enum class NeighborMode {
    /** Orthogonal neighbours only: east, north, west, south. */
    FOUR,

    /** All eight neighbours, including diagonals. */
    EIGHT,
}

/**
 * How diagonal moves interact with the two orthogonal cells adjacent to the diagonal.
 *
 * For a diagonal step from `(x, y)` to `(x+dx, y+dy)` the side cells are
 * `(x+dx, y)` and `(x, y+dy)`.
 */
enum class CornerPolicy {
    /** A diagonal requires both side cells to be walkable (no corner cutting). */
    NEVER,

    /** A diagonal is allowed unless both side cells are blocked. */
    ONLY_WHEN_ONE_OPEN,

    /** A diagonal is allowed even when both side cells are blocked (squeezing through). */
    ALWAYS,
}

/**
 * Admissible grid heuristics.
 *
 * All heuristics are lower bounds for the supported movement rules when
 * [GridSearchOptions.diagonalCost] is at least `1.0`. Choice affects the number of expanded
 * nodes, not the correctness of A*.
 *
 * [MANHATTAN] is only admissible for [NeighborMode.FOUR] (or for 8-neighbour maps whose
 * diagonal cost is at least `2.0`), because it overestimates diagonal movement on a normal
 * 8-neighbour grid.
 */
enum class GridHeuristic {
    MANHATTAN,
    OCTILE,
    CHEBYSHEV,
    ZERO;

    /** Estimates the remaining cost for an absolute delta of [dx], [dy] cells. */
    fun estimate(dx: Int, dy: Int, diagonalCost: Double): Double {
        val ax = abs(dx).toDouble()
        val ay = abs(dy).toDouble()
        return when (this) {
            MANHATTAN -> ax + ay
            // Standard octile: D * (dx + dy) + (D2 - 2D) * min(dx, dy), with D = 1.
            OCTILE -> (ax + ay) + (diagonalCost - 2.0) * min(ax, ay)
            // Chebyshev is an admissible lower bound for diagonal cost >= 1.
            CHEBYSHEV -> max(ax, ay)
            ZERO -> 0.0
        }
    }
}

/**
 * Immutable movement and heuristic configuration for grid searches.
 *
 * [diagonalCost] must be finite and at least `1.0`; the default is [DIAGONAL_COST_SQRT_2].
 * The diagonal cost is ignored in [NeighborMode.FOUR]. [CornerPolicy.NEVER] is the default and
 * the safest policy: units never squeeze between two blocked orthogonal cells.
 */
data class GridSearchOptions(
    val neighborMode: NeighborMode = NeighborMode.EIGHT,
    val diagonalCost: Double = DIAGONAL_COST_SQRT_2,
    val cornerPolicy: CornerPolicy = CornerPolicy.NEVER,
    val heuristic: GridHeuristic = GridHeuristic.OCTILE,
) {
    init {
        require(diagonalCost.isFinite() && diagonalCost >= 1.0) {
            "diagonalCost must be finite and >= 1.0, was $diagonalCost"
        }
    }

    /** Estimates the remaining cost between two cells with the configured heuristic. */
    fun estimate(from: GridPoint, to: GridPoint): Double =
        estimate(to.x - from.x, to.y - from.y)

    /** Estimates the remaining cost for a coordinate delta. */
    fun estimate(dx: Int, dy: Int): Double =
        heuristic.estimate(dx, dy, diagonalCost)

    companion object {
        val DEFAULT: GridSearchOptions = GridSearchOptions()
    }
}
