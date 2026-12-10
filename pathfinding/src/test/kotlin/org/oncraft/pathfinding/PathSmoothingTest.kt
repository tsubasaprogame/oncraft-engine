package org.oncraft.pathfinding

import org.oncraft.pathfinding.CornerPolicy.ALWAYS
import org.oncraft.pathfinding.CornerPolicy.NEVER
import org.oncraft.pathfinding.CornerPolicy.ONLY_WHEN_ONE_OPEN
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PathSmoothingTest {

    @Test
    fun `smooths an open dogleg down to its endpoints`() {
        val map = GridMap.open(5, 5)
        val path = listOf(
            GridPoint(0, 0),
            GridPoint(1, 0),
            GridPoint(1, 1),
            GridPoint(2, 1),
            GridPoint(2, 2),
        )

        val smoothed = PathSmoothing.smooth(path, map)

        assertEquals(listOf(GridPoint(0, 0), GridPoint(2, 2)), smoothed)
    }

    @Test
    fun `never cuts a shortcut through a wall`() {
        val map = GridMap(7, 5) { x, y -> x == 3 && y < 4 }
        val path = listOf(
            GridPoint(0, 0),
            GridPoint(1, 0),
            GridPoint(2, 0),
            GridPoint(2, 1),
            GridPoint(2, 2),
            GridPoint(2, 3),
            GridPoint(2, 4),
            GridPoint(3, 4),
            GridPoint(4, 4),
            GridPoint(5, 4),
            GridPoint(6, 4),
        )

        val smoothed = PathSmoothing.smooth(path, map)

        assertEquals(path.first(), smoothed.first())
        assertEquals(path.last(), smoothed.last())
        assertTrue(smoothed.size < path.size, "straight parts should be smoothed")
        for (point in smoothed) assertTrue(map.isWalkable(point), "blocked smoothed point $point")
        for (i in 1 until smoothed.size) {
            assertTrue(
                PathSmoothing.hasLineOfSight(map, smoothed[i - 1], smoothed[i]),
                "smoothed segment crosses a blocked cell: ${smoothed[i - 1]} -> ${smoothed[i]}",
            )
        }
        assertFalse(
            PathSmoothing.hasLineOfSight(map, GridPoint(0, 0), GridPoint(6, 0)),
            "line of sight must not pass through the wall",
        )
    }

    @Test
    fun `supercover refuses a diagonal between two blocked orthogonals`() {
        val map = GridMap(3, 3) { x, y -> x == 1 && y == 0 }
        val from = GridPoint(0, 0)
        val to = GridPoint(1, 1)

        assertFalse(PathSmoothing.hasLineOfSight(map, from, to, NEVER))
        assertTrue(PathSmoothing.hasLineOfSight(map, from, to, ONLY_WHEN_ONE_OPEN))
        assertTrue(PathSmoothing.hasLineOfSight(map, from, to, ALWAYS))
    }

    @Test
    fun `straight line of sight stops at a blocked cell`() {
        val map = GridMap(5, 3) { x, _ -> x == 2 }

        assertFalse(PathSmoothing.hasLineOfSight(map, GridPoint(0, 1), GridPoint(4, 1)))
        assertTrue(PathSmoothing.hasLineOfSight(map, GridPoint(0, 1), GridPoint(1, 1)))
        assertTrue(PathSmoothing.hasLineOfSight(map, GridPoint(3, 1), GridPoint(4, 1)))
    }

    @Test
    fun `empty single point and two point paths are preserved`() {
        val map = GridMap.open(3, 3)

        assertTrue(PathSmoothing.smooth(emptyList(), map).isEmpty())
        assertEquals(
            listOf(GridPoint(1, 1)),
            PathSmoothing.smooth(listOf(GridPoint(1, 1)), map),
        )
        assertEquals(
            listOf(GridPoint(0, 0), GridPoint(1, 0)),
            PathSmoothing.smooth(listOf(GridPoint(0, 0), GridPoint(1, 0)), map),
        )
    }

    @Test
    fun `smoothed path stays walkable and reachable`() {
        val map = GridMap(8, 8) { x, y -> (x == 4 && y < 6) || (x == 2 && y > 1 && y < 5) }
        val options = GridSearchOptions(
            neighborMode = NeighborMode.EIGHT,
            cornerPolicy = NEVER,
            heuristic = GridHeuristic.OCTILE,
        )
        val raw = GridPathfinder.aStar(map, GridPoint(0, 6), GridPoint(7, 7), options)

        assertEquals(PathStatus.FOUND, raw.status)
        val smoothed = PathSmoothing.smooth(raw.points, map)

        assertEquals(raw.points.first(), smoothed.first())
        assertEquals(raw.points.last(), smoothed.last())
        for (point in smoothed) assertTrue(map.isWalkable(point))
        for (i in 1 until smoothed.size) {
            assertTrue(PathSmoothing.hasLineOfSight(map, smoothed[i - 1], smoothed[i]))
        }
    }
}
