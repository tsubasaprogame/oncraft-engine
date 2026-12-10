package org.oncraft.pathfinding

import org.oncraft.pathfinding.CornerPolicy.ALWAYS
import org.oncraft.pathfinding.CornerPolicy.NEVER
import org.oncraft.pathfinding.CornerPolicy.ONLY_WHEN_ONE_OPEN
import org.oncraft.pathfinding.GridHeuristic.MANHATTAN
import org.oncraft.pathfinding.GridHeuristic.OCTILE
import org.oncraft.pathfinding.NeighborMode.EIGHT
import org.oncraft.pathfinding.NeighborMode.FOUR
import org.oncraft.pathfinding.PathStatus.BLOCKED_GOAL
import org.oncraft.pathfinding.PathStatus.BLOCKED_START
import org.oncraft.pathfinding.PathStatus.BUDGET_EXHAUSTED
import org.oncraft.pathfinding.PathStatus.FOUND
import org.oncraft.pathfinding.PathStatus.UNREACHABLE
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GridPathfinderTest {

    @Test
    fun `finds straight path in four neighbour mode`() {
        val map = GridMap.open(6, 3)
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)

        val result = GridPathfinder.aStar(map, GridPoint(0, 0), GridPoint(5, 0), options)

        assertEquals(FOUND, result.status)
        assertEquals(5.0, result.cost, 1e-12)
        assertEquals(GridPoint(0, 0), result.points.first())
        assertEquals(GridPoint(5, 0), result.points.last())
        assertEquals(6, result.points.size)
        assertValidPath(map, result.points, options)
    }

    @Test
    fun `detours around an obstacle through the only gap`() {
        val map = GridMap(5, 5) { x, y -> x == 2 && y <= 3 }
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)

        val result = GridPathfinder.aStar(map, GridPoint(0, 2), GridPoint(4, 2), options)

        assertEquals(FOUND, result.status)
        assertEquals(8.0, result.cost, 1e-12)
        assertTrue(result.points.any { it.y == 4 }, "path must use the gap on the last row")
        assertValidPath(map, result.points, options)
    }

    @Test
    fun `reports unreachable goal`() {
        val map = GridMap(5, 5) { x, _ -> x == 2 }

        val result = GridPathfinder.aStar(map, GridPoint(0, 0), GridPoint(4, 0))

        assertEquals(UNREACHABLE, result.status)
        assertTrue(result.points.isEmpty())
        assertTrue(result.expandedNodes > 0)
    }

    @Test
    fun `start equals goal returns a single point without expansion`() {
        val map = GridMap.open(3, 3)
        val point = GridPoint(1, 1)

        val result = GridPathfinder.aStar(map, point, point, budget = SearchBudget(1))

        assertEquals(FOUND, result.status)
        assertEquals(listOf(point), result.points)
        assertEquals(0.0, result.cost)
        assertEquals(0, result.expandedNodes)
    }

    @Test
    fun `blocked start and blocked goal are reported explicitly`() {
        val map = GridMap(3, 3) { x, y -> (x == 0 && y == 0) || (x == 2 && y == 2) }

        val blockedStart = GridPathfinder.aStar(map, GridPoint(0, 0), GridPoint(1, 1))
        val blockedGoal = GridPathfinder.aStar(map, GridPoint(1, 1), GridPoint(2, 2))

        assertEquals(BLOCKED_START, blockedStart.status)
        assertTrue(blockedStart.points.isEmpty())
        assertEquals(BLOCKED_GOAL, blockedGoal.status)
        assertTrue(blockedGoal.points.isEmpty())
    }

    @Test
    fun `out of bounds start and goal throw`() {
        val map = GridMap.open(3, 3)

        assertFailsWith<IllegalArgumentException> {
            GridPathfinder.aStar(map, GridPoint(-1, 0), GridPoint(2, 2))
        }
        assertFailsWith<IllegalArgumentException> {
            GridPathfinder.aStar(map, GridPoint(0, 0), GridPoint(3, 2))
        }
    }

    @Test
    fun `four and eight neighbours produce different optimal costs`() {
        val map = GridMap.open(5, 5)
        val start = GridPoint(0, 0)
        val goal = GridPoint(2, 2)

        val four = GridPathfinder.aStar(
            map,
            start,
            goal,
            GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN),
        )
        val eight = GridPathfinder.aStar(
            map,
            start,
            goal,
            GridSearchOptions(neighborMode = EIGHT, heuristic = OCTILE),
        )

        assertEquals(4.0, four.cost, 1e-12)
        assertEquals(2.0 * DIAGONAL_COST_SQRT_2, eight.cost, 1e-12)
        assertEquals(
            listOf(GridPoint(0, 0), GridPoint(1, 1), GridPoint(2, 2)),
            eight.points,
        )
    }

    @Test
    fun `diagonal cost is configurable`() {
        val map = GridMap.open(3, 3)
        val options = GridSearchOptions(
            neighborMode = EIGHT,
            diagonalCost = 1.0,
            heuristic = OCTILE,
        )

        val result = GridPathfinder.aStar(map, GridPoint(0, 0), GridPoint(2, 2), options)

        assertEquals(FOUND, result.status)
        assertEquals(2.0, result.cost, 1e-12)
    }

    @Test
    fun `corner cutting policy forbids squeezing between two blocked cells`() {
        val map = GridMap(2, 2) { x, y -> (x == 1 && y == 0) || (x == 0 && y == 1) }
        val start = GridPoint(0, 0)
        val goal = GridPoint(1, 1)

        fun options(policy: CornerPolicy) =
            GridSearchOptions(neighborMode = EIGHT, cornerPolicy = policy, heuristic = OCTILE)

        assertEquals(UNREACHABLE, GridPathfinder.aStar(map, start, goal, options(NEVER)).status)
        assertEquals(
            UNREACHABLE,
            GridPathfinder.aStar(map, start, goal, options(ONLY_WHEN_ONE_OPEN)).status,
        )

        val always = GridPathfinder.aStar(map, start, goal, options(ALWAYS))
        assertEquals(FOUND, always.status)
        assertEquals(listOf(start, goal), always.points)
        assertEquals(DIAGONAL_COST_SQRT_2, always.cost, 1e-12)
    }

    @Test
    fun `corner policy allows a diagonal when one orthogonal is open`() {
        val map = GridMap(2, 2) { x, y -> x == 1 && y == 0 }
        val start = GridPoint(0, 0)
        val goal = GridPoint(1, 1)

        fun options(policy: CornerPolicy) =
            GridSearchOptions(neighborMode = EIGHT, cornerPolicy = policy, heuristic = OCTILE)

        val strict = GridPathfinder.aStar(map, start, goal, options(NEVER))
        val relaxed = GridPathfinder.aStar(map, start, goal, options(ONLY_WHEN_ONE_OPEN))

        assertEquals(FOUND, strict.status)
        assertEquals(2.0, strict.cost, 1e-12)
        assertValidPath(map, strict.points, options(NEVER))

        assertEquals(FOUND, relaxed.status)
        assertEquals(DIAGONAL_COST_SQRT_2, relaxed.cost, 1e-12)
        assertEquals(listOf(start, goal), relaxed.points)
    }

    @Test
    fun `equal cost searches are reproducible and use a stable tie break`() {
        val map = GridMap.open(9, 9)
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)
        val first = GridPathfinder.aStar(map, GridPoint(0, 0), GridPoint(4, 4), options)

        repeat(50) {
            assertEquals(
                first,
                GridPathfinder.aStar(map, GridPoint(0, 0), GridPoint(4, 4), options),
            )
        }
        assertEquals(8.0, first.cost, 1e-12)
        assertValidPath(map, first.points, options)
    }

    @Test
    fun `two equal cost paths resolve to the first discovered route`() {
        // In FOUR mode with Manhattan, both "east then south" and "south then east" cost 2.
        // Fixed direction order is east, north, west, south, so east is discovered first.
        val map = GridMap.open(2, 2)
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)

        val result = GridPathfinder.aStar(map, GridPoint(0, 0), GridPoint(1, 1), options)

        assertEquals(
            listOf(GridPoint(0, 0), GridPoint(1, 0), GridPoint(1, 1)),
            result.points,
        )
    }

    @Test
    fun `search budget stops expansion deterministically`() {
        val map = GridMap.open(10, 1)
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)

        val exhausted = GridPathfinder.aStar(
            map,
            GridPoint(0, 0),
            GridPoint(9, 0),
            options,
            SearchBudget(3),
        )
        val complete = GridPathfinder.aStar(
            map,
            GridPoint(0, 0),
            GridPoint(9, 0),
            options,
            SearchBudget(10),
        )

        assertEquals(BUDGET_EXHAUSTED, exhausted.status)
        assertTrue(exhausted.points.isEmpty())
        assertEquals(3, exhausted.expandedNodes)
        assertEquals(FOUND, complete.status)
        assertEquals(9.0, complete.cost, 1e-12)
    }

    @Test
    fun `dijkstra matches a star cost`() {
        val map = GridMap(7, 7) { x, y -> x == 3 && y != 6 }
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)
        val start = GridPoint(0, 0)
        val goal = GridPoint(6, 6)

        val aStar = GridPathfinder.aStar(map, start, goal, options)
        val dijkstra = GridPathfinder.dijkstra(map, start, goal, options)

        assertEquals(FOUND, aStar.status)
        assertEquals(FOUND, dijkstra.status)
        assertEquals(aStar.cost, dijkstra.cost, 1e-12)
        assertValidPath(map, dijkstra.points, options)
    }

    @Test
    fun `best first finds a path but is not required to be optimal`() {
        val map = GridMap.open(6, 6)
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)

        val result = GridPathfinder.bestFirst(map, GridPoint(0, 0), GridPoint(5, 5), options)

        assertEquals(FOUND, result.status)
        assertValidPath(map, result.points, options)
    }

    @Test
    fun `grid map snapshots walkability at construction time`() {
        var blocked = false
        val map = GridMap(2, 2) { _, _ -> blocked }

        blocked = true

        assertTrue(map.isWalkable(0, 0))
        assertFalse(map.isBlocked(0, 0))
    }

    @Test
    fun `invalid dimensions and budgets are rejected`() {
        assertFailsWith<IllegalArgumentException> { GridMap.open(0, 2) }
        assertFailsWith<IllegalArgumentException> { GridMap.open(2, -1) }
        assertFailsWith<IllegalArgumentException> { SearchBudget(0) }
        assertFailsWith<IllegalArgumentException> {
            GridSearchOptions(diagonalCost = Double.NaN)
        }
        assertFailsWith<IllegalArgumentException> {
            GridSearchOptions(diagonalCost = 0.5)
        }
    }

    private fun assertValidPath(
        map: GridMap,
        path: List<GridPoint>,
        options: GridSearchOptions,
    ) {
        assertTrue(path.isNotEmpty())
        for (point in path) assertTrue(map.isWalkable(point), "blocked path point $point")
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            val dx = b.x - a.x
            val dy = b.y - a.y
            assertTrue(abs(dx) <= 1 && abs(dy) <= 1, "non-adjacent step $a -> $b")
            assertFalse(dx == 0 && dy == 0, "zero-length step at $a")
            val diagonal = dx != 0 && dy != 0
            if (!diagonal) continue
            assertTrue(options.neighborMode == EIGHT, "diagonal step in FOUR mode: $a -> $b")
            when (options.cornerPolicy) {
                NEVER -> assertTrue(
                    map.isWalkable(a.x + dx, a.y) && map.isWalkable(a.x, a.y + dy),
                    "corner-cut step $a -> $b",
                )
                ONLY_WHEN_ONE_OPEN -> assertTrue(
                    map.isWalkable(a.x + dx, a.y) || map.isWalkable(a.x, a.y + dy),
                    "squeezed step $a -> $b",
                )
                ALWAYS -> Unit
            }
        }
    }
}
