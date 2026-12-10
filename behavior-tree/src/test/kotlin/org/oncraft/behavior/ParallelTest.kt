package org.oncraft.behavior

import kotlin.test.Test
import kotlin.test.assertEquals

class ParallelTest {

    @Test
    fun `parallel ticks children in order and reaches the success threshold`() {
        val order = mutableListOf<String>()
        var bTicks = 0
        val parallel = Parallel(
            "root",
            children = listOf(
                ActionNode("a") { order += "a"; BehaviorStatus.SUCCESS },
                ActionNode("b") {
                    order += "b"
                    bTicks += 1
                    if (bTicks < 2) BehaviorStatus.RUNNING else BehaviorStatus.SUCCESS
                },
                ActionNode("c") { order += "c"; BehaviorStatus.SUCCESS },
            ),
            successThreshold = 3,
            failureThreshold = 1,
        )

        assertEquals(BehaviorStatus.RUNNING, parallel.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.SUCCESS, parallel.tick(BehaviorContext(tick = 2)))
        assertEquals(listOf("a", "b", "c", "b"), order)
    }

    @Test
    fun `parallel failure threshold aborts still-running children`() {
        val running = ProbeNode("running") { BehaviorStatus.RUNNING }
        val parallel = Parallel(
            "root",
            children = listOf(
                ActionNode("ok") { BehaviorStatus.SUCCESS },
                ActionNode("bad") { BehaviorStatus.FAILURE },
                running,
            ),
            successThreshold = 2,
            failureThreshold = 1,
        )

        assertEquals(BehaviorStatus.FAILURE, parallel.tick(BehaviorContext(tick = 1)))
        assertEquals(1, running.ticks)
        assertEquals(1, running.resets)
    }

    @Test
    fun `failure wins when both thresholds are reachable in the same pass`() {
        val parallel = Parallel(
            "root",
            children = listOf(
                ActionNode("ok") { BehaviorStatus.SUCCESS },
                ActionNode("bad") { BehaviorStatus.FAILURE },
                ActionNode("ok2") { BehaviorStatus.SUCCESS },
            ),
            successThreshold = 1,
            failureThreshold = 1,
        )

        assertEquals(BehaviorStatus.FAILURE, parallel.tick(BehaviorContext(tick = 1)))
    }

    @Test
    fun `parallel reset clears completion state and resets children`() {
        val first = ProbeNode("first") { BehaviorStatus.SUCCESS }
        val second = ProbeNode("second") { BehaviorStatus.RUNNING }
        val parallel = Parallel(
            "root",
            children = listOf(first, second),
            successThreshold = 2,
            failureThreshold = 1,
        )

        assertEquals(BehaviorStatus.RUNNING, parallel.tick(BehaviorContext(tick = 1)))
        assertEquals(1, first.ticks)
        assertEquals(1, second.ticks)

        parallel.reset()

        assertEquals(1, first.resets)
        assertEquals(1, second.resets)

        assertEquals(BehaviorStatus.RUNNING, parallel.tick(BehaviorContext(tick = 2)))
        assertEquals(2, first.ticks)
        assertEquals(2, second.ticks)
    }
}
