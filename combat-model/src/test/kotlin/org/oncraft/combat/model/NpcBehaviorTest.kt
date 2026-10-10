package org.oncraft.combat.model

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Moon
import org.oncraft.space.model.Orbit
import org.oncraft.space.model.Planet
import org.oncraft.space.model.PlanetType
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.DockReason
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import kotlin.math.absoluteValue
import kotlin.random.Random

class NpcBehaviorTest {
    
    @Test
    fun `TRADER Idle transitions to TravelTo station`() {
        val registry = InstanceRegistry()
        val systemMap = mockStarSystemWithStation("station-1")
        val rng = Random(42)
        val instanceId = "trader-1"
        // Find tick that passes throttle check for this instanceId
        val tick = findMatchingTick(instanceId)
        
        NpcBehavior.update(
            instanceId = instanceId,
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = mockSystemState(),
            systemMap = systemMap,
            tick = tick,
            rng = rng
        )
        
        val state = registry.getState(instanceId)!!
        assertTrue(state.goal is NpcGoal.TravelTo)
        val travelGoal = state.goal as NpcGoal.TravelTo
        assertEquals("station-1", travelGoal.objectId)
    }

    @Test
    fun `TRADER TravelTo transitions to DockAt`() {
        val registry = InstanceRegistry()
        // TD-78 Step 7: initialDistance зафиксирована на 400 (NPC прилетел со стороны),
        // корабль сейчас в (490, 490) — в 14.1 от станции (500, 500).
        // Приближение = 400 - 14.1 > 5 → докинг разрешён.
        registry.updateState("trader-1", NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.TravelTo("station-1", initialDistance = 400.0)
        ))
        
