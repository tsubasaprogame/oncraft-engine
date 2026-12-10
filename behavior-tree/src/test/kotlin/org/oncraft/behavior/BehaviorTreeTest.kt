package org.oncraft.behavior

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BehaviorTreeTest {

    @Test
    fun `tick owns an explicit counter and exposes the last status`() {
        val tree = BehaviorTree(ActionNode("root") { BehaviorStatus.SUCCESS })

        assertEquals(0L, tree.tickCount)
        assertNull(tree.lastStatus)

        assertEquals(BehaviorStatus.SUCCESS, tree.tick())
        assertEquals(1L, tree.tickCount)
        assertEquals(BehaviorStatus.SUCCESS, tree.lastStatus)

        tree.tick()
        assertEquals(2L, tree.tickCount)
    }

    @Test
    fun `trace records entries, last statuses and the running path`() {
        val root = Sequence("root", children = listOf(ActionNode("leaf") { BehaviorStatus.RUNNING }))
        val tree = BehaviorTree(root, tracing = true)

        assertEquals(BehaviorStatus.RUNNING, tree.tick())

        val trace = assertNotNull(tree.trace)
        assertEquals(1L, trace.lastTick())
        assertEquals(2, trace.size)
        assertEquals(BehaviorStatus.RUNNING, trace.lastStatus("root"))
        assertEquals(BehaviorStatus.RUNNING, trace.lastStatus("leaf"))
        assertEquals(listOf("root", "leaf"), trace.runningPath())
        assertEquals(
            listOf(BehaviorStatus.RUNNING, BehaviorStatus.RUNNING),
            trace.lastStatuses().values.toList(),
        )
        assertTrue(trace.toText().contains("leaf=RUNNING"))
        assertTrue(trace.toText().contains("runningPath: root > leaf"))
    }

    @Test
    fun `trace capacity is bounded but last statuses survive eviction`() {
        val root = Sequence("root", children = listOf(ActionNode("leaf") { BehaviorStatus.SUCCESS }))
        val tree = BehaviorTree(root, tracing = true, traceCapacity = 1)

        tree.tick()

        val trace = assertNotNull(tree.trace)
        assertEquals(1, trace.size)
        assertEquals(2L, trace.recorded)
        assertEquals(BehaviorStatus.SUCCESS, trace.lastStatus("leaf"))
        assertEquals(BehaviorStatus.SUCCESS, trace.lastStatus("root"))
    }

    @Test
    fun `tracing disabled means no diagnostic state`() {
        val tree = BehaviorTree(ActionNode("root") { BehaviorStatus.SUCCESS })
        assertNull(tree.trace)
        tree.tick()
        assertTrue(tree.toText().contains("trace: disabled"))
    }

    @Test
    fun `reset clears node runtime, tick counter and trace but not the blackboard`() {
        val probe = ProbeNode("leaf") { BehaviorStatus.RUNNING }
        val tree = BehaviorTree(Sequence("root", children = listOf(probe)), tracing = true)
        val hp = BlackboardKey.of<Int>()
        tree.blackboard.set(hp, 7)

        assertEquals(BehaviorStatus.RUNNING, tree.tick())
        assertNotNull(tree.trace?.lastStatus("root"))

        tree.reset()

        assertEquals(0L, tree.tickCount)
        assertNull(tree.lastStatus)
        assertEquals(1, probe.resets)
        assertTrue(assertNotNull(tree.trace).lastStatuses().isEmpty())
        assertEquals(7, tree.blackboard.get(hp))

        assertEquals(BehaviorStatus.RUNNING, tree.tick())
        assertEquals(2, probe.ticks)
    }

    @Test
    fun `reset propagates through nested decorators`() {
        val probe = ProbeNode("leaf") { BehaviorStatus.RUNNING }
        val tree = BehaviorTree(
            Selector(
                "root",
                children = listOf(
                    Inverter("invert", child = AlwaysSucceed("always", child = probe)),
                ),
            ),
            tracing = true,
        )

        assertEquals(BehaviorStatus.RUNNING, tree.tick())
        tree.reset()

        assertEquals(1, probe.resets)
        assertTrue(assertNotNull(tree.trace).entries().isEmpty())
    }

    @Test
    fun `two trees with separate blackboards are independent`() {
        val visible = BlackboardKey.of<Boolean>()
        val count = BlackboardKey.of<Int>()

        fun makeTree(): BehaviorTree = BehaviorTree(
            Selector(
                "root",
                children = listOf(
                    ConditionNode("visible") { it.get(visible) == true },
                    ActionNode("count") { context ->
                        context.set(count, (context.get(count) ?: 0) + 1)
                        BehaviorStatus.SUCCESS
                    },
                ),
            ),
        )

        val seen = makeTree().apply { blackboard.set(visible, true) }
        val unseen = makeTree().apply { blackboard.set(visible, false) }

        assertEquals(BehaviorStatus.SUCCESS, seen.tick())
        assertEquals(BehaviorStatus.SUCCESS, unseen.tick())

        assertNull(seen.blackboard.get(count))
        assertEquals(1, unseen.blackboard.get(count))
    }

    @Test
    fun `a tree instance can be reused between agents after reset`() {
        val visible = BlackboardKey.of<Boolean>()
        val count = BlackboardKey.of<Int>()
        val tree = BehaviorTree(
            Selector(
                "root",
                children = listOf(
                    ConditionNode("visible") { it.get(visible) == true },
                    ActionNode("count") { context ->
                        context.set(count, (context.get(count) ?: 0) + 1)
                        BehaviorStatus.SUCCESS
                    },
                ),
            ),
            tracing = true,
        )

        tree.blackboard.set(visible, true)
        tree.tick()

        tree.reset()
        tree.blackboard.clear()
        tree.blackboard.set(visible, false)
        tree.tick()

        assertEquals(1, tree.blackboard.get(count))
        assertEquals(1L, tree.tickCount)
    }

    @Test
    fun `identical trees ticked identically produce identical diagnostics`() {
        fun build(): BehaviorTree {
            val count = BlackboardKey.of<Int>()
            return BehaviorTree(
                Sequence(
                    "root",
                    children = listOf(
                        ConditionNode("check") { (it.get(count) ?: 0) < 3 },
                        Cooldown(
                            "throttle",
                            child = ActionNode("step") { context ->
                                context.set(count, (context.get(count) ?: 0) + 1)
                                BehaviorStatus.RUNNING
                            },
                            ticks = 2,
                        ),
                    ),
                ),
                tracing = true,
            )
        }

        val first = build()
        val second = build()
        repeat(5) {
            assertEquals(first.tick(), second.tick())
        }

        assertEquals(first.toText(), second.toText())
        assertFalse(first.trace!!.entries().isEmpty())
    }
}
