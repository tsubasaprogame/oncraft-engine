package org.oncraft.pathfinding

/**
 * Outcome of a path search.
 *
 * Only [FOUND] carries a path. A blocked start/goal, an unreachable goal and an exhausted
 * search budget are reported explicitly so callers do not have to guess why a path is empty.
 */
enum class PathStatus {
    /** A path was found. */
    FOUND,

    /** The goal is not reachable from the start with the given movement rules. */
    UNREACHABLE,

    /** The start cell is blocked. No expansion was performed. */
    BLOCKED_START,

    /** The goal cell is blocked. No expansion was performed. */
    BLOCKED_GOAL,

    /** [SearchBudget.maxExpandedNodes] was reached before the search finished. */
    BUDGET_EXHAUSTED,
}

/**
 * Immutable result of a path search.
 *
 * When [status] is [PathStatus.FOUND], [points] contains both the start and the goal, in that
 * order. For every other status [points] is empty and [cost] is `0.0`.
 *
 * [expandedNodes] is the number of nodes that were finalized (expanded) before the search
 * stopped. It is deterministic and is the value counted against [SearchBudget].
 */
data class PathResult<N>(
    val status: PathStatus,
    val points: List<N>,
    val cost: Double,
    val expandedNodes: Int,
) {
    init {
        require(status == PathStatus.FOUND || points.isEmpty()) {
            "a non-FOUND result must not carry path points"
        }
        require(status != PathStatus.FOUND || points.isNotEmpty()) {
            "a FOUND result must contain at least the start point"
        }
        require(cost.isFinite() && cost >= 0.0) { "cost must be finite and non-negative, was $cost" }
        require(expandedNodes >= 0) { "expandedNodes must be non-negative, was $expandedNodes" }
    }

    val isFound: Boolean get() = status == PathStatus.FOUND
}

/** Grid path result; [PathResult.points] are [GridPoint] cells. */
typealias GridPath = PathResult<GridPoint>

/** Hex path result; [PathResult.points] are [HexCoord] cells. */
typealias HexPath = PathResult<HexCoord>

/** Weighted graph path result; [PathResult.points] are caller-supplied node values. */
typealias GraphPath<N> = PathResult<N>
