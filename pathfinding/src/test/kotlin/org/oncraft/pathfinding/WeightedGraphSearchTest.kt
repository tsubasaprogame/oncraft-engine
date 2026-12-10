package org.oncraft.pathfinding

import org.oncraft.pathfinding.PathStatus.BUDGET_EXHAUSTED
import org.oncraft.pathfinding.PathStatus.FOUND
import org.oncraft.pathfinding.PathStatus.UNREACHABLE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WeightedGraphSearchTest {

    @Test
    fun `finds the cheaper route`() {
        val graph = graph(
            nodes = listOf(0, 1, 2, 3),
            edges = mapOf(
                0 to listOf(GraphEdge(1, 1.0), GraphEdge(2, 5.0)),
                1 to listOf(GraphEdge(3, 3.0)),
                2 to listOf(GraphEdge(3, 1.0)),
                3 to emptyList(),
            ),
        )

        val result = WeightedGraphSearch.aStar(graph, 0, 3)

        assertEquals(FOUND, result.status)
        assertEquals(4.0, result.cost, 1e-12)
        assertEquals(listOf(0, 1, 3), result.points)
    }

    @Test
    fun `uses a caller heuristic without changing the optimal cost`() {
        val graph = graph(
            nodes = listOf(0, 1, 2, 3),
            edges = mapOf(
                0 to listOf(GraphEdge(1, 1.0), GraphEdge(2, 1.0)),
                1 to listOf(GraphEdge(3, 1.0)),
                2 to listOf(GraphEdge(3, 1.0)),
                3 to emptyList(),
            ),
        )

        // Admissible: every non-goal node is at least one unit away.
        val result = WeightedGraphSearch.aStar(graph, 0, 3, heuristic = { node ->
            if (node == 3) 0.0 else 1.0
        })

        assertEquals(FOUND, result.status)
        assertEquals(2.0, result.cost, 1e-12)
        assertEquals(listOf(0, 1, 3), result.points)
    }

    @Test
    fun `equal cost nodes follow the caller node order then insertion order`() {
        val graph = graph(
            nodes = listOf(0, 1, 2, 3),
            edges = mapOf(
                0 to listOf(GraphEdge(1, 1.0), GraphEdge(2, 1.0)),
                1 to listOf(GraphEdge(3, 1.0)),
                2 to listOf(GraphEdge(3, 1.0)),
                3 to emptyList(),
            ),
        )

        val first = WeightedGraphSearch.dijkstra(graph, 0, 3)

        assertEquals(listOf(0, 1, 3), first.points)
        repeat(50) {
            assertEquals(first, WeightedGraphSearch.dijkstra(graph, 0, 3))
        }
    }

    @Test
    fun `start equals goal returns one node without expansion`() {
        val graph = graph(nodes = listOf(0, 1), edges = mapOf(0 to listOf(GraphEdge(1, 1.0))))

        val result = WeightedGraphSearch.aStar(graph, 0, 0, budget = SearchBudget(1))

        assertEquals(FOUND, result.status)
        assertEquals(listOf(0), result.points)
        assertEquals(0.0, result.cost)
        assertEquals(0, result.expandedNodes)
    }

    @Test
    fun `unreachable goal is reported`() {
        val graph = graph(
            nodes = listOf(0, 1, 2),
            edges = mapOf(0 to listOf(GraphEdge(1, 1.0)), 1 to emptyList(), 2 to emptyList()),
        )

        val result = WeightedGraphSearch.aStar(graph, 0, 2)

        assertEquals(UNREACHABLE, result.status)
        assertTrue(result.points.isEmpty())
    }

    @Test
    fun `search budget stops expansion`() {
        val graph = graph(
            nodes = listOf(0, 1, 2),
            edges = mapOf(
                0 to listOf(GraphEdge(1, 1.0)),
                1 to listOf(GraphEdge(2, 1.0)),
                2 to emptyList(),
            ),
        )

        val result = WeightedGraphSearch.aStar(graph, 0, 2, budget = SearchBudget(1))

        assertEquals(BUDGET_EXHAUSTED, result.status)
        assertTrue(result.points.isEmpty())
        assertEquals(1, result.expandedNodes)
    }

    @Test
    fun `unknown start and goal are rejected`() {
        val graph = graph(nodes = listOf(0, 1), edges = mapOf(0 to listOf(GraphEdge(1, 1.0))))

        assertFailsWith<IllegalArgumentException> {
            WeightedGraphSearch.aStar(graph, 9, 1)
        }
        assertFailsWith<IllegalArgumentException> {
            WeightedGraphSearch.aStar(graph, 0, 9)
        }
    }

    @Test
    fun `duplicate nodes and negative edge costs are rejected`() {
        val duplicate = graph(nodes = listOf(0, 0), edges = emptyMap())

        assertFailsWith<IllegalArgumentException> {
            WeightedGraphSearch.aStar(duplicate, 0, 0)
        }
        assertFailsWith<IllegalArgumentException> { GraphEdge(1, -1.0) }
        assertFailsWith<IllegalArgumentException> { GraphEdge(1, Double.NaN) }
    }

    @Test
    fun `zero cost edges are supported`() {
        val graph = graph(
            nodes = listOf(0, 1, 2),
            edges = mapOf(
                0 to listOf(GraphEdge(1, 0.0)),
                1 to listOf(GraphEdge(2, 0.0)),
                2 to emptyList(),
            ),
        )

        val result = WeightedGraphSearch.dijkstra(graph, 0, 2)

        assertEquals(FOUND, result.status)
        assertEquals(0.0, result.cost)
        assertEquals(listOf(0, 1, 2), result.points)
    }

    private fun graph(
        nodes: List<Int>,
        edges: Map<Int, List<GraphEdge<Int>>>,
    ): WeightedGraph<Int> = object : WeightedGraph<Int> {
        override fun nodes(): List<Int> = nodes

        override fun neighbors(node: Int): List<GraphEdge<Int>> = edges[node].orEmpty()
    }
}
