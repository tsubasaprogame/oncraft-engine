package org.oncraft.pathfinding

import org.oncraft.pathfinding.GridHeuristic.MANHATTAN
import org.oncraft.pathfinding.GridHeuristic.OCTILE
import org.oncraft.pathfinding.NeighborMode.EIGHT
import org.oncraft.pathfinding.NeighborMode.FOUR
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class FlowFieldTest {

    @Test
    fun `open four neighbour field has manhattan distances and unit directions`() {
        val map = GridMap.open(6, 4)
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)
        val goal = GridPoint(2, 1)
        val field = FlowField.fromGoal(map, goal, options)

        assertTrue(field.completed)
        assertEquals(0.0, field.distanceAt(goal))
        assertEquals(2.0, field.distanceAt(0, 1))
        assertEquals(3.0, field.distanceAt(0, 0))
        assertNull(field.directionAt(goal))

        for (y in 0 until map.height) {
            for (x in 0 until map.width) {
                if (x == goal.x && y == goal.y) continue
                val next = field.directionAt(x, y) ?: fail("no direction at ($x,$y)")
                val dx = next.x - x
                val dy = next.y - y
                assertEquals(1, abs(dx) + abs(dy), "direction must be one orthogonal step")
                assertEquals(
                    1.0,
                    field.distanceAt(x, y) - field.distanceAt(next),
                    1e-9,
                    "direction must reduce the distance",
                )
            }
        }

        val start = GridPoint(0, 0)
        val path = field.pathFrom(start)
        assertEquals(start, path.first())
        assertEquals(goal, path.last())
        assertEquals(4, path.size)
        assertEquals(field.distanceAt(start), path.size - 1.0, 1e-9)
        assertEquals(
            GridPathfinder.aStar(map, start, goal, options).cost,
            field.distanceAt(start),
            1e-9,
        )
    }

    @Test
    fun `blocked and unreachable cells have no direction`() {
        val map = GridMap(7, 3) { x, _ -> x == 3 }
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)
        val field = FlowField.fromGoal(map, GridPoint(0, 1), options)

        assertEquals(
            Double.POSITIVE_INFINITY,
            field.distanceAt(6, 1),
            "cell behind a full wall must be unreachable",
        )
        assertNull(field.directionAt(6, 1))
        assertEquals(Double.POSITIVE_INFINITY, field.distanceAt(3, 1))
        assertNull(field.directionAt(3, 1))
        assertEquals(Double.POSITIVE_INFINITY, field.distanceAt(-1, 1))
        assertNull(field.directionAt(-1, 1))
        assertFalse(field.isReachable(6, 1))
        assertTrue(field.pathFrom(GridPoint(6, 1)).isEmpty())
        assertTrue(field.pathFrom(GridPoint(3, 1)).isEmpty())
    }

    @Test
    fun `blocked or out of bounds goal is rejected`() {
        val map = GridMap(7, 3) { x, _ -> x == 3 }
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)

        assertFailsWith<IllegalArgumentException> {
            FlowField.fromGoal(map, GridPoint(3, 1), options)
        }
        assertFailsWith<IllegalArgumentException> {
            FlowField.fromGoal(map, GridPoint(7, 1), options)
        }
    }

    @Test
    fun `out of bounds start throws when reconstructing a path`() {
        val field = FlowField.fromGoal(GridMap.open(3, 3), GridPoint(1, 1))

        assertFailsWith<IllegalArgumentException> { field.pathFrom(GridPoint(3, 1)) }
    }

    @Test
    fun `eight neighbour distances match a star costs`() {
        val map = GridMap(8, 8) { x, y -> x == 3 && y < 6 }
        val options = GridSearchOptions(
            neighborMode = EIGHT,
            cornerPolicy = CornerPolicy.NEVER,
            heuristic = OCTILE,
        )
        val goal = GridPoint(7, 2)
        val field = FlowField.fromGoal(map, goal, options)

        val starts = listOf(
            GridPoint(0, 0),
            GridPoint(2, 4),
            GridPoint(0, 7),
            GridPoint(4, 0),
            GridPoint(7, 7),
        )
        for (start in starts) {
            val path = GridPathfinder.aStar(map, start, goal, options)
            assertEquals(PathStatus.FOUND, path.status, "start $start should reach the goal")
            assertEquals(
                path.cost,
                field.distanceAt(start),
                1e-9,
                "flow field and A* differ for $start",
            )
            val reconstructed = field.pathFrom(start)
            assertEquals(start, reconstructed.first())
            assertEquals(goal, reconstructed.last())
        }
    }

    @Test
    fun `exhausted budget leaves a deterministic partial field`() {
        val map = GridMap.open(20, 20)
        val options = GridSearchOptions(neighborMode = FOUR, heuristic = MANHATTAN)

        val field = FlowField.fromGoal(map, GridPoint(0, 0), options, SearchBudget(5))

        assertFalse(field.completed)
        assertEquals(0.0, field.distanceAt(0, 0))
        assertEquals(Double.POSITIVE_INFINITY, field.distanceAt(19, 19))
    }
}
