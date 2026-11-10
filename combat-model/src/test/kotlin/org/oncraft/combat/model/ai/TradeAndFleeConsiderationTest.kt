package org.oncraft.combat.model.ai

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.*
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.*
import kotlin.random.Random

/**
 * TD-81 (этап 6.2): изолированные тесты TradeConsideration / FleeConsideration
 * и интеграция NpcBrain (TRADER рядом с пиратом → Flee побеждает).
 */
class TradeAndFleeConsiderationTest {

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

    private fun systemWithStation(): StarSystem = StarSystem(
        id = "sys", name = "Sys", width = 2000, height = 2000,
        stations = listOf(StationLocation(stationId = "station-1", coordinates = Coordinates(1000, 1000)))
    )

    private fun ctx(
        selfShip: ShipInSpace,
        role: NpcRole,
        goal: NpcGoal = NpcGoal.Idle,
        nearby: List<ShipInSpace> = emptyList(),
        registry: InstanceRegistry? = null,
        fleeing: Boolean = false,
        system: StarSystem = systemWithStation(),
        reputation: ReputationSnapshot = ReputationSnapshot.empty()
    ): NpcContext {
        val state = NpcState(role = role, goal = goal, isFleeing = fleeing)
        return NpcContext(
            self = NpcSelf(ship = selfShip, state = state, role = role),
            system = system,
            systemState = SystemState(systemId = "sys"),
            nearby = nearby,
            tick = 0,
            currentGoal = goal,
            registry = registry,
            isHostile = org.oncraft.combat.model.TestFactions.isHostile,
            rng = Random(1),
            reputation = reputation
        )
    }

    // ---- TradeConsideration ----

