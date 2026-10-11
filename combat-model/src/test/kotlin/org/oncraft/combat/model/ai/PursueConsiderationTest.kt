package org.oncraft.combat.model.ai

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.*
import kotlin.random.Random

/**
 * TD-81 (этап 6.4): изолированные тесты PursueConsideration + интеграция NpcBrain.
 */
class PursueConsiderationTest {

    private fun ship(
        id: String, x: Int, y: Int, controller: ControllerType, faction: String
    ): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "scout", name = id),
        coordinates = Coordinates(x, y),
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = controller,
        faction = faction
    )

    private fun registryWith(vararg entries: Triple<String, NpcRole, Float>): InstanceRegistry {
        val reg = InstanceRegistry()
        for ((id, role, raid) in entries) {
            reg.add(
                PersistentInstance(
                    instanceId = id, blueprintId = "bp",
                    location = InstanceLocation.InSystem("sys", Coordinates(0, 0)),
                    state = InstanceState.ALIVE
                )
            )
            reg.updateState(id, NpcState(role = role, goal = NpcGoal.Idle, raidTendency = raid))
        }
        return reg
    }

    private fun system(): StarSystem = StarSystem(
        id = "sys", name = "Sys", width = 2000, height = 2000,
        stations = listOf(StationLocation(stationId = "station-1", coordinates = Coordinates(1000, 1000)))
    )

    private fun ctx(
        selfShip: ShipInSpace,
        state: NpcState,
        nearby: List<ShipInSpace>,
        registry: InstanceRegistry? = null,
        tick: Long = 0,
        reputation: ReputationSnapshot = ReputationSnapshot.empty()
    ): NpcContext = NpcContext(
        self = NpcSelf(ship = selfShip, state = state, role = NpcRole.PIRATE),
        system = system(),
        systemState = SystemState(systemId = "sys", ships = nearby.associateBy { it.shipId }),
        nearby = nearby,
        tick = tick,
        currentGoal = state.goal,
        registry = registry,
        rng = Random(1),
        reputation = reputation
    )

    // ---- score ----

    @Test
    fun `Pursue scores zero for peaceful pirate`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 0.2f)
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 0.2f), Triple("t1", NpcRole.TRADER, 0f)
        ))
        assertEquals(0f, PursueConsideration.score(c))
    }

    @Test
    fun `Pursue scores one when lone trader in scan radius`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 1.0f)
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ))
        assertEquals(1.0f, PursueConsideration.score(c))
    }

    @Test
    fun `Pursue scores zero when trader is escorted`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val escort = ship("patrol-1", 210, 100, ControllerType.AI_PATROL, "federation")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 1.0f)
        val c = ctx(pirate, state, listOf(pirate, trader, escort), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f),
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("patrol-1", NpcRole.PATROL, 0f)
        ))
        assertEquals(0f, PursueConsideration.score(c))
    }

    // ---- TD-80/3c: reputation gate ----

    @Test
    fun `Pursue score 0 for friendly opinion above threshold`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 1.0f)
        val rep = ReputationSnapshot(
            actorId = "p1",
            factionReputation = mapOf("merchants" to 30)
        )
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ), reputation = rep)
        assertEquals(0f, PursueConsideration.score(c))
    }

    @Test
    fun `Pursue score unchanged for neutral opinion (= 0)`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 1.0f)
        val rep = ReputationSnapshot(
            actorId = "p1",
            factionReputation = mapOf("merchants" to 0)
        )
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ), reputation = rep)
        assertEquals(1.0f, PursueConsideration.score(c))
    }

    @Test
    fun `Pursue score unchanged for hostile opinion below threshold`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 1.0f)
        val rep = ReputationSnapshot(
            actorId = "p1",
            factionReputation = mapOf("merchants" to -50)
        )
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ), reputation = rep)
        assertEquals(1.0f, PursueConsideration.score(c))
    }

    // ---- TD-80/3d: raidTendency fallback ----

    @Test
    fun `raidTendency used when no reputation data`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 1.0f)
        // reputation = empty (default) → fallback на raidTendency
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ))
        assertEquals(1.0f, PursueConsideration.score(c))
    }

    @Test
    fun `raidTendency ignored when reputation exists`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 0.2f)
        // reputation есть → raidTendency не учитывается
        val rep = ReputationSnapshot(
            actorId = "p1",
            factionReputation = mapOf("merchants" to -50)
        )
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 0.2f), Triple("t1", NpcRole.TRADER, 0f)
        ), reputation = rep)
        assertEquals(1.0f, PursueConsideration.score(c))
    }

    // ---- propose ----

    @Test
    fun `Pursue proposes Pursue on lone trader`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 1.0f)
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ))
        val goal = PursueConsideration.propose(c)
        assertTrue(goal is NpcGoal.Pursue, "Got: $goal")
        assertEquals("t1", (goal as NpcGoal.Pursue).shipId)
    }

    @Test
    fun `Pursue catch produces WaitAt`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 130, 100, ControllerType.AI_TRADER, "merchants") // dist 30 < 50
        val state = NpcState(
            role = NpcRole.PIRATE,
            goal = NpcGoal.Pursue("t1", untilTick = 100_000L),
            raidTendency = 1.0f
        )
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ))
        val goal = PursueConsideration.propose(c)
        assertTrue(goal is NpcGoal.WaitAt, "Catch → WaitAt. Got: $goal")
    }

    @Test
    fun `Pursue gives up when target gone`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val state = NpcState(
            role = NpcRole.PIRATE,
            goal = NpcGoal.Pursue("t1", untilTick = 100_000L),
            raidTendency = 1.0f
        )
        // Цель исчезла (нет t1 в nearby).
        val c = ctx(pirate, state, listOf(pirate), registryWith(Triple("p1", NpcRole.PIRATE, 1.0f)))
        val goal = PursueConsideration.propose(c)
        assertTrue(goal !is NpcGoal.Pursue, "Gone target → not Pursue. Got: $goal")
    }

    // ---- TD-81 fix: cooldown после catch ----

    @Test
    fun `Pursue scores zero during WaitAt cooldown`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 130, 100, ControllerType.AI_TRADER, "merchants") // рядом
        // Пират в cooldown (WaitAt до tick=100), tick=0 < 100 → score = 0.
        val state = NpcState(
            role = NpcRole.PIRATE,
            goal = NpcGoal.WaitAt("__pirate_wait__", untilTick = 100L),
            raidTendency = 1.0f
        )
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ), tick = 0)
        assertEquals(0f, PursueConsideration.score(c), "During cooldown score must be 0")
    }

    @Test
    fun `Pursue catch sets WaitAt with CATCH_COOLDOWN`() {
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 130, 100, ControllerType.AI_TRADER, "merchants") // dist 30 < 50
        val state = NpcState(
            role = NpcRole.PIRATE,
            goal = NpcGoal.Pursue("t1", untilTick = 100_000L),
            raidTendency = 1.0f
        )
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ), tick = 0)
        val goal = PursueConsideration.propose(c)
        assertTrue(goal is NpcGoal.WaitAt, "Catch → WaitAt. Got: $goal")
        assertEquals(PursueConsideration.CATCH_COOLDOWN, (goal as NpcGoal.WaitAt).untilTick)
    }

    // ---- NpcBrain integration ----

    @Test
    fun `NpcBrain PIRATE hunter near lone trader chooses Pursue`() {
        NpcBrain.debugEnabled = false
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 1.0f)
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f), Triple("t1", NpcRole.TRADER, 0f)
        ))
        val goal = NpcBrain.decide(c)
        assertTrue(goal is NpcGoal.Pursue, "Hunter must pursue. Got: $goal")
    }

    @Test
    fun `NpcBrain peaceful PIRATE does not pursue`() {
        NpcBrain.debugEnabled = false
        val pirate = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val trader = ship("t1", 200, 100, ControllerType.AI_TRADER, "merchants")
        val state = NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle, raidTendency = 0.1f)
        val c = ctx(pirate, state, listOf(pirate, trader), registryWith(
            Triple("p1", NpcRole.PIRATE, 0.1f), Triple("t1", NpcRole.TRADER, 0f)
        ))
        val goal = NpcBrain.decide(c)
        assertTrue(goal !is NpcGoal.Pursue, "Peaceful pirate must not pursue. Got: $goal")
    }
}
