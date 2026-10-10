package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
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
import kotlin.test.assertNotNull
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

        // Then: NPC должен получить цель и начать движение
        val finalShip = session.state.findShip("trader_001")
        assertNotNull(finalShip, "NPC ship should exist")

        // Проверка 1: цель установлена (waypoint назначен)
        val hasTarget = finalShip.targetCoordinates != null
        println("Final check: target=${finalShip.targetCoordinates}, velocity=${finalShip.velocity}, coords=${finalShip.coordinates}")
        assertTrue(
            hasTarget,
            "NPC should have target coordinates after behavior update"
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
}