        // Ship at (490, 490) is within 50 units of station at (500, 500)
        val systemState = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "ship-1" to ShipInSpace(
                    shipId = "ship-1",
                    ship = mockShipInstance(),
                    coordinates = Coordinates(490, 490),
                    controller = ControllerType.AI_TRADER,
                    faction = "neutral"
                )
            ),
            tick = 0,
            paused = false
        )
        
        val validTick = findMatchingTick("trader-1")
        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = systemState,
            systemMap = mockStarSystemWithStation("station-1"),
            tick = validTick,
            rng = Random(42)
        )
        
        val state = registry.getState("trader-1")!!
        assertTrue(state.goal is NpcGoal.DockAt)
        val dockGoal = state.goal as NpcGoal.DockAt
        assertEquals("station-1", dockGoal.stationId)
        assertEquals(DockReason.TRADE, dockGoal.reason)
    }

    @Test
    fun `TRADER spawned on station docks immediately instead of looping`() {
        // TD-79a (Вариант C): нулевая initialDistance = «уже на месте» →
        // approached=true сразу, NPC докинется, а не зациклится на TravelTo к себе.
        val registry = InstanceRegistry()
        registry.updateState("trader-1", NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.TravelTo("station-1", initialDistance = 0.0)
        ))

        val systemState = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "ship-1" to ShipInSpace(
                    shipId = "ship-1",
                    ship = mockShipInstance(),
                    coordinates = Coordinates(500, 500),  // прямо на станции
                    controller = ControllerType.AI_TRADER,
                    faction = "neutral"
                )
            ),
            tick = 0,
            paused = false
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = systemState,
            systemMap = mockStarSystemWithStation("station-1"),
            tick = findMatchingTick("trader-1"),
            rng = Random(42)
        )

        val state = registry.getState("trader-1")!!
        assertTrue(
            state.goal is NpcGoal.DockAt,
            "Spawned-on-station trader must dock (not loop on TravelTo-to-self). Got: ${state.goal}"
        )
    }

    @Test
    fun `TRADER WaitAt with two stations picks the other station`() {
        // TD-79a (Вариант C): после стоянки NPC должен лететь к ДРУГОЙ станции.
        val registry = InstanceRegistry()
        registry.updateState("trader-1", NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.WaitAt("station-1", untilTick = 0L)  // уже истёк
        ))

        val systemState = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "ship-1" to ShipInSpace(
                    shipId = "ship-1",
                    ship = mockShipInstance(),
                    coordinates = Coordinates(500, 500),
                    controller = ControllerType.AI_TRADER,
                    faction = "neutral"
                )
            ),
            tick = 100L,
            paused = false
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = systemState,
            systemMap = mockStarSystemWithStations("station-1", "station-2"),
            tick = findMatchingTick("trader-1"),
            rng = Random(42)
        )

        val state = registry.getState("trader-1")!!
        assertTrue(state.goal is NpcGoal.TravelTo, "Should travel. Got: ${state.goal}")
        assertEquals(
            "station-2",
            (state.goal as NpcGoal.TravelTo).objectId,
            "Must pick the OTHER station, not the current one"
        )
    }

    @Test
    fun `TRADER WaitAt with single station extends WaitAt instead of Idle`() {
        // TD-79a (Вариант C): если станция одна — продлить стоянку (не Idle,
        // иначе из Idle снова выберет ту же станцию).
        val registry = InstanceRegistry()
        registry.updateState("trader-1", NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.WaitAt("station-1", untilTick = 0L)  // уже истёк
        ))

        val systemState = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "ship-1" to ShipInSpace(
                    shipId = "ship-1",
                    ship = mockShipInstance(),
                    coordinates = Coordinates(500, 500),
                    controller = ControllerType.AI_TRADER,
                    faction = "neutral"
                )
            ),
            tick = 100L,
            paused = false
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = systemState,
            systemMap = mockStarSystemWithStations("station-1"),  // только текущая
            tick = findMatchingTick("trader-1"),
            rng = Random(42)
        )

        val state = registry.getState("trader-1")!!
        assertTrue(
            state.goal is NpcGoal.WaitAt,
            "Single-station trader must extend WaitAt, not go Idle. Got: ${state.goal}"
        )
        val waitGoal = state.goal as NpcGoal.WaitAt
        assertEquals("station-1", waitGoal.objectId)
        assertTrue(waitGoal.untilTick > 100L, "untilTick must be extended into the future")
    }

    @Test
    fun `TRADER TravelTo without initialDistance fixes it and does not dock in same update`() {
        // TD-78 Step 7: если initialDistance == null (загружено из save),
        // она фиксируется текущей дистанцией, и докинг в этом же тике не происходит.
        val registry = InstanceRegistry()
        registry.updateState("trader-1", NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.TravelTo("station-1", initialDistance = null)
        ))

        val systemState = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "ship-1" to ShipInSpace(
                    shipId = "ship-1",
                    ship = mockShipInstance(),
                    coordinates = Coordinates(490, 490),  // рядом со станцией
                    controller = ControllerType.AI_TRADER,
                    faction = "neutral"
                )
            ),
            tick = 0,
            paused = false
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = systemState,
            systemMap = mockStarSystemWithStation("station-1"),
            tick = findMatchingTick("trader-1"),
            rng = Random(42)
        )

        val state = registry.getState("trader-1")!!
        assertTrue(state.goal is NpcGoal.TravelTo, "Should stay TravelTo. Got: ${state.goal}")
        val travelGoal = state.goal as NpcGoal.TravelTo
        assertNotNull(travelGoal.initialDistance, "initialDistance should be fixed on first update")
    }

    @Test
    fun `PATROL Idle generates waypoints`() {
        val registry = InstanceRegistry()
        val rng = Random(42)
        val instanceId = "patrol-1"
        // Find tick that passes throttle check for this instanceId
        val tick = findMatchingTick(instanceId)
        
        NpcBehavior.update(
            instanceId = instanceId,
            shipId = "ship-1",
            role = NpcRole.PATROL,
            registry = registry,
            systemState = mockSystemState(),
            systemMap = mockStarSystem(),
            tick = tick,
            rng = rng
        )
        
        val state = registry.getState(instanceId)!!
        assertTrue(state.goal is NpcGoal.Patrol)
        val patrol = state.goal as NpcGoal.Patrol
        assertTrue(patrol.waypoints.size in 3..5)
    }

    @Test
    fun `CIVILIAN Idle transitions to TravelTo planet`() {
        val registry = InstanceRegistry()
        val systemMap = mockStarSystemWithPlanet("planet-1")
        val rng = Random(42)
        val instanceId = "civilian-1"
        val tick = findMatchingTick(instanceId)
        
        NpcBehavior.update(
            instanceId = instanceId,
            shipId = "ship-1",
            role = NpcRole.CIVILIAN,
            registry = registry,
            systemState = mockSystemState(),
            systemMap = systemMap,
            tick = tick,
            rng = rng
        )
        
        val state = registry.getState(instanceId)!!
        assertTrue(state.goal is NpcGoal.TravelTo)
        val travelGoal = state.goal as NpcGoal.TravelTo
        assertEquals("planet-1", travelGoal.objectId)
    }

    @Test
    fun `CIVILIAN far from planet keeps TravelTo instead of switching to WaitAt`() {
        // TD-79a регрессия: раньше decideCivilian безусловно переходил в WaitAt
        // на первом же апдейте → NPC бросал путь, не долетев до планеты.
        val registry = InstanceRegistry()
        registry.updateState("civilian-1", NpcState(
            role = NpcRole.CIVILIAN,
            goal = NpcGoal.TravelTo("planet-1", initialDistance = 5000.0)
        ))

        // Корабль далеко от планеты (планета на орбите радиуса 800)
        val systemState = mockSystemState()
        val systemMap = mockStarSystemWithPlanet("planet-1")

        NpcBehavior.update(
            instanceId = "civilian-1",
            shipId = "ship-1",
            role = NpcRole.CIVILIAN,
            registry = registry,
            systemState = systemState,
            systemMap = systemMap,
            tick = findMatchingTick("civilian-1"),
            rng = Random(42)
        )

        val state = registry.getState("civilian-1")!!
        assertTrue(
            state.goal is NpcGoal.TravelTo,
            "Civilian must keep traveling while far from planet. Got: ${state.goal}"
        )
    }

    @Test
    fun `CIVILIAN WaitAt with single planet extends WaitAt instead of looping`() {
        // TD-79a (Вариант C): если планета одна — продлить стоянку,
        // иначе из Idle/нового TravelTo снова выберет ту же планету.
        val registry = InstanceRegistry()
        registry.updateState("civilian-1", NpcState(
            role = NpcRole.CIVILIAN,
            goal = NpcGoal.WaitAt("planet-1", untilTick = 0L)  // уже истёк
        ))

        val systemState = mockSystemState()  // ship-1 в (100, 100)
        val systemMap = mockStarSystemWithPlanet("planet-1")  // только одна планета

        NpcBehavior.update(
            instanceId = "civilian-1",
            shipId = "ship-1",
            role = NpcRole.CIVILIAN,
            registry = registry,
            systemState = systemState,
            systemMap = systemMap,
            tick = findMatchingTick("civilian-1"),
            rng = Random(42)
        )

        val state = registry.getState("civilian-1")!!
        assertTrue(
            state.goal is NpcGoal.WaitAt,
            "Single-planet civilian must extend WaitAt. Got: ${state.goal}"
        )
        val waitGoal = state.goal as NpcGoal.WaitAt
        assertEquals("planet-1", waitGoal.objectId)
    }

    @Test
    fun `TRADER targets moon when no stations available`() {
        // TD-79a: если станций нет, трейдер летит к луне (moonId как цель).
        val registry = InstanceRegistry()
        val systemMap = mockStarSystemWithMoon("parent-planet", "luna")

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = mockSystemState(),
            systemMap = systemMap,
            tick = findMatchingTick("trader-1"),
            rng = Random(42)
        )

        val state = registry.getState("trader-1")!!
        assertTrue(state.goal is NpcGoal.TravelTo)
        assertEquals("luna", (state.goal as NpcGoal.TravelTo).objectId)
    }

    @Test
    fun `TRADER TravelTo moving moon docks when close using dist only`() {
        // TD-79a: приближение = dist < 50 (без монотонности) для движущейся цели.
        val registry = InstanceRegistry()
        registry.updateState("trader-1", NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.TravelTo("luna", initialDistance = 10.0)  // меньше 50
        ))

        val systemMap = mockStarSystemWithMoon("parent-planet", "luna")
        // Луна на tick=0 в (1100, 1000). Корабль рядом — в (1140, 1000).
        val systemState = SystemState(
            systemId = "test-system",
            ships = mapOf(
                "ship-1" to ShipInSpace(
                    shipId = "ship-1",
                    ship = mockShipInstance(),
                    coordinates = Coordinates(1140, 1000),
                    controller = ControllerType.AI_TRADER,
                    faction = "neutral"
                )
            ),
            tick = 0,
            paused = false
        )

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = systemState,
            systemMap = systemMap,
            tick = findMatchingTick("trader-1"),
            rng = Random(42)
        )

        val state = registry.getState("trader-1")!!
        assertTrue(state.goal is NpcGoal.DockAt, "Moon reached (dist<50) → DockAt. Got: ${state.goal}")
        assertEquals("luna", (state.goal as NpcGoal.DockAt).stationId)
    }

    @Test
    fun `TRADER picks from stations and moons pool`() {
        // TD-79a: пул = станции + луны. Проверяем, что при наличии обоих
        // цель — одна из них (стабильный seed → стабильный выбор).
        val registry = InstanceRegistry()
        val systemMap = mockStarSystemWithStationAndMoon("station-1", "parent-planet", "luna")
        val tick = findMatchingTick("trader-1")

        NpcBehavior.update(
            instanceId = "trader-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = mockSystemState(),
            systemMap = systemMap,
            tick = tick,
            rng = Random(42)
        )

        val state = registry.getState("trader-1")!!
        assertTrue(state.goal is NpcGoal.TravelTo)
        val targetId = (state.goal as NpcGoal.TravelTo).objectId
        assertTrue(
            targetId == "station-1" || targetId == "luna",
            "Target must be from stations+moons pool. Got: $targetId"
        )
    }

    @Test
    fun `trade targets include planets with SPACEPORT`() {
        // TD-79b (фикс #2): планета со SPACEPORT — валидная торговая цель.
        val systemMap = mockStarSystemWithSpaceportPlanet("earth", hasSpaceport = true)
        assertEquals(listOf("earth"), systemMap.hangarObjectIds())
    }

    @Test
    fun `trade targets exclude planets without SPACEPORT`() {
        // TD-79b (фикс #2): планета БЕЗ SPACEPORT — не торговая цель.
        val systemMap = mockStarSystemWithSpaceportPlanet("mars", hasSpaceport = false)
        assertTrue(systemMap.hangarObjectIds().isEmpty(), "No SPACEPORT → empty pool")
    }

    @Test
    fun `NpcBehavior runs even with enemy nearby (F1)`() {
        // TD-79b (фикс F1): isInCombat убран из NpcBehavior.
        // Наличие врага рядом НЕ блокирует поведение (бой решает SystemSession через plans).
        val registry = InstanceRegistry()
        registry.updateState("npc-1", NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.Idle
        ))

        val systemState = mockSystemStateWithEnemy("ship-1", "enemy-1", distance = 100)

        NpcBehavior.update(
            instanceId = "npc-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = systemState,
            systemMap = mockStarSystemWithStation("station-1"),
            tick = findMatchingTick("npc-1"),
            rng = Random(42)
        )

        val state = registry.getState("npc-1")!!
        // Поведение должно было сработать (Idle → TravelTo), несмотря на врага рядом.
        assertTrue(
            state.goal !is NpcGoal.Idle,
            "Behavior must run even with enemy nearby. Got: ${state.goal}"
        )
    }

    @Test
    fun `Throttling prevents update on non-matching ticks`() {
        val registry = InstanceRegistry()
        // Заведомо ставим состояние с goal=Patrol, чтобы throttle 15 тиков применился.
        registry.updateState(
            "npc-1",
            NpcState(role = NpcRole.PATROL, goal = NpcGoal.Patrol(emptyList()))
        )
        val before = registry.getState("npc-1")!!.goal

        // tick=1 не попадает в сетку 15 (offset для "npc-1") → update не применяется.
        NpcBehavior.update(
            instanceId = "npc-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = mockSystemState(),
            systemMap = mockStarSystem(),
            tick = 1,
            rng = Random(42)
        )

        // Goal не должен измениться (поведение не применилось из-за троттлинга).
        assertEquals(before, registry.getState("npc-1")!!.goal)
    }

    @Test
    fun `TravelTo throttle uses 5-tick interval`() {
        // TD-79b (фикс A2): в TravelTo обновление раз в 5 тиков (а не 15).
        val instanceId = "npc-travel"
        val offset = instanceId.hashCode().toLong().absoluteValue
        // Найти tick, кратный 5, но НЕ кратный 15 (чтобы отличить интервал 5 от 15).
        var tick5only = -1L
        for (cand in 0L..14L) {
            if ((cand + offset) % 5L == 0L && (cand + offset) % 15L != 0L) { tick5only = cand; break }
        }
        assertTrue(tick5only >= 0, "Test setup: no tick matching 5-not-15")

        val registry = InstanceRegistry()
        registry.updateState(
            instanceId,
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.TravelTo("station-1", initialDistance = null))
        )

        NpcBehavior.update(
            instanceId = instanceId,
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = mockSystemState(),
            systemMap = mockStarSystemWithStation("station-1"),
            tick = tick5only,
            rng = Random(42)
        )

        // Если бы троттлинг был 15 — апдейт бы не прошёл, initialDistance осталась null.
        // С интервалом 5 — апдейт прошёл и initialDistance зафиксирована.
        val st = registry.getState(instanceId)!!
        val applied = (st.goal as? NpcGoal.TravelTo)?.initialDistance != null
        assertTrue(applied, "Update must apply at 5-tick grid in TravelTo. goal=${st.goal}")
    }

    @Test
    fun `NpcBehavior leaves Landing goal unchanged`() {
        // TD-79b (L3): для goal=Landing NpcBehavior — pass-through (никаких новых целей).
        val registry = InstanceRegistry()
        val landing = NpcGoal.Landing("station-1", untilTick = 9999L)
        registry.updateState("npc-1", NpcState(role = NpcRole.TRADER, goal = landing))

        NpcBehavior.update(
            instanceId = "npc-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = mockSystemState(),
            systemMap = mockStarSystemWithStation("station-1"),
            tick = findMatchingTick("npc-1"),
            rng = Random(42)
        )

        assertEquals(landing, registry.getState("npc-1")!!.goal)
    }

    @Test
    fun `phaseStartTick fixed on Landing entry`() {
        // TD-79b-anim: при переходе DockAt -> Landing фиксируется phaseStartTick = tick.
        val registry = InstanceRegistry()
        val tick = findMatchingTick("npc-1")
        registry.updateState("npc-1", NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.DockAt("station-1", reason = DockReason.TRADE)
        ))

        NpcBehavior.update(
            instanceId = "npc-1",
            shipId = "ship-1",
            role = NpcRole.TRADER,
            registry = registry,
            systemState = mockSystemState(),
            systemMap = mockStarSystemWithStation("station-1"),
            tick = tick,
            rng = Random(42)
        )

        val st = registry.getState("npc-1")!!
        assertTrue(st.goal is NpcGoal.Landing, "DockAt must become Landing. Got: ${st.goal}")
        assertEquals(tick, st.phaseStartTick, "phaseStartTick must equal entry tick")
    }

    private fun findMatchingTick(instanceId: String): Long {
        // Find first tick (0..14) that passes throttle check for this instanceId
        val offset = instanceId.hashCode().toLong().absoluteValue
        for (tick in 0L..14L) {
            if ((tick + offset) % 15L == 0L) {
                return tick
            }
        }
        return 0L  // fallback (should never happen)
    }

    private fun mockStarSystem(): StarSystem {
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 2000,
            height = 2000
        )
    }

    private fun mockStarSystemWithStation(stationId: String): StarSystem {
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 2000,
            height = 2000,
            stations = listOf(
                StationLocation(
                    stationId = stationId,
                    coordinates = Coordinates(500, 500)
                )
            )
        )
    }

    private fun mockStarSystemWithStations(vararg stationIds: String): StarSystem {
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 2000,
            height = 2000,
            stations = stationIds.mapIndexed { index, id ->
                StationLocation(
                    stationId = id,
                    coordinates = Coordinates(500 + index * 200, 500)
                )
            }
        )
    }

    private fun mockStarSystemWithPlanet(planetId: String): StarSystem {
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 2000,
            height = 2000,
            planets = listOf(
                Planet(
                    id = planetId,
                    name = "Test Planet",
                    type = PlanetType.ROCKY,
                    radius = 50,
                    orbit = Orbit(
                        centerX = 0.0,
                        centerY = 0.0,
                        radius = 800.0,
                        periodTicks = 3600L,
                        phase0 = 0.0
                    )
                )
            )
        )
    }

    // TD-79a: система без станций, с одной планетой и её луной.
    // Планета в (1000, 1000); луна — орбита радиус 100, период 100 тиков,
    // на tick=0 луна в (1100, 1000).
    private fun mockStarSystemWithMoon(planetId: String, moonId: String): StarSystem {
        val moon = Moon(
            id = moonId,
            name = moonId,
            type = PlanetType.MOON,
            radius = 10,
            // TD-79b: луна — торговая точка только если у неё есть SPACEPORT.
            facilities = listOf(
                org.oncraft.space.model.Facility(
                    id = "${moonId}_spaceport",
                    name = moonId,
                    type = org.oncraft.space.model.FacilityType.SPACEPORT
                )
            ),
            orbit = Orbit(
                centerX = 0.0,
                centerY = 0.0,
                radius = 100.0,
                periodTicks = 100L,
                phase0 = 0.0
            )
        )
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 2000,
            height = 2000,
            planets = listOf(
                Planet(
                    id = planetId,
                    name = planetId,
                    type = PlanetType.ROCKY,
                    coordinates = Coordinates(1000, 1000),
                    radius = 50,
                    orbit = null,
                    moons = listOf(moon)
                )
            )
        )
    }

    // TD-79b (фикс #2): планета с/без SPACEPORT.
    private fun mockStarSystemWithSpaceportPlanet(planetId: String, hasSpaceport: Boolean): StarSystem {
        val facilities = if (hasSpaceport) {
            listOf(
                org.oncraft.space.model.Facility(
                    id = "${planetId}_spaceport",
                    name = planetId,
                    type = org.oncraft.space.model.FacilityType.SPACEPORT
                )
            )
        } else {
            listOf(
                org.oncraft.space.model.Facility(
                    id = "${planetId}_bar",
                    name = planetId,
                    type = org.oncraft.space.model.FacilityType.BAR
                )
            )
        }
        return StarSystem(
            id = "test-system",
            name = "Test System",
            width = 2000,
            height = 2000,
            planets = listOf(
                Planet(id = planetId, name = planetId, facilities = facilities)
            )
        )
    }

    // TD-79a: система с одной станцией И одной луной (пул = оба).
    private fun mockStarSystemWithStationAndMoon(
        stationId: String,
        planetId: String,
        moonId: String
    ): StarSystem {
        val base = mockStarSystemWithMoon(planetId, moonId)
        return base.copy(
            stations = listOf(
                StationLocation(
                    stationId = stationId,
                    coordinates = Coordinates(500, 500)
                )
            )
        )
    }

    private fun mockSystemState(): SystemState {
        return SystemState(
            systemId = "test-system",
            ships = mapOf(
                "ship-1" to ShipInSpace(
                    shipId = "ship-1",
                    ship = mockShipInstance(),
                    coordinates = Coordinates(100, 100),
                    controller = ControllerType.AI_TRADER,
                    faction = "neutral"
                )
            ),
            tick = 0,
            paused = false
        )
    }

    private fun mockSystemStateWithEnemy(
        npcShipId: String,
        enemyShipId: String,
        distance: Int
    ): SystemState {
        return SystemState(
            systemId = "test-system",
            ships = mapOf(
                npcShipId to ShipInSpace(
                    shipId = npcShipId,
                    ship = mockShipInstance(),
                    coordinates = Coordinates(100, 100),
                    controller = ControllerType.AI_TRADER,
                    faction = "neutral"
                ),
                enemyShipId to ShipInSpace(
                    shipId = enemyShipId,
                    ship = mockShipInstance(),
                    coordinates = Coordinates(100 + distance, 100),
                    controller = ControllerType.AI_PIRATE,
                    faction = "pirates"
                )
            ),
            tick = 0,
            paused = false
        )
    }

    private fun mockShipInstance(id: String = "test-ship"): ShipInstance {
        return ShipInstance(
            id = id,
            templateId = "scout",
            name = "Test Ship",
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 50,
            maxShieldHp = 50,
            fuel = 100.0,
            maxFuel = 100.0,
            cargoCapacity = 50,
            speed = 10
        )
    }
}
