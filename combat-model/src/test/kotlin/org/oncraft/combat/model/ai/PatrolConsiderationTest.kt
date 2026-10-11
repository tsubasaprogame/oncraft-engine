package org.oncraft.combat.model.ai

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import kotlin.random.Random

/**
 * TD-81 (этап 6.3): изолированные тесты PatrolConsideration + интеграция NpcBrain.
 */
class PatrolConsiderationTest {

    private fun ship(id: String): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "scout", name = id),
        coordinates = Coordinates(0, 0),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_PATROL
    )

    private fun ctx(goal: NpcGoal, role: NpcRole = NpcRole.PATROL): NpcContext {
        val state = NpcState(role = role, goal = goal)
        return NpcContext(
            self = NpcSelf(ship = ship("p1"), state = state, role = role),
            system = StarSystem(id = "sys", name = "Sys", width = 2000, height = 2000),
            systemState = SystemState(systemId = "sys"),
            nearby = emptyList(),
            tick = 0,
            currentGoal = goal,
            rng = Random(1)
        )
    }

    @Test
    fun `Patrol idle generates 3 to 5 waypoints`() {
        val goal = PatrolConsideration.propose(ctx(NpcGoal.Idle))
        assertTrue(goal is NpcGoal.Patrol, "Got: $goal")
        val wp = (goal as NpcGoal.Patrol).waypoints
        assertTrue(wp.size in 3..5, "waypoints must be 3..5, got ${wp.size}")
    }

    @Test
    fun `Patrol keeps existing patrol goal unchanged`() {
        val existing = NpcGoal.Patrol(listOf(Coordinates(100, 100), Coordinates(200, 200)))
        val goal = PatrolConsideration.propose(ctx(existing))
        assertEquals(existing, goal)
    }

    @Test
    fun `Patrol score is one`() {
        assertEquals(1.0f, PatrolConsideration.score(ctx(NpcGoal.Idle)))
    }

    @Test
    fun `Patrol score reacts to nearby hostile threat`() {
        val base = ctx(NpcGoal.Idle)
        val hostile = ship("pirate").copy(
            ship = ship("pirate").ship.copy(faction = "pirates"),
            coordinates = Coordinates(100, 0)
        )
        val context = base.copy(
            self = base.self.copy(ship = base.self.ship.copy(ship = base.self.ship.ship.copy(faction = "merchants"))),
            nearby = listOf(hostile),
            isHostile = { a, b -> a == "merchants" && b == "pirates" }
        )

        assertEquals(0.3f, PatrolConsideration.score(context))
    }

    @Test
    fun `NpcBrain PATROL in system chooses Patrol`() {
        NpcBrain.debugEnabled = false
        val goal = NpcBrain.decide(ctx(NpcGoal.Idle))
        assertTrue(goal is NpcGoal.Patrol, "PATROL must choose Patrol. Got: $goal")
    }
}
