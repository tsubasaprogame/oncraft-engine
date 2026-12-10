package org.oncraft.pathfinding

/**
 * Directed weighted edge used by [WeightedGraph].
 *
 * [cost] must be finite and non-negative. Negative edges are rejected because the search is a
 * Dijkstra/A* variant and does not support negative cycles.
 */
data class GraphEdge<N>(val to: N, val cost: Double) {
    init {
        require(cost.isFinite() && cost >= 0.0) {
            "edge cost must be finite and non-negative, was $cost"
        }
    }
}

/**
 * Read-only weighted graph for [WeightedGraphSearch].
 *
 * The caller owns node ordering and must return stable lists:
 * - [nodes] must contain every reachable node exactly once, in the canonical tie-break order;
 * - [neighbors] must be stable for the duration of a search and may only reference nodes from
 *   [nodes].
 *
 * `N` must have stable `equals`/`hashCode` (immutable value types are ideal). The search uses
 * maps for lookup only and never iterates them, so hash order does not influence the result.
 */
interface WeightedGraph<N> {
    fun nodes(): List<N>

    fun neighbors(node: N): List<GraphEdge<N>>
}
