package org.oncraft.pathfinding

import java.util.PriorityQueue

/**
 * Deterministic A* / Dijkstra over a caller-supplied [WeightedGraph].
 *
 * Open-set ordering is `(f, g, caller node order, insertion sequence)` ascending. The caller's
 * [WeightedGraph.nodes] order is therefore the primary tie-break between equal-cost nodes, and
 * the stable neighbour order determines the insertion sequence. No hashing order, wall clock or
 * RNG participates in the search.
 *
 * [heuristic] is supplied by the caller and must be finite, non-negative and, for optimal
 * results, admissible/consistent with the edge costs. Passing a zero heuristic is equivalent to
 * [dijkstra]. A path includes both start and goal. The start and goal must be present in
 * [WeightedGraph.nodes]; otherwise [IllegalArgumentException] is thrown.
 *
 * Complexity with a binary heap for `V` nodes and `E` edges: time `O((V + E) log V)`, memory
 * `O(V + E)` including graph-owned data.
 */
object WeightedGraphSearch {

    /** A* search with a caller-supplied heuristic. */
    fun <N> aStar(
        graph: WeightedGraph<N>,
        start: N,
        goal: N,
        heuristic: (N) -> Double = { 0.0 },
        budget: SearchBudget = SearchBudget.DEFAULT,
    ): GraphPath<N> {
        val nodes = graph.nodes()
        val nodeOrder = HashMap<N, Int>(nodes.size * 2)
        nodes.forEachIndexed { index, node ->
            require(nodeOrder.put(node, index) == null) {
                "graph.nodes() contains a duplicate node: $node"
            }
        }
        require(nodeOrder.containsKey(start)) { "start is not present in graph.nodes(): $start" }
        require(nodeOrder.containsKey(goal)) { "goal is not present in graph.nodes(): $goal" }

        if (start == goal) {
            return PathResult(PathStatus.FOUND, listOf(start), 0.0, 0)
        }

        val distance = HashMap<N, Double>()
        val parent = HashMap<N, N>()
        val closed = HashSet<N>()
        val open = PriorityQueue(entryComparator<N>())
        var sequence = 0L
        var expanded = 0

        fun estimate(node: N): Double {
            val value = heuristic(node)
            require(value.isFinite() && value >= 0.0) {
                "heuristic must be finite and non-negative for $node, was $value"
            }
            return value
        }

        fun push(node: N, g: Double) {
            val order = nodeOrder[node]
                ?: throw IllegalArgumentException("neighbor is not present in graph.nodes(): $node")
            open.add(GraphEntry(node, g + estimate(node), g, order, sequence++))
        }

        distance[start] = 0.0
        push(start, 0.0)

        while (open.isNotEmpty()) {
            val entry = open.poll()
            if (closed.contains(entry.node)) continue
            val best = distance[entry.node] ?: continue
            if (entry.g != best) continue
            if (expanded >= budget.maxExpandedNodes) {
                return PathResult(PathStatus.BUDGET_EXHAUSTED, emptyList(), 0.0, expanded)
            }
            closed.add(entry.node)
            expanded++

            if (entry.node == goal) {
                return reconstruct(goal, parent, best, expanded)
            }

            for (edge in graph.neighbors(entry.node)) {
                if (closed.contains(edge.to)) continue
                val candidate = best + edge.cost
                val known = distance[edge.to]
                if (known == null || candidate < known) {
                    distance[edge.to] = candidate
                    parent[edge.to] = entry.node
                    push(edge.to, candidate)
                }
            }
        }

        return PathResult(PathStatus.UNREACHABLE, emptyList(), 0.0, expanded)
    }

    /** Dijkstra search (A* with a zero heuristic). */
    fun <N> dijkstra(
        graph: WeightedGraph<N>,
        start: N,
        goal: N,
        budget: SearchBudget = SearchBudget.DEFAULT,
    ): GraphPath<N> = aStar(graph, start, goal, heuristic = { 0.0 }, budget = budget)

    private fun <N> reconstruct(
        goal: N,
        parent: Map<N, N>,
        cost: Double,
        expanded: Int,
    ): GraphPath<N> {
        val points = ArrayList<N>()
        var cursor: N? = goal
        while (cursor != null) {
            points.add(cursor)
            cursor = parent[cursor]
        }
        points.reverse()
        return PathResult(PathStatus.FOUND, points, cost, expanded)
    }

    private class GraphEntry<N>(
        val node: N,
        val f: Double,
        val g: Double,
        val order: Int,
        val sequence: Long,
    )

    private fun <N> entryComparator(): Comparator<GraphEntry<N>> = Comparator { a, b ->
        var result = a.f.compareTo(b.f)
        if (result != 0) return@Comparator result
        result = a.g.compareTo(b.g)
        if (result != 0) return@Comparator result
        result = a.order.compareTo(b.order)
        if (result != 0) return@Comparator result
        a.sequence.compareTo(b.sequence)
    }
}
