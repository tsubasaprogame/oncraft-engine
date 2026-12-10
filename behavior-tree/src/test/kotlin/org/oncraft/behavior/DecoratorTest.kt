package org.oncraft.behavior

import kotlin.test.Test
import kotlin.test.assertEquals

class DecoratorTest {

    @Test
    fun `inverter swaps success and failure and passes running`() {
        var status = BehaviorStatus.SUCCESS
        val inverter = Inverter("inv", child = ActionNode("child") { status })

        assertEquals(BehaviorStatus.FAILURE, inverter.tick(BehaviorContext()))
        status = BehaviorStatus.FAILURE
        assertEquals(BehaviorStatus.SUCCESS, inverter.tick(BehaviorContext()))
        status = BehaviorStatus.RUNNING
        assertEquals(BehaviorStatus.RUNNING, inverter.tick(BehaviorContext()))
    }

    @Test
    fun `always succeed and always fail pass running through`() {
        var status = BehaviorStatus.FAILURE
        val succeed = AlwaysSucceed("succeed", child = ActionNode("child") { status })
        val fail = AlwaysFail("fail", child = ActionNode("child") { status })

        assertEquals(BehaviorStatus.SUCCESS, succeed.tick(BehaviorContext()))
        assertEquals(BehaviorStatus.FAILURE, fail.tick(BehaviorContext()))

        status = BehaviorStatus.RUNNING
        assertEquals(BehaviorStatus.RUNNING, succeed.tick(BehaviorContext()))
        assertEquals(BehaviorStatus.RUNNING, fail.tick(BehaviorContext()))
    }

    @Test
    fun `repeat runs the child a bounded number of times`() {
        var ticks = 0
        val repeat = Repeat("repeat", child = ActionNode("child") { ticks += 1; BehaviorStatus.SUCCESS }, count = 3)

        assertEquals(BehaviorStatus.SUCCESS, repeat.tick(BehaviorContext()))
        assertEquals(3, ticks)
    }

    @Test
    fun `repeat fails immediately when the child fails`() {
        var ticks = 0
        val repeat = Repeat("repeat", child = ActionNode("child") { ticks += 1; BehaviorStatus.FAILURE }, count = 3)

        assertEquals(BehaviorStatus.FAILURE, repeat.tick(BehaviorContext()))
        assertEquals(1, ticks)
    }

    @Test
    fun `repeat resumes a running child and keeps progress`() {
        val child = ProbeNode("child") { if (it < 3) BehaviorStatus.RUNNING else BehaviorStatus.SUCCESS }
        val repeat = Repeat("repeat", child = child, count = 3)

        assertEquals(BehaviorStatus.RUNNING, repeat.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.RUNNING, repeat.tick(BehaviorContext(tick = 2)))
        assertEquals(BehaviorStatus.SUCCESS, repeat.tick(BehaviorContext(tick = 3)))
        assertEquals(5, child.ticks)
    }

    @Test
    fun `retry retries failed attempts up to the bound`() {
        var ticks = 0
        val retry = Retry(
            "retry",
            child = ActionNode("child") {
                ticks += 1
                if (ticks < 3) BehaviorStatus.FAILURE else BehaviorStatus.SUCCESS
            },
            maxAttempts = 3,
        )

        assertEquals(BehaviorStatus.SUCCESS, retry.tick(BehaviorContext()))
        assertEquals(3, ticks)
    }

    @Test
    fun `retry fails after exhausting attempts`() {
        var ticks = 0
        val retry = Retry(
            "retry",
            child = ActionNode("child") { ticks += 1; BehaviorStatus.FAILURE },
            maxAttempts = 3,
        )

        assertEquals(BehaviorStatus.FAILURE, retry.tick(BehaviorContext()))
        assertEquals(3, ticks)
    }

    @Test
    fun `retry keeps attempts when the child is running`() {
        val child = ProbeNode("child") {
            when (it) {
                1 -> BehaviorStatus.RUNNING
                2 -> BehaviorStatus.FAILURE
                else -> BehaviorStatus.SUCCESS
            }
        }
        val retry = Retry("retry", child = child, maxAttempts = 3)

        assertEquals(BehaviorStatus.RUNNING, retry.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.SUCCESS, retry.tick(BehaviorContext(tick = 2)))
        assertEquals(3, child.ticks)
    }

