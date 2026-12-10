package org.oncraft.pathfinding

import org.oncraft.pathfinding.PathStatus.BLOCKED_GOAL
import org.oncraft.pathfinding.PathStatus.BLOCKED_START
import org.oncraft.pathfinding.PathStatus.BUDGET_EXHAUSTED
import org.oncraft.pathfinding.PathStatus.FOUND
import org.oncraft.pathfinding.PathStatus.UNREACHABLE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HexPathfinderTest {

    @Test
    fun `cube distance and neighbour directions are consistent`() {
        val origin = HexCoord(0, 0)

        assertEquals(3, origin.distanceTo(HexCoord(3, -3)))
        assertEquals(3, HexCoord(3, -3).distanceTo(origin))
        assertEquals(6, HexCoord.DIRECTIONS.toSet().size)
        for (direction in HexCoord.DIRECTIONS) {
            assertEquals(1, origin.distanceTo(origin + direction))
        }
        // Axial s is derived from q and r and stays consistent under addition.
        assertEquals(origin.s + HexCoord(2, -1).s, (origin + HexCoord(2, -1)).s)
    }

    @Test
    fun `finds straight hex path`() {
        val start = HexCoord(0, 0)
        val goal = HexCoord(3, 0)

        val result = HexPathfinder.aStar(HexMap.OPEN, start, goal)

        assertEquals(FOUND, result.status)
        assertEquals(3.0, result.cost, 1e-12)
        assertEquals(4, result.points.size)
        assertEquals(start, result.points.first())
        assertEquals(goal, result.points.last())
        for (i in 1 until result.points.size) {
            assertEquals(1, result.points[i - 1].distanceTo(result.points[i]))
        }
    }

    @Test
    fun `detours around blocked hexes`() {
        val map = HexMap.of(setOf(HexCoord(1, 0), HexCoord(2, 0)))

        val result = HexPathfinder.aStar(map, HexCoord(0, 0), HexCoord(3, 0))

        assertEquals(FOUND, result.status)
        assertEquals(4.0, result.cost, 1e-12)
        assertTrue(result.points.none { it == HexCoord(1, 0) || it == HexCoord(2, 0) })
        for (i in 1 until result.points.size) {
            assertEquals(1, result.points[i - 1].distanceTo(result.points[i]))
        }
    }

    @Test
    fun `equal cost hex searches are reproducible`() {
        val start = HexCoord(0, 0)
        val goal = HexCoord(4, -2)
        val first = HexPathfinder.aStar(HexMap.OPEN, start, goal)

        repeat(50) {
            assertEquals(first, HexPathfinder.aStar(HexMap.OPEN, start, goal))
        }
        assertEquals(4.0, first.cost, 1e-12)
        assertEquals(start, first.points.first())
        assertEquals(goal, first.points.last())
    }

    @Test
    fun `blocked hex start and goal are reported`() {
        val map = HexMap.of(setOf(HexCoord(0, 0), HexCoord(2, 2)))

        val blockedStart = HexPathfinder.aStar(map, HexCoord(0, 0), HexCoord(1, 0))
        val blockedGoal = HexPathfinder.aStar(map, HexCoord(1, 0), HexCoord(2, 2))

        assertEquals(BLOCKED_START, blockedStart.status)
        assertEquals(BLOCKED_GOAL, blockedGoal.status)
        assertTrue(blockedStart.points.isEmpty())
        assertTrue(blockedGoal.points.isEmpty())
    }

    @Test
    fun `start equals goal returns one hex without expansion`() {
        val point = HexCoord(7, -3)

        val result = HexPathfinder.aStar(HexMap.OPEN, point, point, SearchBudget(1))

        assertEquals(FOUND, result.status)
        assertEquals(listOf(point), result.points)
        assertEquals(0.0, result.cost)
        assertEquals(0, result.expandedNodes)
    }

    @Test
    fun `unreachable hex goal is reported`() {
        // A one-cell wall ring: all six neighbours of the origin are blocked, the goal is outside.
        val ring = HexCoord.DIRECTIONS.map { HexCoord(0, 0) + it }.toSet()
        val map = HexMap.of(ring)

        val result = HexPathfinder.aStar(map, HexCoord(0, 0), HexCoord(2, 0))

        assertEquals(UNREACHABLE, result.status)
        assertTrue(result.points.isEmpty())
        assertTrue(result.expandedNodes > 0)
    }

    @Test
    fun `hex search budget stops expansion`() {
        val result = HexPathfinder.aStar(
            HexMap.OPEN,
            HexCoord(0, 0),
            HexCoord(3, 0),
            SearchBudget(1),
        )

        assertEquals(BUDGET_EXHAUSTED, result.status)
        assertTrue(result.points.isEmpty())
        assertEquals(1, result.expandedNodes)
    }

    @Test
    fun `axial and pixel conversions agree with HexGeometry`() {
        val coord = HexCoord(2, -1)
        val (x, y) = coord.pixelCenter(10f)

        assertEquals(coord, HexCoord.fromPixel(x, y, 10f))
    }
}
