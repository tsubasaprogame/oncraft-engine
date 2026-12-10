package org.oncraft.streaming

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CellMathTest {

    @Test
    fun `floor semantics place negative positions in the lower cell`() {
        assertEquals(CellCoord(-1, 0), CellCoord.fromWorld(-0.1, 0.0, 10.0))
        assertEquals(CellCoord(-1, 0), CellCoord.fromWorld(-10.0, 0.0, 10.0))
        assertEquals(CellCoord(-2, 0), CellCoord.fromWorld(-10.1, 0.0, 10.0))
        assertEquals(CellCoord(0, 0), CellCoord.fromWorld(9.999, 0.0, 10.0))
        assertEquals(CellCoord(1, 0), CellCoord.fromWorld(10.0, 0.0, 10.0))
        assertEquals(CellCoord(-1, -1), CellCoord.fromWorld(-1.0, -1.0, 10.0))
    }

    @Test
    fun `world conversion validates size and finite coordinates`() {
        assertFailsWith<IllegalArgumentException> { CellCoord.fromWorld(0.0, 0.0, 0.0) }
        assertFailsWith<IllegalArgumentException> { CellCoord.fromWorld(0.0, 0.0, -1.0) }
        assertFailsWith<IllegalArgumentException> {
            CellCoord.fromWorld(Double.NaN, 0.0, 10.0)
        }
        assertFailsWith<IllegalArgumentException> {
            CellCoord.fromWorld(0.0, Double.POSITIVE_INFINITY, 10.0)
        }
    }

    @Test
    fun `natural ordering is x then z`() {
        val cells = listOf(
            CellCoord(1, -2),
            CellCoord(-1, 3),
            CellCoord(-1, 1),
            CellCoord(0, 0),
            CellCoord(-1, 2),
        )

        assertEquals(
            listOf(
                CellCoord(-1, 1),
                CellCoord(-1, 2),
                CellCoord(-1, 3),
                CellCoord(0, 0),
                CellCoord(1, -2),
            ),
            cells.sorted(),
        )
    }

    @Test
    fun `ring selects exactly the Chebyshev shell`() {
        val centre = CellCoord(3, -2)

        assertEquals(listOf(centre), centre.ring(0))
        assertEquals(4, centre.neighbors4().size)
        assertEquals(centre.ring(1), centre.neighbors8())
        assertEquals(8, centre.ring(1).size)

        val ring = centre.ring(2)
        assertEquals(16, ring.size)
        assertTrue(ring.all { it.chebyshevDistance(centre) == 2L })
        assertEquals(ring, ring.sorted())
        assertTrue(CellCoord(1, -2) in ring)
        assertTrue(CellCoord(5, -2) in ring)
        assertTrue(CellCoord(1, -4) in ring)
        assertTrue(CellCoord(5, 0) in ring)
        assertTrue(CellCoord(3, -2) !in ring)
    }

    @Test
    fun `disk includes centre and every smaller ring`() {
        val centre = CellCoord(-1, 2)
        val disk = centre.disk(2)

        assertEquals(25, disk.size)
        assertTrue(centre in disk)
        assertTrue(disk.containsAll(centre.ring(1)))
        assertTrue(disk.containsAll(centre.ring(2)))
        assertTrue(disk.all { it.chebyshevDistance(centre) <= 2L })
        assertEquals(disk, disk.sorted())
    }

    @Test
    fun `negative radii are rejected`() {
        assertFailsWith<IllegalArgumentException> { CellCoord(0, 0).ring(-1) }
        assertFailsWith<IllegalArgumentException> { CellCoord(0, 0).disk(-1) }
    }

    @Test
    fun `distances and offsets are consistent`() {
        val origin = CellCoord(0, 0)
        assertEquals(3L, origin.chebyshevDistance(CellCoord(-3, 2)))
        assertEquals(5L, origin.manhattanDistance(CellCoord(-3, 2)))
        assertEquals(CellCoord(2, -4), origin.offset(2, -4))
        assertEquals(CellCoord(1, 1), CellCoord(2, 3) - CellCoord(1, 2))
        assertEquals(CellCoord(3, 5), CellCoord(2, 3) + CellCoord(1, 2))
    }

    @Test
    fun `extreme distances saturate instead of wrapping`() {
        val low = CellCoord(Long.MIN_VALUE, Long.MIN_VALUE)
        val high = CellCoord(Long.MAX_VALUE, Long.MAX_VALUE)

        assertEquals(Long.MAX_VALUE, low.chebyshevDistance(high))
        assertEquals(Long.MAX_VALUE, low.manhattanDistance(high))
        assertEquals(Long.MAX_VALUE, CellCoord(0L, 0L).chebyshevDistance(low))
        assertEquals(0L, low.chebyshevDistance(low))
    }

    @Test
    fun `impossible ring and disk capacity is rejected before allocation`() {
        assertFailsWith<IllegalArgumentException> {
            CellCoord(0, 0).ring(1_000_000_000)
        }
        assertFailsWith<IllegalArgumentException> {
            CellCoord(0, 0).disk(50_000)
        }
    }

    @Test
    fun `cell aliases are the same identity`() {
        val cell: CellId = CellCoord(7, -9)
        val key: CellKey = cell
        assertEquals(CellCoord(7, -9), key)
    }
}
