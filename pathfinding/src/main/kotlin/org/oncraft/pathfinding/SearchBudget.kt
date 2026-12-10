package org.oncraft.pathfinding

/**
 * Upper bound on the number of expanded nodes for one search.
 *
 * The budget is a safety valve, not a timeout: it is counted in expansions and therefore
 * produces the same [PathStatus.BUDGET_EXHAUSTED] result on every machine. Wall-clock limits
 * are deliberately not part of this module.
 *
 * A budget of `1` allows exactly one expansion (normally the start node). A search that finds
 * `start == goal` immediately performs no expansion and succeeds regardless of the budget.
 */
data class SearchBudget(val maxExpandedNodes: Int = DEFAULT_MAX_EXPANDED_NODES) {
    init {
        require(maxExpandedNodes > 0) {
            "maxExpandedNodes must be positive, was $maxExpandedNodes"
        }
    }

    companion object {
        /** Default cap for one search. */
        const val DEFAULT_MAX_EXPANDED_NODES: Int = 1_000_000

        /** Default budget used by [GridPathfinder], [HexPathfinder] and [WeightedGraphSearch]. */
        val DEFAULT: SearchBudget = SearchBudget()

        /**
         * Effectively unbounded budget. Useful for flow fields, which are expected to cover the
         * whole reachable map in one pass.
         */
        val UNLIMITED: SearchBudget = SearchBudget(Int.MAX_VALUE)
    }
}
