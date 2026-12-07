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
 * TD-86: reservation tests — convergence fix.
 * Проверяют, что пираты не слетаются на одну цель.
 */
class ReservationTest {

    private fun ship(id: String, x: Int, y: Int, faction: String = "traders"): ShipInSpace =
        ShipInSpace(
            shipId = id,
            ship = ShipInstance(id = id, templateId = "scout", name = id),
            coordinates = Coordinates(x, y),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
            faction = faction
        )

    /**
     * Регистрирует NPC в registry. Второй параметр Triple — reservedUntil
     * (null = не зарезервирован; число = reservedBy="other-pirate", expires=число).
     */
    private fun registryWith(vararg entries: Triple<String, NpcRole, Long?>): InstanceRegistry {
        val reg = InstanceRegistry()
        for ((id, role, reservedUntil) in entries) {
            reg.add(
                PersistentInstance(
                    instanceId = id, blueprintId = "bp",
                    location = InstanceLocation.InSystem("sys", Coordinates(0, 0)),
                    state = InstanceState.ALIVE
                )
            )
            reg.updateState(
                id,
                NpcState(
                    role = role,
                    goal = NpcGoal.Idle,
                    reservedBy = if (reservedUntil != null) "other-pirate" else null,
                    reservationExpiresTick = reservedUntil
                )
            )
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
        registry: InstanceRegistry,
        tick: Long = 0
    ): NpcContext = NpcContext(
        self = NpcSelf(ship = selfShip, state = state, role = NpcRole.PIRATE),
        system = system(),
        systemState = SystemState(systemId = "sys", ships = nearby.associateBy { it.shipId }),
        nearby = nearby,
        tick = tick,
        currentGoal = state.goal,
        registry = registry,
        rng = Random(1),
        reputation = ReputationSnapshot.empty()
    )

    @Test
    fun reservedTargetIsSkipped() {
        // T1 зарезервирован чужим пиратом (expires=1000 > tick=100),
        // T2 свободен. P1 должен выбрать T2, хотя T1 ближе.
        val reg = registryWith(
            Triple("P1", NpcRole.PIRATE, null),
            Triple("T1", NpcRole.TRADER, 1000L),
            Triple("T2", NpcRole.TRADER, null)
        )
        val pirate = ship("P1", 100, 100)
        val t1 = ship("T1", 150, 150)
        val t2 = ship("T2", 160, 160)
        val c = ctx(pirate, NpcState(role = NpcRole.PIRATE), listOf(pirate, t1, t2), reg, tick = 100)

        val goal = PursueConsideration.propose(c)
        assertNotNull(goal, "pirate should still pick a target")
        assertTrue(goal is NpcGoal.Pursue)
        assertEquals("T2", (goal as NpcGoal.Pursue).shipId)
    }

    @Test
    fun expiredReservationIsIgnored() {
        // T1 зарезервирован, но expires=50 < tick=100 → протух,
        // P1 берёт T1 (ближе) как обычно.
        val reg = registryWith(
            Triple("P1", NpcRole.PIRATE, null),
            Triple("T1", NpcRole.TRADER, 50L),
            Triple("T2", NpcRole.TRADER, null)
        )
        val pirate = ship("P1", 100, 100)
        val t1 = ship("T1", 150, 150)
        val t2 = ship("T2", 160, 160)
        val c = ctx(pirate, NpcState(role = NpcRole.PIRATE), listOf(pirate, t1, t2), reg, tick = 100)

        val goal = PursueConsideration.propose(c) as NpcGoal.Pursue
        assertEquals("T1", goal.shipId)
    }

    @Test
    fun selfReservationIsNotAFilter() {
        // P1 сам зарезервировал T1 (reservedBy="P1") → фильтр не срабатывает.
        val reg = InstanceRegistry()
        reg.add(
            PersistentInstance(
                instanceId = "P1", blueprintId = "bp",
                location = InstanceLocation.InSystem("sys", Coordinates(0, 0)),
                state = InstanceState.ALIVE
            )
        )
        reg.updateState("P1", NpcState(role = NpcRole.PIRATE, goal = NpcGoal.Idle))

        reg.add(
            PersistentInstance(
                instanceId = "T1", blueprintId = "bp",
                location = InstanceLocation.InSystem("sys", Coordinates(0, 0)),
                state = InstanceState.ALIVE
            )
        )
        reg.updateState(
            "T1",
            NpcState(
                role = NpcRole.TRADER,
                goal = NpcGoal.Idle,
                reservedBy = "P1",
                reservationExpiresTick = 1000L
            )
        )

        val pirate = ship("P1", 100, 100)
        val t1 = ship("T1", 150, 150)
        val c = ctx(pirate, NpcState(role = NpcRole.PIRATE), listOf(pirate, t1), reg, tick = 100)

        val goal = PursueConsideration.propose(c) as NpcGoal.Pursue
        assertEquals("T1", goal.shipId)
    }

    @Test
    fun twoPiratesChooseDifferentTargetsAfterAcquire() {
        // Эмуляция acquire из NpcBehavior: P1 выбрал T1, записал reservation,
        // P2 после этого должен взять T2.
        val reg = registryWith(
            Triple("P1", NpcRole.PIRATE, null),
            Triple("P2", NpcRole.PIRATE, null),
            Triple("T1", NpcRole.TRADER, null),
            Triple("T2", NpcRole.TRADER, null)
        )
        val p1 = ship("P1", 100, 100)
        val p2 = ship("P2", 110, 110)
        val t1 = ship("T1", 150, 150)
        val t2 = ship("T2", 160, 160)
        val nearby = listOf(p1, p2, t1, t2)

        // P1 выбирает T1 первым
        val c1 = ctx(p1, NpcState(role = NpcRole.PIRATE), nearby, reg, tick = 100)
        val goal1 = PursueConsideration.propose(c1) as NpcGoal.Pursue
        assertEquals("T1", goal1.shipId)

        // Acquire: эмулируем то, что делает NpcBehavior при переходе Idle → Pursue(T1)
        val t1State = reg.getState("T1")!!
        reg.updateState(
            "T1",
            t1State.copy(
                reservedBy = "P1",
                reservationExpiresTick = 100L + PursueConsideration.PURSUE_TIMEOUT
            )
        )

        // P2 должен выбрать T2, а не T1
        val c2 = ctx(p2, NpcState(role = NpcRole.PIRATE), nearby, reg, tick = 100)
        val goal2 = PursueConsideration.propose(c2) as NpcGoal.Pursue
        assertEquals("T2", goal2.shipId)
    }
}
