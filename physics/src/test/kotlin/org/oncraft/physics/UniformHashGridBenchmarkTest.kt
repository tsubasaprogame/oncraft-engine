package org.oncraft.physics

import com.sun.management.ThreadMXBean
import org.junit.jupiter.api.Test
import java.lang.management.ManagementFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UniformHashGridBenchmarkTest {

    @Test
    fun `warmed 200 mixed-body rebuilds allocate zero and report timing`() {
        val bodies = mixedBodies()
        val expected = bruteForcePairs(bodies)
        assertTrue(expected.isNotEmpty())
        val broadphase = UniformHashGridBroadphase(cellSize = 1f)
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        if (!bean.isThreadAllocatedMemoryEnabled) {
            bean.isThreadAllocatedMemoryEnabled = true
        }
        val threadId = Thread.currentThread().id

        repeat(WARMUP_REBUILDS) { broadphase.rebuild(bodies) }
        assertEquals(expected, broadphase.pairs())

        val elapsedNanos = LongArray(MEASURED_REBUILDS)
        repeat(MEASURED_REBUILDS) { index ->
            val allocatedBefore = bean.getThreadAllocatedBytes(threadId)
            val startedAt = System.nanoTime()
            broadphase.rebuild(bodies)
            elapsedNanos[index] = System.nanoTime() - startedAt
            val allocated = bean.getThreadAllocatedBytes(threadId) - allocatedBefore
            assertEquals(0L, allocated, "Warmed mixed-body rebuild $index allocated $allocated bytes")
        }
        assertEquals(expected, broadphase.pairs())

        val sortedNanos = elapsedNanos.sorted()
        val medianMicros = sortedNanos[sortedNanos.size / 2] / 1_000.0
        val p95Micros = sortedNanos[(sortedNanos.size * 95 + 99) / 100 - 1] / 1_000.0
        println(
            "UniformHashGridBroadphase 200 mixed bodies: " +
                "${broadphase.pairCount} candidates, $MEASURED_REBUILDS warmed rebuilds, " +
                "0 bytes/rebuild, median=${"%.3f".format(medianMicros)} us, " +
                "p95=${"%.3f".format(p95Micros)} us (timing not gated)",
        )
    }

    private fun mixedBodies(): List<PhysicsBody> = List(BODY_COUNT) { index ->
        val x = (index % 20) * 1.25f - 12f
        val y = (index / 20) * 1.25f - 6f
        val angle = (index % 8) * 0.2f
        val id = "body-${"%03d".format(index)}"
        when (index % 3) {
            0 -> PhysicsBody(id, Circle(0.55f + (index % 5) * 0.08f), x, y, angle)
            1 -> PhysicsBody(id, Box(0.65f, 0.35f + (index % 4) * 0.1f), x, y, angle)
            else -> PhysicsBody(id, triangle, x, y, angle)
        }
    }

    private companion object {
        const val BODY_COUNT = 200
        const val WARMUP_REBUILDS = 64
        const val MEASURED_REBUILDS = 128

        val triangle = Polygon(
            listOf(
                Vec2(-0.8f, -0.45f),
                Vec2(0.75f, -0.35f),
                Vec2(0.1f, 0.8f),
            ),
        )
    }
}
