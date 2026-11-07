package org.oncraft.physics

import com.sun.management.ThreadMXBean
import org.junit.jupiter.api.Test
import java.lang.management.ManagementFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UniformHashGridDeterminismTest {

    @Test
    fun `reversed and LCG-shuffled inputs have identical canonical results`() {
        val bodies = listOf(
            body("z-last", Circle(1.25f), x = -2f, y = -2f),
            body("a-first", Box(0.75f, 1.5f), x = 0f, y = 0f),
            body("middle", Circle(0.5f), x = 1f, y = 0f),
            body("large", Box(3f, 0.5f), x = -1f, y = 2f),
            body("small", Circle(0.25f), x = -3f, y = 2f),
            body("touching", Circle(0.5f), x = 2f, y = 0f),
            body("separate", Circle(0.25f), x = 8f, y = 8f),
        )
        val expected = bruteForcePairs(bodies)
        val broadphase = UniformHashGridBroadphase(cellSize = 2f)

        broadphase.rebuild(bodies)
        assertEquals(expected, broadphase.pairs())

        broadphase.rebuild(bodies.reversed())
        assertEquals(expected, broadphase.pairs())

        broadphase.rebuild(lcgShuffle(bodies))
        assertEquals(expected, broadphase.pairs())
    }

    @Test
    fun `repeated rebuilds remain canonical after a larger result set`() {
        val broadphase = UniformHashGridBroadphase(cellSize = 1f)
        val crowded = List(12) { index ->
            body("body-${"%02d".format(index)}", Circle(2f), x = index * 0.25f)
        }
        broadphase.rebuild(crowded)
        assertEquals(bruteForcePairs(crowded), broadphase.pairs())

        val sparse = listOf(
            body("b", Circle(1f), x = 0f),
            body("a", Circle(1f), x = 1f),
        )
        broadphase.rebuild(sparse)

        assertEquals(listOf("a" to "b"), broadphase.pairs())
    }

    @Test
    fun `warmed 200-body rebuild allocates zero bytes on calling thread`() {
        val bodies = List(200) { index ->
            body(
                "body-${"%03d".format(index)}",
                Circle(0.75f),
                x = (index % 20) * 1.5f,
                y = (index / 20) * 1.5f,
            )
        }
        val broadphase = UniformHashGridBroadphase(cellSize = 1f)
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        if (!bean.isThreadAllocatedMemoryEnabled) {
            bean.isThreadAllocatedMemoryEnabled = true
        }
        repeat(32) { broadphase.rebuild(bodies) }
        val threadId = Thread.currentThread().id

        val before = bean.getThreadAllocatedBytes(threadId)
        broadphase.rebuild(bodies)
        val allocated = bean.getThreadAllocatedBytes(threadId) - before

        assertEquals(0L, allocated, "Warmed rebuild allocated $allocated bytes")
    }
}

private fun lcgShuffle(bodies: List<PhysicsBody>): List<PhysicsBody> {
    val result = bodies.toMutableList()
    var state = 0x13579bdf
    for (index in result.lastIndex downTo 1) {
        state = state * 1664525 + 1013904223
        val other = (state and Int.MAX_VALUE) % (index + 1)
        val temporary = result[index]
        result[index] = result[other]
        result[other] = temporary
    }
    return result
}
