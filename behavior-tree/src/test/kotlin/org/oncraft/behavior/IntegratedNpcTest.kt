package org.oncraft.behavior

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IntegratedNpcTest {

    @Test
    fun `small npc tree reads blackboard state and resumes a running action over several ticks`() {
        val enemyVisible = BlackboardKey.of<Boolean>()
        val ammo = BlackboardKey.named<Int>("ammo")
        val aimTicks = BlackboardKey.named<Int>("aim")
        val shots = BlackboardKey.named<Int>("shots")
        val melee = BlackboardKey.named<Int>("melee")
        val patrol = BlackboardKey.named<Int>("patrol")

        val aim = ActionNode("npc.aim") { context ->
            val ticks = context.get(aimTicks) ?: 0
            if (ticks < 1) {
                context.set(aimTicks, ticks + 1)
                BehaviorStatus.RUNNING
            } else {
                context.set(aimTicks, 0)
                BehaviorStatus.SUCCESS
            }
        }

        val fire = ActionNode("npc.fire") { context ->
            context.set(ammo, context.require(ammo) - 1)
            context.set(shots, (context.get(shots) ?: 0) + 1)
            BehaviorStatus.SUCCESS
        }

        val ranged = Sequence(
            "npc.ranged",
            children = listOf(
                ConditionNode("npc.hasAmmo") { (it.get(ammo) ?: 0) > 0 },
                aim,
                fire,
            ),
        )

        val weapon = Selector(
            "npc.weapon",
            children = listOf(
                ranged,
                ActionNode("npc.melee") { context ->
                    context.set(melee, (context.get(melee) ?: 0) + 1)
                    BehaviorStatus.SUCCESS
                },
            ),
        )

        val attack = Sequence(
            "npc.attack",
            children = listOf(
                ConditionNode("npc.enemyVisible") { it.get(enemyVisible) == true },
                weapon,
            ),
        )

        val root = Selector(
            "npc.root",
            children = listOf(
                attack,
                ActionNode("npc.patrol") { context ->
                    context.set(patrol, (context.get(patrol) ?: 0) + 1)
                    BehaviorStatus.SUCCESS
                },
            ),
        )

        val tree = BehaviorTree(root, tracing = true)

        assertEquals(BehaviorStatus.SUCCESS, tree.tick())
        assertEquals(1, tree.blackboard.get(patrol))

        tree.blackboard.set(enemyVisible, true)
        tree.blackboard.set(ammo, 1)

        val second = tree.tick()
        assertEquals(BehaviorStatus.RUNNING, second)
        assertEquals(
            listOf("npc.root", "npc.attack", "npc.weapon", "npc.ranged", "npc.aim"),
            tree.trace!!.runningPath(),
        )

        assertEquals(BehaviorStatus.SUCCESS, tree.tick())
        assertNull(tree.trace!!.runningPath())
        assertEquals(1, tree.blackboard.get(shots))
        assertEquals(0, tree.blackboard.get(ammo))
        assertEquals(0, tree.blackboard.get(aimTicks))

        assertEquals(BehaviorStatus.SUCCESS, tree.tick())
        assertEquals(1, tree.blackboard.get(melee))
        assertEquals(1, tree.blackboard.get(shots))

        tree.blackboard.set(enemyVisible, false)
        assertEquals(BehaviorStatus.SUCCESS, tree.tick())
        assertEquals(2, tree.blackboard.get(patrol))

        assertEquals(5L, tree.tickCount)
    }
}
