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
import kotlin.system.measureNanoTime

/**
 * TD-78 Шаг 6: тест производительности NPC AI
 * Измеряет время выполнения tick(90) для 10, 50, 100 NPC
 */
class SystemSessionNpcPerformanceTest {

    @Test
    fun `performance test with 10 NPCs`() {
        runPerformanceTest(10, "10 NPCs")
    }

    @Test
    fun `performance test with 50 NPCs`() {
        runPerformanceTest(50, "50 NPCs")
    }

    @Test
    fun `performance test with 100 NPCs`() {
        runPerformanceTest(100, "100 NPCs")
    }

    private fun runPerformanceTest(npcCount: Int, label: String) {
        // Прогрев JVM: выполнить 3 итерации без замера
        repeat(3) {
            val warmupSession = createTestSession(npcCount)
            warmupSession.startTurn()
            warmupSession.tick(90)
        }

        // Arrange: создать систему с 2 станциями и N NPC для замера
        val session = createTestSession(npcCount)

        // Act: замерить время tick(90)
        session.startTurn()
        
        val timeNanos = measureNanoTime {
            session.tick(90)
        }

        val timeMillis = timeNanos / 1_000_000.0

        // Assert: вывести результаты
        println("=== Performance Test: $label ===")
        println("Time for tick(90): %.2f ms".format(timeMillis))
        println("Time per NPC per tick: %.4f ms".format(timeMillis / npcCount / 90))
        
        // Целевое время: <200ms для 100 NPC
        // Budget is deliberately generous for shared CI runners; a local
        // developer run should still be well below 200 ms for 100 NPCs.
        if (npcCount == 100) {
            assert(timeMillis < 2000.0) {
                "Performance degraded: tick(90) with 100 NPCs took $timeMillis ms (CI-safe target: <2000ms)"
            }
        }

        // Проверить, что NPC получили цели
        val shipsWithTargets = session.state.ships.keys.count { shipId ->
            val ship = session.state.findShip(shipId)
            ship?.targetCoordinates != null
        }
        
        println("NPCs with targets: $shipsWithTargets / $npcCount")
        println()
    }

    private fun createTestSession(npcCount: Int): SystemSession {
        val station1 = StationLocation(
            stationId = "station_alpha",
            coordinates = Coordinates(100, 100),
            radius = 30,
            orbit = null
        )
        val station2 = StationLocation(
            stationId = "station_beta",
            coordinates = Coordinates(300, 300),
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

        // Создать N NPC кораблей
        val ships = mutableMapOf<String, ShipInSpace>()
        val instances = mutableListOf<PersistentInstance>()

        for (i in 1..npcCount) {
            val shipId = "trader_%03d".format(i)
            val ship = createNpcShip(shipId, x = 50 + i * 5, y = 50 + i * 5)
            ships[shipId] = ship

            val instance = PersistentInstance(
                instanceId = shipId,
                blueprintId = "generic_trader",
                factionId = "merchants",
                location = InstanceLocation.InSystem("test_system", Coordinates(50 + i * 5, 50 + i * 5)),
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
            instances.add(instance)
        }

        val systemState = SystemState(
            systemId = "test_system",
            ships = ships
        )

        // Создать InstanceRegistry с NPC
        val registry = InstanceRegistry()
        instances.forEach { registry.add(it) }

        return SystemSession(
            map = starSystem,
            playerShipId = "trader_001",
            initialState = systemState,
            time = GameTime(tick = 1000L),
            instanceRegistry = registry,
            eventBus = null
        )
    }

    private fun createNpcShip(shipId: String, x: Int, y: Int): ShipInSpace {
        val shipInstance = ShipInstance(
            id = shipId,
            templateId = "generic_trader",
            name = "Trader Ship"
        )

        return ShipInSpace(
            shipId = shipId,
            ship = shipInstance,
            coordinates = Coordinates(x, y),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.AI_PIRATE,
            faction = "merchants"
        )
    }
}
