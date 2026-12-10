package org.oncraft.behavior

import kotlin.test.Test
import kotlin.test.assertEquals

class CompositeTest {

    @Test
    fun `sequence succeeds when all children succeed in order`() {
        val order = mutableListOf<String>()
        val sequence = Sequence(
            "root",
            children = listOf(
                ActionNode("a") { order += "a"; BehaviorStatus.SUCCESS },
                ActionNode("b") { order += "b"; BehaviorStatus.SUCCESS },
                ActionNode("c") { order += "c"; BehaviorStatus.SUCCESS },
            ),
        )

        assertEquals(BehaviorStatus.SUCCESS, sequence.tick(BehaviorContext()))
        assertEquals(listOf("a", "b", "c"), order)
    }

    @Test
    fun `sequence stops at the first failure`() {
        val order = mutableListOf<String>()
        val sequence = Sequence(
            "root",
            children = listOf(
                ActionNode("a") { order += "a"; BehaviorStatus.SUCCESS },
                ActionNode("b") { order += "b"; BehaviorStatus.FAILURE },
                ActionNode("c") { order += "c"; BehaviorStatus.SUCCESS },
            ),
        )

        assertEquals(BehaviorStatus.FAILURE, sequence.tick(BehaviorContext()))
        assertEquals(listOf("a", "b"), order)
    }

    @Test
    fun `sequence resumes at a running child without re-ticking earlier children`() {
        var aTicks = 0
        var bTicks = 0
        var cTicks = 0
        val sequence = Sequence(
            "root",
            children = listOf(
                ActionNode("a") { aTicks += 1; BehaviorStatus.SUCCESS },
                ActionNode("b") {
                    bTicks += 1
                    if (bTicks < 3) BehaviorStatus.RUNNING else BehaviorStatus.SUCCESS
                },
                ActionNode("c") { cTicks += 1; BehaviorStatus.SUCCESS },
            ),
        )

        assertEquals(BehaviorStatus.RUNNING, sequence.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.RUNNING, sequence.tick(BehaviorContext(tick = 2)))
        assertEquals(BehaviorStatus.SUCCESS, sequence.tick(BehaviorContext(tick = 3)))

        assertEquals(1, aTicks)
        assertEquals(3, bTicks)
        assertEquals(1, cTicks)
    }

    @Test
    fun `sequence restart policy re-evaluates from the first child every tick`() {
        var aTicks = 0
        var bTicks = 0
        val b = ProbeNode("b") { if (it < 3) BehaviorStatus.RUNNING else BehaviorStatus.SUCCESS }
        val sequence = Sequence(
            "root",
            children = listOf(
                ActionNode("a") { aTicks += 1; BehaviorStatus.SUCCESS },
                b,
            ),
            runningPolicy = RunningPolicy.RESTART,
        )

        assertEquals(BehaviorStatus.RUNNING, sequence.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.RUNNING, sequence.tick(BehaviorContext(tick = 2)))
        assertEquals(BehaviorStatus.SUCCESS, sequence.tick(BehaviorContext(tick = 3)))

        assertEquals(3, aTicks)
        assertEquals(3, b.ticks)
        assertEquals(2, b.resets)
    }

    @Test
    fun `selector succeeds at the first successful child`() {
        val order = mutableListOf<String>()
        val selector = Selector(
            "root",
            children = listOf(
                ActionNode("a") { order += "a"; BehaviorStatus.FAILURE },
                ActionNode("b") { order += "b"; BehaviorStatus.SUCCESS },
                ActionNode("c") { order += "c"; BehaviorStatus.SUCCESS },
            ),
        )

        assertEquals(BehaviorStatus.SUCCESS, selector.tick(BehaviorContext()))
        assertEquals(listOf("a", "b"), order)
    }

    @Test
    fun `selector fails when every child fails`() {
        val order = mutableListOf<String>()
        val selector = Selector(
            "root",
            children = listOf(
                ActionNode("a") { order += "a"; BehaviorStatus.FAILURE },
                ActionNode("b") { order += "b"; BehaviorStatus.FAILURE },
            ),
        )

        assertEquals(BehaviorStatus.FAILURE, selector.tick(BehaviorContext()))
        assertEquals(listOf("a", "b"), order)
    }

    @Test
    fun `selector resumes at a running child and skips earlier failures`() {
        var aTicks = 0
        var bTicks = 0
        var cTicks = 0
        val selector = Selector(
            "root",
            children = listOf(
                ActionNode("a") { aTicks += 1; BehaviorStatus.FAILURE },
                ActionNode("b") {
                    bTicks += 1
                    if (bTicks < 3) BehaviorStatus.RUNNING else BehaviorStatus.SUCCESS
                },
                ActionNode("c") { cTicks += 1; BehaviorStatus.SUCCESS },
            ),
        )

        assertEquals(BehaviorStatus.RUNNING, selector.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.RUNNING, selector.tick(BehaviorContext(tick = 2)))
        assertEquals(BehaviorStatus.SUCCESS, selector.tick(BehaviorContext(tick = 3)))

        assertEquals(1, aTicks)
        assertEquals(3, bTicks)
        assertEquals(0, cTicks)
    }

    @Test
    fun `selector restart policy aborts the running child and retries earlier children`() {
        var aTicks = 0
        val b = ProbeNode("b") { if (it < 3) BehaviorStatus.RUNNING else BehaviorStatus.SUCCESS }
        val selector = Selector(
            "root",
            children = listOf(
                ActionNode("a") { aTicks += 1; BehaviorStatus.FAILURE },
                b,
            ),
            runningPolicy = RunningPolicy.RESTART,
        )

        assertEquals(BehaviorStatus.RUNNING, selector.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.RUNNING, selector.tick(BehaviorContext(tick = 2)))
        assertEquals(BehaviorStatus.SUCCESS, selector.tick(BehaviorContext(tick = 3)))

        assertEquals(3, aTicks)
        assertEquals(3, b.ticks)
        assertEquals(2, b.resets)
    }
}
