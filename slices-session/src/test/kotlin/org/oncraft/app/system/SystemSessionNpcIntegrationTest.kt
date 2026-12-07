package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.*
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * TD-78 Step 5: интеграционный тест NPC AI в SystemSession.tick()
 */
class SystemSessionNpcIntegrationTest {

    @Test
    fun `trader NPC updates goal and moves toward station during tick`() {
        // Given: система со станцией
        val station = org.oncraft.space.model.StationLocation(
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

        // Given: NPC трейдер в системе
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

        // Given: InstanceRegistry с NPC трейдером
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

        // Given: SystemSession
        val session = SystemSession(
            map = starSystem,
            playerShipId = "player_ship",
            initialState = systemState,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry,
            eventBus = null
        )

        // When: начинаем ход (фаза RESOLVING) и выполняем 10 тиков
        session.startTurn()
        session.tick(10)

        // Then: корабль получил цель (waypoint к станции)
        val updatedShip = session.state.findShip("trader_001")
        assertNotNull(updatedShip, "Ship should still exist")
        
        // Цель должна быть установлена (NpcNavigator выбрал waypoint)
        val hasTarget = updatedShip.targetCoordinates != null
        assertTrue(hasTarget, "NPC should have a target after tick")

        // Then: состояние NPC обновилось и flush прошёл
        val finalNpcState = registry.getState("trader_001")
        assertNotNull(finalNpcState, "NPC state should exist")
        
        // Цель должна измениться с Idle на TravelTo или DockAt
        assertTrue(
            finalNpcState.goal is NpcGoal.TravelTo || finalNpcState.goal is NpcGoal.DockAt,
            "Trader goal should transition from Idle. Got: ${finalNpcState.goal}"
        )
    }
}