    @Test
    fun `Trade idle proposes TravelTo to a hangar object with initialDistance`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val c = ctx(trader, NpcRole.TRADER, goal = NpcGoal.Idle)
        val goal = TradeConsideration.propose(c)
        assertTrue(goal is NpcGoal.TravelTo, "Got: $goal")
        goal as NpcGoal.TravelTo
        assertEquals("station-1", goal.objectId)
        assertNotNull(goal.initialDistance)
    }

    @Test
    fun `Trade TravelTo near target switches to DockAt`() {
        val trader = ship("t1", 980, 1000, ControllerType.AI_TRADER, "merchants")
        val goal = NpcGoal.TravelTo("station-1", initialDistance = 900.0)
        val c = ctx(trader, NpcRole.TRADER, goal = goal)
        val next = TradeConsideration.propose(c)
        assertTrue(next is NpcGoal.DockAt, "Got: $next")
    }

    @Test
    fun `Trade keeps DockAt until the domain completes landing`() {
        val trader = ship("t1", 980, 1000, ControllerType.AI_TRADER, "merchants")
        val goal = NpcGoal.DockAt("station-1", DockReason.TRADE)
        val c = ctx(trader, NpcRole.TRADER, goal = goal)

        val next = TradeConsideration.propose(c)

        assertEquals(goal, next)
    }

    @Test
    fun `Trade score is zero while fleeing`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        assertEquals(0f, TradeConsideration.score(ctx(trader, NpcRole.TRADER, fleeing = true)))
        assertTrue(TradeConsideration.score(ctx(trader, NpcRole.TRADER, fleeing = false)) > 0f)
    }

    @Test
    fun `Trade CIVILIAN targets planets plus moons not only hangars`() {
        val planet = Planet(
            id = "p1", name = "p1", type = PlanetType.ROCKY,
            coordinates = Coordinates(300, 300), radius = 50, orbit = null,
            facilities = emptyList(),
            moons = listOf(Moon(id = "m1", name = "m1", radius = 10, orbit = null))
        )
        val sys = StarSystem(id = "sys", name = "Sys", width = 2000, height = 2000, planets = listOf(planet))
        val civ = ship("c1", 100, 100, ControllerType.AI_CIVILIAN, "neutral")
        val goal = TradeConsideration.propose(ctx(civ, NpcRole.CIVILIAN, system = sys))
        assertTrue(goal is NpcGoal.TravelTo, "Got: $goal")
        assertTrue((goal as NpcGoal.TravelTo).objectId in listOf("p1", "m1"))
    }

    // ---- FleeConsideration ----

    @Test
    fun `Flee scores zero when no hostile pirate`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val c = ctx(trader, NpcRole.TRADER, nearby = emptyList())
        assertEquals(0f, FleeConsideration.score(c))
        assertNull(FleeConsideration.propose(c))
    }

    @Test
    fun `Flee scores high with hostile aggressive pirate in radius and proposes FleeFrom`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f)
        )
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg)
        assertTrue(FleeConsideration.score(c) > 0f)
        assertTrue(FleeConsideration.propose(c) is NpcGoal.FleeFrom)
    }

    @Test
    fun `reputation debug does not change flee score and emits through sink`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(Triple("t1", NpcRole.TRADER, 0f), Triple("p1", NpcRole.PIRATE, 1f))
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg)
        val previous = System.getProperty("oncraft.debug.reputation")
        val lines = mutableListOf<String>()
        try {
            System.setProperty("oncraft.debug.reputation", "false")
            val withoutDebug = FleeConsideration.score(c)
            ReputationDebugLog.sink = lines::add
            System.setProperty("oncraft.debug.reputation", "true")
            val withDebug = FleeConsideration.score(c)
            assertEquals(withoutDebug, withDebug)
            assertTrue(lines.single().contains("would_flee=true"))
        } finally {
            ReputationDebugLog.sink = null
            if (previous == null) System.clearProperty("oncraft.debug.reputation") else System.setProperty("oncraft.debug.reputation", previous)
        }
    }

    @Test
    fun `Flee scores 0_9 from hostile pirate (no raidTendency)`() {
        // TD-80/3e: raidTendency удалён — trader flees from any hostile pirate (score = 0.9).
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 0.1f)
        )
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg)
        assertEquals(0.9f, FleeConsideration.score(c))
    }

    @Test
    fun `Flee near hangar proposes DockAt not FleeFrom`() {
        val trader = ship("t1", 980, 1000, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 1050, 1000, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f)
        )
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg)
        val goal = FleeConsideration.propose(c)
        assertTrue(goal is NpcGoal.DockAt, "Near hangar, flee must DockAt. Got: $goal")
    }

    @Test
    fun `Flee switches to DockAt when autopilot arrived close to hangar`() {
        // TD-81 fix (Баг 1): target==null И близко к ангару → считаем прибывшим → DockAt.
        // TD-85: LANDING_ZONE_RADIUS = 50. Торговец в 40 units от станции → DockAt.
        val trader = ship("t1", 960, 1000, ControllerType.AI_TRADER, "merchants")
            .copy(targetCoordinates = null)
        val pirate = ship("p1", 850, 1000, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f)
        )
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg)
        val goal = FleeConsideration.propose(c)
        assertTrue(goal is NpcGoal.DockAt, "Arrived near hangar (target null, dist 40) → DockAt. Got: $goal")
    }

    @Test
    fun `Flee stays FleeFrom when target null but far from hangar (fresh spawn)`() {
        // Свежий корабль: target==null, но далеко от ангара → НЕ прибыл.
        val trader = ship("t1", 0, 0, ControllerType.AI_TRADER, "merchants")
            .copy(targetCoordinates = null)
        val pirate = ship("p1", 100, 0, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f)
        )
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg)
        val goal = FleeConsideration.propose(c)
        assertTrue(goal is NpcGoal.FleeFrom, "Fresh spawn far away must keep fleeing. Got: $goal")
    }

    @Test
    fun `Trade triggers DockAt inside landing zone not at exact position`() {
        // TD-81 (Landing Zone): dist < 50 → DockAt, хотя до точных координат далеко.
        // TD-85: LANDING_ZONE_RADIUS = 50.
        val trader = ship("t1", 960, 1000, ControllerType.AI_TRADER, "merchants") // 40 от станции (1000,1000)
        val goal = NpcGoal.TravelTo("station-1", initialDistance = 900.0)
        val c = ctx(trader, NpcRole.TRADER, goal = goal)
        val next = TradeConsideration.propose(c)
        assertTrue(next is NpcGoal.DockAt, "Inside zone (40 < 50) → DockAt. Got: $next")
    }

    @Test
    fun `Trade does not dock outside landing zone`() {
        // dist = 300 > 150 → продолжаем TravelTo.
        val trader = ship("t1", 700, 1000, ControllerType.AI_TRADER, "merchants")
        val goal = NpcGoal.TravelTo("station-1", initialDistance = 900.0)
        val c = ctx(trader, NpcRole.TRADER, goal = goal)
        val next = TradeConsideration.propose(c)
        assertTrue(next is NpcGoal.TravelTo, "Outside zone (300 > 150) → keep TravelTo. Got: $next")
    }

    // ---- Flee к jump point без transit-перехода ----

    @Test
    fun `TRADER fleeing near jump point uses JumpTo`() {
        // Jump point рядом (ближе JUMP_PREFER_RADIUS=800) → побег через JumpTo.
        val sys = StarSystem(
            id = "sys", name = "Sys", width = 2000, height = 2000,
            stations = listOf(StationLocation(stationId = "station-1", coordinates = Coordinates(1000, 1000))),
            jumpPoints = listOf(JumpPoint(id = "jp1", targetSystemId = "other", coordinates = Coordinates(150, 150)))
        )
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f)
        )
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg, system = sys)
        val goal = FleeConsideration.propose(c)
        assertTrue(goal is NpcGoal.JumpTo, "Near jump point → JumpTo. Got: $goal")
        assertEquals("other", (goal as NpcGoal.JumpTo).targetSystemId)
    }

    @Test
    fun `TRADER fleeing far from jump point does not use JumpTo`() {
        // Jump point дальше 800 → не приоритет.
        val sys = StarSystem(
            id = "sys", name = "Sys", width = 4000, height = 4000,
            stations = listOf(StationLocation(stationId = "station-1", coordinates = Coordinates(1000, 1000))),
            jumpPoints = listOf(JumpPoint(id = "jp1", targetSystemId = "other", coordinates = Coordinates(3900, 3900)))
        )
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f)
        )
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg, system = sys)
        val goal = FleeConsideration.propose(c)
        assertTrue(goal !is NpcGoal.JumpTo, "Far jump point → not JumpTo. Got: $goal")
    }

    // ---- Фикс 2: flee без лун ----

    @Test
    fun `Flee chooses station as target`() {
        // Станция есть → она цель побега (отдельно от jump point).
        val sys = StarSystem(
            id = "sys", name = "Sys", width = 2000, height = 2000,
            stations = listOf(StationLocation(stationId = "station-1", coordinates = Coordinates(1000, 1000)))
        )
        val trader = ship("t1", 960, 1000, ControllerType.AI_TRADER, "merchants").copy(targetCoordinates = null)
        val pirate = ship("p1", 850, 1000, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(Triple("t1", NpcRole.TRADER, 0f), Triple("p1", NpcRole.PIRATE, 1.0f))
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg, system = sys)
        val goal = FleeConsideration.propose(c)
        assertTrue(goal is NpcGoal.DockAt, "Station near (dist 40 < 50) → DockAt. Got: $goal")
        assertEquals("station-1", (goal as NpcGoal.DockAt).stationId)
    }

    @Test
    fun `Flee ignores fast moon as hangar target`() {
        // Луна с малым periodTicks (< 2000) — НЕ цель. Станции/медленных планет нет → FleeFrom.
        val fastMoon = Moon(
            id = "fast-moon", name = "fast-moon", radius = 10,
            orbit = Orbit(centerX = 1000.0, centerY = 1000.0, radius = 100.0, periodTicks = 500L),
            facilities = listOf(Facility(id = "sp", name = "sp", type = FacilityType.SPACEPORT))
        )
        val planet = Planet(
            id = "p-host", name = "p-host", type = PlanetType.GAS_GIANT,
            coordinates = Coordinates(1000, 1000), radius = 100,
            orbit = null, facilities = emptyList(), moons = listOf(fastMoon)
        )
        val sys = StarSystem(id = "sys", name = "Sys", width = 2000, height = 2000, planets = listOf(planet))
        val trader = ship("t1", 900, 1000, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 850, 1000, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(Triple("t1", NpcRole.TRADER, 0f), Triple("p1", NpcRole.PIRATE, 1.0f))
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg, system = sys)
        val goal = FleeConsideration.propose(c)
        assertTrue(goal is NpcGoal.FleeFrom, "Only fast moon available → must flee, not dock. Got: $goal")
    }

    @Test
    fun `Flee uses slow planet as hangar target`() {
        // Планета periodTicks > 2000 → допустимая цель.
        // TD-85: LANDING_ZONE_RADIUS = 50.
        val planet = Planet(
            id = "slow-planet", name = "slow-planet", type = PlanetType.ROCKY,
            coordinates = Coordinates(1000, 1000), radius = 50,
            orbit = Orbit(centerX = 1000.0, centerY = 1000.0, radius = 10.0, periodTicks = 5000L),
            facilities = listOf(Facility(id = "sp", name = "sp", type = FacilityType.SPACEPORT)),
            moons = emptyList()
        )
        val sys = StarSystem(id = "sys", name = "Sys", width = 2000, height = 2000, planets = listOf(planet))
        // Trader в 30 units от планеты — точно в зоне посадки.
        val trader = ship("t1", 970, 1000, ControllerType.AI_TRADER, "merchants").copy(targetCoordinates = null)
        val pirate = ship("p1", 850, 1000, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(Triple("t1", NpcRole.TRADER, 0f), Triple("p1", NpcRole.PIRATE, 1.0f))
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg, system = sys)
        val goal = FleeConsideration.propose(c)
        // Планета с SPACEPORT → hangarObjectIds включает slow-planet → DockAt.
        assertTrue(goal is NpcGoal.DockAt, "Slow planet → DockAt. Got: $goal")
        assertEquals("slow-planet", (goal as NpcGoal.DockAt).stationId)
    }

    @Test
    fun `Flee falls back to FleeFrom when no valid hangar and no jump`() {
        // Ни станций, ни медленных планет, ни jump point → FleeFrom (fallback).
        val sys = StarSystem(id = "sys", name = "Sys", width = 2000, height = 2000)
        val trader = ship("t1", 900, 1000, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 850, 1000, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(Triple("t1", NpcRole.TRADER, 0f), Triple("p1", NpcRole.PIRATE, 1.0f))
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg, system = sys)
        val goal = FleeConsideration.propose(c)
        assertTrue(goal is NpcGoal.FleeFrom, "No options → FleeFrom. Got: $goal")
    }

    // ---- TD-80/3b: reputation boost for flee ----

    @Test
    fun `flee score boosted for hostile opinion below threshold`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f)
        )
        val rep = ReputationSnapshot(
            actorId = "t1",
            factionReputation = mapOf("pirates" to -50)
        )
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg, reputation = rep)
        assertEquals(1.35f, FleeConsideration.score(c), 0.001f)
    }

    @Test
    fun `flee score unchanged for neutral opinion`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f)
        )
        val rep = ReputationSnapshot(
            actorId = "t1",
            factionReputation = mapOf("pirates" to 0)
        )
        val c = ctx(trader, NpcRole.TRADER, nearby = listOf(trader, pirate), registry = reg, reputation = rep)
        assertEquals(0.9f, FleeConsideration.score(c))
    }

    // ---- Фракции (TD-81 Step A) ----

    @Test
    fun `FactionRegistry pirates and merchants are hostile`() {
        val reg = org.oncraft.combat.model.TestFactions.registry
        assertTrue(reg.isHostile("pirates", "merchants"), "pirates vs merchants must be hostile")
        assertTrue(reg.isHostile("pirates", "federation"), "pirates vs federation must be hostile")
        assertFalse(reg.isHostile("pirates", "pirates"), "same faction not hostile")
        assertFalse(reg.isHostile("merchants", "federation"), "merchants vs federation not hostile")
    }

    // ---- NpcBrain integration ----

    @Test
    fun `NpcBrain TRADER near pirate chooses Flee`() {
        NpcBrain.debugEnabled = false
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val pirate = ship("p1", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("t1", NpcRole.TRADER, 0f),
            Triple("p1", NpcRole.PIRATE, 1.0f)
        )
        val c = ctx(
            trader, NpcRole.TRADER,
            goal = NpcGoal.Idle, nearby = listOf(trader, pirate), registry = reg
        )
        val goal = NpcBrain.decide(c)
        assertTrue(goal is NpcGoal.FleeFrom, "TRADER with pirate nearby must flee. Got: $goal")
    }

    @Test
    fun `NpcContext currentGoal reflects self state goal for hysteresis`() {
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val goal = NpcGoal.TravelTo("station-1", initialDistance = 500.0)
        val c = ctx(trader, NpcRole.TRADER, goal = goal)
        assertEquals(goal, c.currentGoal)
        assertEquals(c.self.state.goal, c.currentGoal)
    }

    // ---- Регрессия 2026-10-25: «рой» из-за замкнутой петли flee ----

    @Test
    fun `flee scores zero when already fleeing but no threat remains`() {
        // Раньше здесь возвращалось 0.9f «для гистерезиса». В паре с
        // `isFleeing = goal is FleeFrom` это давало вечную панику:
        // flee держит 0.9 → goal FleeFrom → isFleeing true → flee держит 0.9.
        val trader = ship("t1", 100, 100, ControllerType.AI_TRADER, "merchants")
        val reg = registryWith(Triple("t1", NpcRole.TRADER, 0f))
        reg.updateState("t1", NpcState(role = NpcRole.TRADER, goal = NpcGoal.Idle, isFleeing = true))
        val c = ctx(
            trader, NpcRole.TRADER,
            nearby = listOf(trader), registry = reg, fleeing = true
        )
        assertEquals(0f, FleeConsideration.score(c), "без угрозы паника должна затухать")
    }

    @Test
    fun `pirate does not flee from another pirate of the same faction`() {
        // В логе владельца: pirate_gunship и raider_mk2 бегут друг от друга.
        val p1 = ship("p1", 100, 100, ControllerType.AI_PIRATE, "pirates")
        val p2 = ship("p2", 200, 100, ControllerType.AI_PIRATE, "pirates")
        val reg = registryWith(
            Triple("p1", NpcRole.PIRATE, 1.0f),
            Triple("p2", NpcRole.PIRATE, 1.0f)
        )
        val c = ctx(p1, NpcRole.PIRATE, nearby = listOf(p1, p2), registry = reg)
        assertEquals(0f, FleeConsideration.score(c), "пират не боится соседа-пирата")
    }

    @Test
    fun `crowd of idle npcs without threats all score zero flee`() {
        // Плотность 50 NPC на систему: если хотя бы один ошибочно попадёт
        // в flee, соседи подхватят. Проверяем, что нет ни одного ложного срабатывания.
        val reg = InstanceRegistry()
        val ships = (1..50).map { i ->
            val id = "n$i"
            reg.add(
                PersistentInstance(
                    instanceId = id, blueprintId = "bp",
                    location = InstanceLocation.InSystem("sys", Coordinates(0, 0)),
                    state = InstanceState.ALIVE
                )
            )
            reg.updateState(id, NpcState(role = NpcRole.TRADER, goal = NpcGoal.Idle, raidTendency = 0f))
            ship(id, 100 + i, 100, ControllerType.AI_TRADER, "merchants")
        }
        val zero = ships.count { s ->
            FleeConsideration.score(
                ctx(s, NpcRole.TRADER, nearby = ships, registry = reg)
            ) == 0f
        }
        assertEquals(50, zero, "в толпе без угроз flee = 0 у всех")
    }
}
