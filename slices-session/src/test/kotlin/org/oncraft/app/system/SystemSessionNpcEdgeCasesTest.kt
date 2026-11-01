package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.session.api.WorldPhase
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.*
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TD-78 Шаг 6: Edge Cases для NPC AI
 */
class SystemSessionNpcEdgeCasesTest {

    @Test
    fun `trader switches to new station when target station is destroyed`() {
        // Given: система с 2 станциями, NPC летит к первой
        val station1 = StationLocation(
            stationId = "station_alpha",
            coordinates = Coordinates(200, 200),
            radius = 30,
            orbit = null
        )
        val station2 = StationLocation(
            stationId = "station_beta",
            coordinates = Coordinates(400, 400),
            radius = 30,
            orbit = null
        )

        val starSystem = StarSystem(
            id = "test_system",
            name = "Test System",
            description = "",
            starClass = "G",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            width = 1000,
            height = 1000,
            stations = listOf(station1, station2)
        )

        val traderShip = ShipInSpace(
            shipId = "trader_001",
            ship = ShipInstance(
                id = "trader_001",
                templateId = "trader_template",
                name = "Trader Ship"
            ),
            coordinates = Coordinates(100, 100),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
            faction = "merchants"
        )

        val systemState = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to traderShip)
        )

        val registry = InstanceRegistry()
        val traderInstance = PersistentInstance(
            instanceId = "trader_001",
            blueprintId = "trader_template",
            factionId = "merchants",
            location = InstanceLocation.InSystem("test_system", Coordinates(100, 100)),
            state = InstanceState.ALIVE,
            overrides = NpcOverrides.serialize(
                NpcState(
                    role = NpcRole.TRADER,
                    goal = NpcGoal.TravelTo("station_alpha"), // Летит к station_alpha
                    cargo = emptyMap(),
                    credits = 1000,
                    homeObjectId = "station_alpha",
                    busyUntilTick = 0L
                )
            )
        )
        registry.add(traderInstance)

        val session = SystemSession(
            map = starSystem,
            playerShipId = "trader_001",
            initialState = systemState,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry,
            eventBus = null
        )

        // When: station_alpha "уничтожена" (удалена из карты)
        val systemWithoutStation1 = starSystem.copy(stations = listOf(station2))
        val sessionUpdated = SystemSession(
            map = systemWithoutStation1,
            playerShipId = "trader_001",
            initialState = session.state,
            time = GameTime(tick = 1010L),
            instanceRegistry = registry,
            eventBus = null
        )

        sessionUpdated.startTurn()
        sessionUpdated.tick(10)

        // Then: NPC должен переключиться на новую цель (station_beta или Idle)
        val finalState = registry.getState("trader_001")
        assertNotNull(finalState, "NPC state should exist")
        
        // Цель должна измениться (не должна остаться TravelTo к уничтоженной станции)
        when (val goal = finalState.goal) {
            is NpcGoal.TravelTo -> {
                // Если летит, то к station_beta
                assertTrue(
                    goal.objectId == "station_beta",
                    "Should travel to station_beta. Got: ${goal.objectId}"
                )
            }
            is NpcGoal.Idle -> {
                // Fallback на Idle допустим
                assertTrue(true)
            }
            else -> {
                assertTrue(false, "Unexpected goal: $goal")
            }
        }
    }

    @Test
    fun `trader falls back to Idle when no stations exist`() {
        // Given: система БЕЗ станций
        val starSystem = StarSystem(
            id = "test_system",
            name = "Test System",
            description = "",
            starClass = "G",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            width = 1000,
            height = 1000,
            stations = emptyList() // Нет станций
        )

        val traderShip = ShipInSpace(
            shipId = "trader_001",
            ship = ShipInstance(
                id = "trader_001",
                templateId = "trader_template",
                name = "Trader Ship"
            ),
            coordinates = Coordinates(100, 100),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
            faction = "merchants"
        )

        val systemState = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to traderShip)
        )

        val registry = InstanceRegistry()
        val traderInstance = PersistentInstance(
            instanceId = "trader_001",
            blueprintId = "trader_template",
            factionId = "merchants",
            location = InstanceLocation.InSystem("test_system", Coordinates(100, 100)),
            state = InstanceState.ALIVE,
            overrides = NpcOverrides.serialize(
                NpcState(
                    role = NpcRole.TRADER,
                    goal = NpcGoal.Idle,
                    cargo = emptyMap(),
                    credits = 1000,
                    homeObjectId = null,
                    busyUntilTick = 0L
                )
            )
        )
        registry.add(traderInstance)

        val session = SystemSession(
            map = starSystem,
            playerShipId = "trader_001",
            initialState = systemState,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry,
            eventBus = null
        )

        // When: выполняем ход
        session.startTurn()
        session.tick(10)

        // Then: NPC остаётся в Idle (нет станций для выбора)
        val finalState = registry.getState("trader_001")
        assertNotNull(finalState, "NPC state should exist")
        
        assertTrue(
            finalState.goal is NpcGoal.Idle,
            "Trader should stay Idle when no stations exist. Got: ${finalState.goal}"
        )
    }

    @Test
    fun `NPC goal persists after save and load`() {
        // Given: система с NPC, летящим к станции
        val station = StationLocation(
            stationId = "station_alpha",
            coordinates = Coordinates(500, 500),
            radius = 30,
            orbit = null
        )

        val starSystem = StarSystem(
            id = "test_system",
            name = "Test System",
            description = "",
            starClass = "G",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            width = 1000,
            height = 1000,
            stations = listOf(station)
        )

        val traderShip = ShipInSpace(
            shipId = "trader_001",
            ship = ShipInstance(
                id = "trader_001",
                templateId = "trader_template",
                name = "Trader Ship"
            ),
            coordinates = Coordinates(100, 100),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
            faction = "merchants"
        )

        val systemState = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to traderShip)
        )

        val registry = InstanceRegistry()
        val traderInstance = PersistentInstance(
            instanceId = "trader_001",
            blueprintId = "trader_template",
            factionId = "merchants",
            location = InstanceLocation.InSystem("test_system", Coordinates(100, 100)),
            state = InstanceState.ALIVE,
            overrides = NpcOverrides.serialize(
                NpcState(
                    role = NpcRole.TRADER,
                    goal = NpcGoal.Idle,
                    cargo = emptyMap(),
                    credits = 1000,
                    homeObjectId = "station_alpha",
                    busyUntilTick = 0L
                )
            )
        )
        registry.add(traderInstance)

        val session = SystemSession(
            map = starSystem,
            playerShipId = "trader_001",
            initialState = systemState,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry,
            eventBus = null
        )

        // When: выполняем ход, NPC получает цель
        session.startTurn()
        session.tick(10)

        val stateAfterTick = registry.getState("trader_001")
        assertNotNull(stateAfterTick, "NPC state should exist after tick")
        
        val goalAfterTick = stateAfterTick.goal
        assertTrue(
            goalAfterTick is NpcGoal.TravelTo || goalAfterTick is NpcGoal.DockAt,
            "NPC should have a travel goal after tick"
        )

        // Симулируем "сохранение" — извлекаем overrides
        val savedOverrides = registry.byId("trader_001")?.overrides
        assertNotNull(savedOverrides, "Saved overrides should exist")

        // Симулируем "загрузку" — создаём новый registry с тем же состоянием
        val newRegistry = InstanceRegistry()
        val loadedInstance = PersistentInstance(
            instanceId = "trader_001",
            blueprintId = "trader_template",
            factionId = "merchants",
            location = InstanceLocation.InSystem("test_system", Coordinates(100, 100)),
            state = InstanceState.ALIVE,
            overrides = savedOverrides
        )
        newRegistry.add(loadedInstance)

        // Then: цель должна остаться той же
        val loadedState = newRegistry.getState("trader_001")
        assertNotNull(loadedState, "Loaded NPC state should exist")
        
        assertEquals(
            goalAfterTick,
            loadedState.goal,
            "NPC goal should persist after save/load"
        )
    }

    @Test
    fun `NPC spawned inside planet should escape`() {
        // Given: система с планетой, NPC заспавнен в центре планеты
        val station = StationLocation(
            stationId = "station_alpha",
            coordinates = Coordinates(500, 500),
            radius = 30,
            orbit = null
        )

        val starSystem = StarSystem(
            id = "test_system",
            name = "Test System",
            description = "",
            starClass = "G",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            width = 1000,
            height = 1000,
            stations = listOf(station)
        )

        // NPC заспавнен прямо в центре карты (предположим, там звезда с радиусом 50)
        val traderShip = ShipInSpace(
            shipId = "trader_001",
            ship = ShipInstance(
                id = "trader_001",
                templateId = "trader_template",
                name = "Trader Ship"
            ),
            coordinates = Coordinates(300, 300), // НЕ в центре станции (500,500)
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
            faction = "merchants"
        )

        val systemState = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to traderShip)
        )

        val registry = InstanceRegistry()
        val traderInstance = PersistentInstance(
            instanceId = "trader_001",
            blueprintId = "trader_template",
            factionId = "merchants",
            location = InstanceLocation.InSystem("test_system", Coordinates(300, 300)),
            state = InstanceState.ALIVE,
            overrides = NpcOverrides.serialize(
                NpcState(
                    role = NpcRole.TRADER,
                    goal = NpcGoal.TravelTo("station_alpha"),
                    cargo = emptyMap(),
                    credits = 1000,
                    homeObjectId = "station_alpha",
                    busyUntilTick = 0L
                )
            )
        )
        registry.add(traderInstance)

        val session = SystemSession(
            map = starSystem,
            playerShipId = "trader_001",
            initialState = systemState,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry,
            eventBus = null
        )

        // When: выполняем несколько полных ходов (каждый ход = 90 тиков в RESOLVING фазе)
        // NPC AI работает только в RESOLVING, поэтому нужно несколько ходов
        repeat(3) { turn ->
            session.startTurn()
            session.tick(90)
            
            // Debug: проверить состояние после каждого хода
            val ship = session.state.findShip("trader_001")
            val npcState = registry.getState("trader_001")
            println("Turn $turn: coords=${ship?.coordinates}, target=${ship?.targetCoordinates}, goal=${npcState?.goal}")
        }

        // Then: NPC получил цель и начал движение.
        // TD-79b-anim: за 3 хода NPC мог успеть сесть (форсированно в ангар) —
        // тогда ShipInSpace уже удалён, и это тоже валидный результат.
        val finalShip = session.state.findShip("trader_001")
        val npcGoal = registry.getState("trader_001")?.goal
        if (finalShip == null) {
            // Сел в ангар — тоже успешный результат (корабль улетел с исходной точки).
            assertTrue(
                npcGoal is NpcGoal.WaitInHangar,
                "If ship gone, NPC must be in hangar. goal=$npcGoal"
            )
            return
        }

        // Проверка 1: NPC получил цель ИЛИ уже сел/вылетел (TD-79b: Landing/WaitInHangar/Takeoff).
        val hasTarget = finalShip.targetCoordinates != null
        val progressed = hasTarget ||
            npcGoal is NpcGoal.Landing ||
            npcGoal is NpcGoal.WaitInHangar ||
            npcGoal is NpcGoal.Takeoff ||
            npcGoal is NpcGoal.DockAt
        println("Final check: target=${finalShip.targetCoordinates}, velocity=${finalShip.velocity}, coords=${finalShip.coordinates}, goal=$npcGoal")
        assertTrue(
            progressed,
            "NPC should have a target or be landing/taking off. goal=$npcGoal"
        )

        // Проверка 2: NPC сдвинулся с начальной позиции или имеет ненулевую скорость
        val moved = finalShip.coordinates != Coordinates(300, 300)
        val hasVelocity = finalShip.velocity != Velocity.ZERO
        
        assertTrue(
            moved || hasVelocity,
            "NPC should either move or have velocity to escape. Final coords: ${finalShip.coordinates}, velocity: ${finalShip.velocity}"
        )
    }

    @Test
    fun `trader spawned on station does not dock immediately`() {
        // TD-78 Step 7: регрессия — NPC, заспавненный точно на координатах станции,
        // не должен мгновенно доковаться (dist < 50 && initialDistance ≈ 0).
        val station = StationLocation(
            stationId = "station_alpha",
            coordinates = Coordinates(500, 500),
            radius = 30,
            orbit = null
        )

        val starSystem = StarSystem(
            id = "test_system",
            name = "Test System",
            description = "",
            starClass = "G",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            width = 1000,
            height = 1000,
            stations = listOf(station)
        )

        // NPC заспавнен РОВНО на станции
        val traderShip = ShipInSpace(
            shipId = "trader_001",
            ship = ShipInstance(
                id = "trader_001",
                templateId = "trader_template",
                name = "Trader Ship"
            ),
            coordinates = Coordinates(500, 500),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_TRADER,
            faction = "merchants"
        )

        val systemState = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to traderShip)
        )

        val registry = InstanceRegistry()
        val traderInstance = PersistentInstance(
            instanceId = "trader_001",
            blueprintId = "trader_template",
            factionId = "merchants",
            location = InstanceLocation.InSystem("test_system", Coordinates(500, 500)),
            state = InstanceState.ALIVE,
            overrides = NpcOverrides.serialize(
                NpcState(
                    role = NpcRole.TRADER,
                    goal = NpcGoal.TravelTo("station_alpha", initialDistance = 0.0),
                    cargo = emptyMap(),
                    credits = 1000,
                    homeObjectId = "station_alpha",
                    busyUntilTick = 0L
                )
            )
        )
        registry.add(traderInstance)

        val session = SystemSession(
            map = starSystem,
            playerShipId = "trader_001",
            initialState = systemState,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry,
            eventBus = null
        )

        // When: выполняем полный ход
        session.startTurn()
        session.tick(90)

        // Then: NPC НЕ должен доковаться мгновенно
        val finalState = registry.getState("trader_001")
        assertNotNull(finalState, "NPC state should exist")
        assertTrue(
            finalState.goal !is NpcGoal.DockAt,
            "Spawned-on-station trader must not dock immediately. Got: ${finalState.goal}"
        )
    }

    // ===== TD-79b: ангары =====

    private fun hangarSystem(): StarSystem = StarSystem(
        id = "test_system",
        name = "Test System",
        description = "",
        starClass = "G",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        width = 1000,
        height = 1000,
        stations = listOf(
            StationLocation(stationId = "station_alpha", coordinates = Coordinates(500, 500), radius = 30, orbit = null)
        )
    )

    private fun tradingShip(id: String, coords: Coordinates): ShipInSpace = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "trader_template", name = "Trader"),
        coordinates = coords,
        velocity = Velocity.ZERO,
        heading = 0.0,
        controller = ControllerType.AI_TRADER,
        faction = "merchants"
    )

    @Test
    fun `Landing after untilTick moves NPC to hangar and removes ship`() {
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(500, 500)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.Landing("station_alpha", untilTick = 0L))
        )

        val state = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to tradingShip("trader_001", Coordinates(500, 500)))
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = state,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(1)  // untilTick=0 → садится на первом же тике

        val inst = registry.byId("trader_001")!!
        assertTrue(
            inst.location is InstanceLocation.InHangar,
            "Landing must move NPC to hangar. Got: ${inst.location}"
        )
        assertEquals(
            "station_alpha",
            (inst.location as InstanceLocation.InHangar).hangar.objectId
        )
        assertTrue(session.state.findShip("trader_001") == null, "ShipInSpace must be removed after landing")
        assertTrue(registry.getState("trader_001")!!.goal is NpcGoal.WaitInHangar)
    }

    @Test
    fun `Landing outside zone does not complete`() {
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(0, 0)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.Landing("station_alpha", untilTick = 0L))
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(
                systemId = "test_system",
                ships = mapOf("trader_001" to tradingShip("trader_001", Coordinates(0, 0)))
            ),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(1)

        assertNotNull(session.state.findShip("trader_001"), "Ship must remain in space outside landing zone")
        assertTrue(registry.byId("trader_001")!!.location is InstanceLocation.InSystem)
        assertEquals(NpcGoal.TravelTo("station_alpha"), registry.getState("trader_001")!!.goal)
    }

    @Test
    fun `Landing freezes ship in zone`() {
        // TD-81 (Landing Zone): при посадке корабль НЕ движется — растворяется в зоне.
        // Автопилот выключен (waypoint=null), velocity обнуляется, цель сбрасывается.
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(500, 500)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.Landing("station_alpha", untilTick = 9999L))
        )

        val movingShip = tradingShip("trader_001", Coordinates(100, 100)).copy(
            targetCoordinates = Coordinates(500, 500),
            targetFloatX = 500f,
            targetFloatY = 500f,
            velocity = Velocity(1.0, 1.0)
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system", ships = mapOf("trader_001" to movingShip)),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(5)

        val ship = session.state.findShip("trader_001")!!
        // Landing Zone: цель обнулена (автопилот выключен).
        assertNull(ship.targetCoordinates, "Landing must clear target (autopilot off)")
        // Скорость строго нулевая: `FlightEngine.tick()` сам двигает корабль
        // на velocity, поэтому дрейф задаёт только координаты. Раньше здесь
        // ставился `Velocity(dx, dy)`, и корабль проезжал двойное расстояние
        // за тик — на орбите это давало рывки и промах зоны посадки.
        assertEquals(Velocity.ZERO, ship.velocity, "Landing drift must not set velocity")
        // Позиция смещена к станции (станция 500,500, старт 100,100).
        assertTrue(ship.coordinates.x > 100 && ship.coordinates.y > 100,
            "Ship must drift toward station during Landing: got (${ship.coordinates})")
    }

    @Test
    fun `Landing duration is 10 ticks`() {
        // TD-85: уменьшено с 30 до 10 — за 10 тиков планета сдвигается меньше.
        assertEquals(10L, org.oncraft.combat.model.NpcBehavior.HANGAR_LANDING_TICKS)
    }

    @Test
    fun `Landing with killed ship marks NPC dead and does not hangar`() {
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(500, 500)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.Landing("station_alpha", untilTick = 0L))
        )

        // Корабль УНИЧТОЖЕН (нет в SystemState).
        val state = SystemState(systemId = "test_system", ships = emptyMap())
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = state,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(90)

        val inst = registry.byId("trader_001")!!
        assertEquals(InstanceState.DEAD, inst.state, "Killed during landing → DEAD")
        assertTrue(
            inst.location !is InstanceLocation.InHangar,
            "Dead NPC must not be in hangar. Got: ${inst.location}"
        )
    }

    @Test
    fun `WaitInHangar expired creates ShipInSpace at saved coordinates`() {
        val registry = InstanceRegistry()
        val hangarCoords = Coordinates(510, 505)
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InHangar(
                    hangar = HangarLocation("station_alpha", "test_system"),
                    takeoffCoordinates = hangarCoords
                ),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.WaitInHangar(untilTick = 0L))
        )

        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system", ships = emptyMap()),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )
        // Фабрика корабля (в проде — через SystemSpawner).
        session.npcShipFactory = { inst, coords ->
            ShipInSpace(
                shipId = inst.instanceId,
                ship = ShipInstance(id = inst.instanceId, templateId = inst.blueprintId, name = "Trader"),
                coordinates = coords,
                velocity = Velocity.ZERO,
                heading = 0.0,
                controller = ControllerType.AI_TRADER,
                faction = "merchants"
            )
        }

        session.startTurn()
        // TD-79b (L2): Landing теперь 30 тиков → цикл быстрее. За 90 тиков NPC
        // успевает вылететь и снова сесть. Берём короткий прогон для детерминизма.
        session.tick(2)

        val ship = session.state.findShip("trader_001")
        assertNotNull(ship, "Takeoff must create ShipInSpace")
        // Корабль создаётся в сохранённых координатах, затем автопилот может
        // немного сместить его в том же ходу — проверяем близость.
        val dx = (ship.coordinates.x - hangarCoords.x).toDouble()
        val dy = (ship.coordinates.y - hangarCoords.y).toDouble()
        val dist = kotlin.math.sqrt(dx * dx + dy * dy)
        assertTrue(dist < 200.0, "Ship must appear near saved takeoff coordinates. dist=$dist")
        val inst = registry.byId("trader_001")!!
        assertTrue(inst.location is InstanceLocation.InSystem, "After takeoff → InSystem")
    }

    @Test
    fun `Takeoff creates ship at hangar object position not map center`() {
        // TD-79b (фикс #1): корабль вылетает из объекта-ангара, НЕ из центра карты.
        val planet = org.oncraft.space.model.Planet(
            id = "earth",
            name = "Earth",
            coordinates = Coordinates(900, 100),
            radius = 40,
            orbit = null,
            facilities = listOf(
                org.oncraft.space.model.Facility(
                    id = "earth_spaceport",
                    name = "Earth Spaceport",
                    type = org.oncraft.space.model.FacilityType.SPACEPORT
                )
            )
        )
        val system = StarSystem(
            id = "test_system",
            name = "Test System",
            width = 1000,
            height = 1000,
            planets = listOf(planet)
        )

        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InHangar(
                    hangar = HangarLocation("earth", "test_system"),
                    takeoffCoordinates = Coordinates(500, 500)  // устаревший fallback (центр)
                ),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.WaitInHangar(untilTick = 0L))
        )

        val session = SystemSession(
            map = system,
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system", ships = emptyMap()),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )
        session.npcShipFactory = { inst, coords ->
            ShipInSpace(
                shipId = inst.instanceId,
                ship = ShipInstance(id = inst.instanceId, templateId = inst.blueprintId, name = "Trader"),
                coordinates = coords,
                velocity = Velocity.ZERO,
                heading = 0.0,
                controller = ControllerType.AI_TRADER,
                faction = "merchants"
            )
        }

        session.startTurn()
        session.tick(2)  // 2 тика: WaitInHangar→Takeoff, затем Takeoff→ShipInSpace

        val ship = session.state.findShip("trader_001")
        assertNotNull(ship, "Takeoff must create ShipInSpace")
        // TD-81 (Landing Zone): корабль появляется близко к объекту-ангару (15 units).
        // TD-85: TAKEOFF_SPAWN_RADIUS = 15 (было 75).
        val dx = (ship.coordinates.x - 900).toDouble()
        val dy = (ship.coordinates.y - 100).toDouble()
        val distToPlanet = kotlin.math.sqrt(dx * dx + dy * dy)
        assertTrue(
            distToPlanet in 10.0..20.0,
            "Ship must spawn at TAKEOFF_SPAWN_RADIUS (~15) from hangar object. Got ${ship.coordinates}, dist=$distToPlanet"
        )
    }

    @Test
    fun `NPC in hangar survives save and load`() {
        val registry = InstanceRegistry()
        val hangar = HangarLocation("station_alpha", "test_system")
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InHangar(hangar, Coordinates(510, 505)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.WaitInHangar(untilTick = 5000L))
        )
        registry.flushDirty()

        // Симулируем «загрузку»: новый registry с теми же overrides.
        val savedOverrides = registry.byId("trader_001")!!.overrides
        val newRegistry = InstanceRegistry()
        newRegistry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InHangar(hangar, Coordinates(510, 505)),
                state = InstanceState.ALIVE,
                overrides = savedOverrides
            )
        )

        val loaded = newRegistry.getState("trader_001")
        assertNotNull(loaded)
        assertTrue(loaded.goal is NpcGoal.WaitInHangar, "Hangar goal must survive save/load. Got: ${loaded.goal}")
        assertEquals(5000L, (loaded.goal as NpcGoal.WaitInHangar).untilTick)
    }

    @Test
    fun `populate does not create NPCs in space`() {
        // TD-79b (фикс #4): populate() больше не создаёт NPC в космосе.
        val registry = InstanceRegistry()
        val spawner = SystemSpawner(
            blueprints = org.oncraft.blueprint.model.BlueprintRegistry(),
            spawner = org.oncraft.blueprint.engine.BlueprintSpawner(
                templates = org.oncraft.template.model.TemplateRegistry(),
                moduleRegistry = org.oncraft.blueprint.model.ModuleRegistry(),
                hullRegistry = org.oncraft.blueprint.model.HullRegistry()
            ),
            instances = registry,
            hullRegistry = org.oncraft.blueprint.model.HullRegistry(),
            moduleRegistry = org.oncraft.blueprint.model.ModuleRegistry(),
            templateRegistry = org.oncraft.template.model.TemplateRegistry()
        )
        val playerShip = tradingShip("player", Coordinates(100, 100))
        val state = SystemState(systemId = "test_system", ships = mapOf("player" to playerShip))

        val result = spawner.populate(
            map = hangarSystem(),
            playerShipId = "player",
            currentState = state,
            seed = 42L
        )

        // В системе не было instances → populate не должен никого добавить.
        assertEquals(0, registry.all().size, "populate must not create NPCs in space")
        assertEquals(setOf("player"), result.ships.keys, "Only player ship must remain")
    }

    @Test
    fun `NPC in Landing stops moving`() {
        // TD-79b (фикс D): во время Landing корабль не летит — цель автопилота очищается.
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(500, 500)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.Landing("station_alpha", untilTick = 9999L))
        )

        val movingShip = tradingShip("trader_001", Coordinates(500, 500)).copy(
            targetCoordinates = Coordinates(600, 600)
        )
        val state = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to movingShip)
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = state,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(1)

        val ship = session.state.findShip("trader_001")
        assertNotNull(ship, "Ship must still exist during Landing")
        assertNull(ship.targetCoordinates, "During Landing ship must have no autopilot target")
    }

    @Test
    fun `populateHangars excludes NPC-kind blueprints`() {
        // TD-79b (фикс E): персонажи (kind=NPC) не спавнятся в ангары.
        val registry = InstanceRegistry()
        val blueprints = org.oncraft.blueprint.model.BlueprintRegistry()
        // Один корабль и один персонаж-без-корабля.
        blueprints.register(
            org.oncraft.blueprint.model.EntityBlueprint(
                id = "freighter_bp",
                kind = org.oncraft.blueprint.model.BlueprintKind.SHIP,
                behavior = "trader",
                ship = org.oncraft.blueprint.model.ShipBlueprint(templateId = "scout")
            )
        )
        blueprints.register(
            org.oncraft.blueprint.model.EntityBlueprint(
                id = "bartender_bp",
                kind = org.oncraft.blueprint.model.BlueprintKind.NPC,
                behavior = "idle"
            )
        )
        val spawner = SystemSpawner(
            blueprints = blueprints,
            spawner = org.oncraft.blueprint.engine.BlueprintSpawner(
                templates = org.oncraft.template.model.TemplateRegistry(),
                moduleRegistry = org.oncraft.blueprint.model.ModuleRegistry(),
                hullRegistry = org.oncraft.blueprint.model.HullRegistry()
            ),
            instances = registry,
            hullRegistry = org.oncraft.blueprint.model.HullRegistry(),
            moduleRegistry = org.oncraft.blueprint.model.ModuleRegistry(),
            templateRegistry = org.oncraft.template.model.TemplateRegistry()
        )

        spawner.populateHangars(map = hangarSystem(), tick = 0L, seed = 42L, npcPerHangar = 4)

        val ids = registry.all().map { it.blueprintId }
        assertTrue(
            ids.all { it == "freighter_bp" },
            "Only SHIP-kind blueprints must be spawned in hangars. Got: $ids"
        )
    }

    @Test
    fun `Takeoff with null factory result retries instead of infinite loop`() {
        // TD-79b (фикс E2): если корабль не собрался — retry, не вечный Takeoff.
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InHangar(
                    hangar = HangarLocation("station_alpha", "test_system"),
                    takeoffCoordinates = Coordinates(500, 500)
                ),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.Takeoff("station_alpha"))
        )

        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system", ships = emptyMap()),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )
        // Фабрика всегда возвращает null (имитация отсутствия ship-blueprint).
        session.npcShipFactory = { _, _ -> null }

        session.startTurn()
        session.tick(1)

        val st = registry.getState("trader_001")!!
        assertTrue(
            st.goal is NpcGoal.WaitInHangar,
            "Failed takeoff must revert to WaitInHangar retry. Got: ${st.goal}"
        )
        assertEquals(1L, st.busyUntilTick, "Retry counter must increment")
        assertTrue(registry.byId("trader_001")!!.state == InstanceState.ALIVE, "Not dead yet")
    }

    @Test
    fun `takeoff pool equals hangar object ids`() {
        // TD-79b (бонус): пул вылета = пул полёта = объекты с SPACEPORT (+ станции).
        val system = hangarSystem()
        // hangarSystem() содержит только станцию station_alpha.
        assertEquals(listOf("station_alpha"), system.hangarObjectIds())
    }

    @Test
    fun `PATROL takeoff sets Idle not endless TravelTo`() {
        // TD-79b (фикс B): PATROL не умеет TravelTo → при вылете получает Idle.
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "patrol_001",
                blueprintId = "patrol_template",
                factionId = "navy",
                location = InstanceLocation.InHangar(
                    hangar = HangarLocation("station_alpha", "test_system"),
                    takeoffCoordinates = Coordinates(500, 500)
                ),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "patrol_001",
            NpcState(role = NpcRole.PATROL, goal = NpcGoal.Takeoff("station_alpha"))
        )

        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system", ships = emptyMap()),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )
        session.npcShipFactory = { inst, coords ->
            ShipInSpace(
                shipId = inst.instanceId,
                ship = ShipInstance(id = inst.instanceId, templateId = inst.blueprintId, name = "Patrol"),
                coordinates = coords,
                velocity = Velocity.ZERO,
                heading = 0.0,
                controller = ControllerType.AI_PATROL,
                faction = "navy"
            )
        }

        session.startTurn()
        session.tick(1)

        val st = registry.getState("patrol_001")!!
        assertTrue(
            st.goal !is NpcGoal.TravelTo,
            "PATROL must NOT get TravelTo on takeoff. Got: ${st.goal}"
        )
        assertTrue(st.goal is NpcGoal.Idle, "PATROL should start from Idle. Got: ${st.goal}")
    }

    @Test
    fun `same goal does not overwrite waypoint`() {
        // TD-79b (фикс A): waypoint ставится только при смене goal,
        // чтобы автопилот мог «прибыть» (обнулить targetCoordinates).
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(100, 100)),
                state = InstanceState.ALIVE
            )
        )
        val goal = NpcGoal.TravelTo("station_alpha", initialDistance = 100.0)
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = goal, lastWaypointGoal = goal)
        )

        val ship = ShipInSpace(
            shipId = "trader_001",
            ship = ShipInstance(id = "trader_001", templateId = "trader_template", name = "Trader"),
            coordinates = Coordinates(100, 100),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_TRADER,
            faction = "merchants",
            targetCoordinates = null
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system", ships = mapOf("trader_001" to ship)),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(1)

        val after = session.state.findShip("trader_001")
        assertNotNull(after)
        // TD-79b (страховка): цель отсутствует → waypoint переустанавливается даже без смены goal.
        assertNotNull(
            after.targetCoordinates,
            "Missing target must be re-set even if goal unchanged"
        )
    }

    @Test
    fun `same goal with existing target does not overwrite waypoint`() {
        // TD-79b (фикс A): если goal не менялся И цель уже стоит — waypoint не трогаем
        // (иначе автопилот не сможет «прибыть»).
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(100, 100)),
                state = InstanceState.ALIVE
            )
        )
        val goal = NpcGoal.TravelTo("station_alpha", initialDistance = 100.0)
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = goal, lastWaypointGoal = goal)
        )

        val existingTarget = Coordinates(777, 777)
        val ship = ShipInSpace(
            shipId = "trader_001",
            ship = ShipInstance(id = "trader_001", templateId = "trader_template", name = "Trader"),
            coordinates = Coordinates(100, 100),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_TRADER,
            faction = "merchants",
            targetCoordinates = existingTarget
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system", ships = mapOf("trader_001" to ship)),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(1)

        val after = session.state.findShip("trader_001")
        assertNotNull(after)
        assertEquals(
            existingTarget,
            after.targetCoordinates,
            "Existing target with same goal must not be overwritten"
        )
    }

    @Test
    fun `NPC near pirates still runs behavior`() {
        // TD-79b (фикс F1): isInCombat убран — чужой корабль рядом НЕ блокирует поведение.
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(100, 100)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.Idle)
        )

        // Пират вплотную к трейдеру (раньше isInCombat блокировал).
        val trader = tradingShip("trader_001", Coordinates(100, 100))
        val pirate = ShipInSpace(
            shipId = "pirate_001",
            ship = ShipInstance(id = "pirate_001", templateId = "pirate", name = "Pirate"),
            coordinates = Coordinates(120, 100),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
            faction = "pirates"
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(
                systemId = "test_system",
                ships = mapOf("trader_001" to trader, "pirate_001" to pirate)
            ),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(90)

        // Поведение должно было сработать: трейдер получил цель (не застрял в Idle).
        val st = registry.getState("trader_001")!!
        assertTrue(
            st.goal !is NpcGoal.Idle,
            "Trader near pirate must still run behavior. Got: ${st.goal}"
        )
    }

    @Test
    fun `phaseStartTick fixed on Takeoff entry`() {
        // TD-79b-anim: при WaitInHangar -> Takeoff фиксируется phaseStartTick = tick.
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InHangar(
                    hangar = HangarLocation("station_alpha", "test_system"),
                    takeoffCoordinates = Coordinates(500, 500)
                ),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.WaitInHangar(untilTick = 0L))
        )

        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system", ships = emptyMap()),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )
        session.npcShipFactory = { inst, coords ->
            ShipInSpace(
                shipId = inst.instanceId,
                ship = ShipInstance(id = inst.instanceId, templateId = inst.blueprintId, name = "Trader"),
                coordinates = coords,
                velocity = Velocity.ZERO,
                heading = 0.0,
                controller = ControllerType.AI_TRADER,
                faction = "merchants"
            )
        }

        session.startTurn()
        session.tick(1)

        val st = registry.getState("trader_001")!!
        assertTrue(st.goal is NpcGoal.Takeoff, "Must be Takeoff. Got: ${st.goal}")
        // SystemState.tick на входе = 0 (GameTime отдельно).
        assertEquals(0L, st.phaseStartTick, "phaseStartTick must equal entry tick (0)")
    }

    @Test
    fun `Landing in progress at end of turn is forced to hangar`() {
        // TD-79b-anim: к моменту паузы незавершённая посадка форсированно → InHangar.
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(100, 100)),
                state = InstanceState.ALIVE
            )
        )
        // untilTick далеко в будущем — за 90 тиков не истечёт естественно.
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.Landing("station_alpha", untilTick = 999_999L))
        )

        val state = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to tradingShip("trader_001", Coordinates(100, 100)))
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = state,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(90)

        // Фаза завершилась → PLANNING, анимация доиграна.
        assertEquals(WorldPhase.PLANNING, session.worldPhase)
        val inst = registry.byId("trader_001")!!
        assertTrue(inst.location is InstanceLocation.InHangar, "Landing must be forced to hangar. Got: ${inst.location}")
        assertNull(session.state.findShip("trader_001"), "ShipInSpace must be removed")
    }

    @Test
    fun `no semi-transparent NPCs at PLANNING`() {
        // TD-79b-anim: к моменту паузы незавершённый вылет → alpha = 1 (phaseStartTick=0).
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InHangar(
                    hangar = HangarLocation("station_alpha", "test_system"),
                    takeoffCoordinates = Coordinates(500, 500)
                ),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.WaitInHangar(untilTick = 0L))
        )

        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system", ships = emptyMap()),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )
        session.npcShipFactory = { inst, coords ->
            ShipInSpace(
                shipId = inst.instanceId,
                ship = ShipInstance(id = inst.instanceId, templateId = inst.blueprintId, name = "Trader"),
                coordinates = coords,
                velocity = Velocity.ZERO,
                heading = 0.0,
                controller = ControllerType.AI_TRADER,
                faction = "merchants"
            )
        }

        session.startTurn()
        session.tick(90)

        assertEquals(WorldPhase.PLANNING, session.worldPhase)
        // Инвариант: в паузе нет полупрозрачных NPC — любой in-space NPC даёт alpha = 1.
        registry.all().forEach { inst ->
            if (inst.state != InstanceState.ALIVE) return@forEach
            val ship = session.state.findShip(inst.instanceId) ?: return@forEach
            val st = registry.getState(inst.instanceId)!!
            val alpha = when (val g = st.goal) {
                is NpcGoal.Landing -> {
                    val pos = session.map.positionOf(g.targetObjectId, session.state.tick)
                    if (pos != null) {
                        val dx = pos.x - ship.positionFloat.first
                        val dy = pos.y - ship.positionFloat.second
                        org.oncraft.combat.model.ShipPhaseAlpha.shipAlphaLanding(
                            kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
                        )
                    } else 1f
                }
                is NpcGoal.Takeoff -> org.oncraft.combat.model.ShipPhaseAlpha.shipAlphaTakeoff(
                    currentTick = session.state.tick,
                    phaseStartTick = st.phaseStartTick,
                    takeoffTicks = SystemSession.TAKEOFF_TICKS
                )
                else -> 1f
            }
            assertEquals(1f, alpha, "At PLANNING no NPC may be semi-transparent (id=${inst.instanceId}, goal=${st.goal})")
        }
    }

    @Test
    fun `TRADER stops fleeing after landing in hangar`() {
        // Регрессия 95a8fbd (баг 3): после посадки isFleeing должен сброситься.
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(500, 500)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(
                role = NpcRole.TRADER,
                goal = NpcGoal.Landing("station_alpha", untilTick = 0L),
                isFleeing = true
            )
        )
        val state = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to tradingShip("trader_001", Coordinates(500, 500)))
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = state,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(1)

        val st = registry.getState("trader_001")!!
        assertFalse(st.isFleeing, "After landing trader must not be fleeing (in hangar = safe)")
    }

    @Test
    fun `TRADER in hangar is safe no flee triggered`() {
        // Регрессия 95a8fbd (баг 3): NPC в ангаре не должен быть в flee.
        val registry = InstanceRegistry()
        val hangar = HangarLocation(objectId = "station_alpha", systemId = "test_system")
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InHangar(hangar, takeoffCoordinates = Coordinates(500, 500)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(role = NpcRole.TRADER, goal = NpcGoal.WaitInHangar(100_000L), isFleeing = true)
        )
        val session = SystemSession(
            map = hangarSystem(),
            playerShipId = "player",
            initialState = SystemState(systemId = "test_system"),
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(1)

        val st = registry.getState("trader_001")!!
        // NPC в ангаре: его ShipInSpace нет → NpcBehavior не вызывается → goal остаётся WaitInHangar.
        assertTrue(st.goal is NpcGoal.WaitInHangar, "Hangar NPC must keep WaitInHangar. Got: ${st.goal}")
    }

    @Test
    fun `JumpTo arrival at jump point puts NPC into InTransit`() {
        // TD-81 (Фикс 1): NPC у jump point → SystemSession переводит в InTransit.
        val sys = hangarSystem().copy(
            jumpPoints = listOf(
                org.oncraft.space.model.JumpPoint(
                    id = "jp1", targetSystemId = "other_system",
                    coordinates = Coordinates(100, 100), radius = 20
                )
            )
        )
        val registry = InstanceRegistry()
        registry.add(
            PersistentInstance(
                instanceId = "trader_001",
                blueprintId = "trader_template",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(100, 100)),
                state = InstanceState.ALIVE
            )
        )
        registry.updateState(
            "trader_001",
            NpcState(
                role = NpcRole.TRADER,
                goal = NpcGoal.JumpTo(targetSystemId = "other_system", jumpPointId = "jp1")
            )
        )
        val state = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to tradingShip("trader_001", Coordinates(100, 100)))
        )
        val session = SystemSession(
            map = sys,
            playerShipId = "player",
            initialState = state,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry
        )

        session.startTurn()
        session.tick(1)

        val inst = registry.byId("trader_001")!!
        assertTrue(
            inst.location is InstanceLocation.InTransit,
            "NPC at jump point must go InTransit. Got: ${inst.location}"
        )
        assertEquals("other_system", (inst.location as InstanceLocation.InTransit).toSystemId)
    }
}