    @Test
    fun `cooldown allows the child once per explicit tick window`() {
        var childTicks = 0
        val cooldown = Cooldown(
            "cooldown",
            child = ActionNode("child") { childTicks += 1; BehaviorStatus.SUCCESS },
            ticks = 2,
        )

        assertEquals(BehaviorStatus.SUCCESS, cooldown.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.FAILURE, cooldown.tick(BehaviorContext(tick = 2)))
        assertEquals(BehaviorStatus.SUCCESS, cooldown.tick(BehaviorContext(tick = 3)))
        assertEquals(BehaviorStatus.FAILURE, cooldown.tick(BehaviorContext(tick = 4)))
        assertEquals(BehaviorStatus.SUCCESS, cooldown.tick(BehaviorContext(tick = 5)))

        assertEquals(3, childTicks)
    }

    @Test
    fun `zero cooldown never blocks`() {
        var childTicks = 0
        val cooldown = Cooldown(
            "cooldown",
            child = ActionNode("child") { childTicks += 1; BehaviorStatus.SUCCESS },
            ticks = 0,
        )

        assertEquals(BehaviorStatus.SUCCESS, cooldown.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.SUCCESS, cooldown.tick(BehaviorContext(tick = 2)))
        assertEquals(2, childTicks)
    }

    @Test
    fun `cooldown never blocks a running child`() {
        val child = ProbeNode("child") { if (it < 3) BehaviorStatus.RUNNING else BehaviorStatus.SUCCESS }
        val cooldown = Cooldown("cooldown", child = child, ticks = 2)

        assertEquals(BehaviorStatus.RUNNING, cooldown.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.RUNNING, cooldown.tick(BehaviorContext(tick = 2)))
        assertEquals(BehaviorStatus.SUCCESS, cooldown.tick(BehaviorContext(tick = 3)))
        assertEquals(BehaviorStatus.FAILURE, cooldown.tick(BehaviorContext(tick = 4)))
        assertEquals(BehaviorStatus.SUCCESS, cooldown.tick(BehaviorContext(tick = 5)))
    }

    @Test
    fun `guard blocks the child when the predicate is false`() {
        var allow = false
        var childTicks = 0
        val guard = Guard(
            "guard",
            child = ActionNode("child") { childTicks += 1; BehaviorStatus.SUCCESS },
            predicate = { allow },
        )

        assertEquals(BehaviorStatus.FAILURE, guard.tick(BehaviorContext()))
        assertEquals(0, childTicks)

        allow = true
        assertEquals(BehaviorStatus.SUCCESS, guard.tick(BehaviorContext()))
        assertEquals(1, childTicks)
    }

    @Test
    fun `guard aborts a running child when the predicate turns false`() {
        var allow = true
        val child = ProbeNode("child") { BehaviorStatus.RUNNING }
        val guard = Guard("guard", child = child, predicate = { allow })

        assertEquals(BehaviorStatus.RUNNING, guard.tick(BehaviorContext(tick = 1)))
        allow = false
        assertEquals(BehaviorStatus.FAILURE, guard.tick(BehaviorContext(tick = 2)))
        assertEquals(1, child.resets)
    }

    @Test
    fun `timeout fails and resets a child that runs too long`() {
        val child = ProbeNode("child") { BehaviorStatus.RUNNING }
        val timeout = Timeout("timeout", child = child, ticks = 3)

        assertEquals(BehaviorStatus.RUNNING, timeout.tick(BehaviorContext(tick = 1)))
        assertEquals(BehaviorStatus.RUNNING, timeout.tick(BehaviorContext(tick = 2)))
        assertEquals(BehaviorStatus.RUNNING, timeout.tick(BehaviorContext(tick = 3)))
        assertEquals(BehaviorStatus.FAILURE, timeout.tick(BehaviorContext(tick = 4)))

        assertEquals(3, child.ticks)
        assertEquals(1, child.resets)
    }

    @Test
    fun `timeout passes an early completion through`() {
        val timeout = Timeout(
            "timeout",
            child = ActionNode("child") { BehaviorStatus.SUCCESS },
            ticks = 3,
        )

        assertEquals(BehaviorStatus.SUCCESS, timeout.tick(BehaviorContext(tick = 1)))
    }
}
