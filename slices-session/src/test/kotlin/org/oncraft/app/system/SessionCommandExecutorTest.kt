package org.oncraft.app.system

import org.oncraft.entity.model.Coordinates
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ModuleDestroyedEvent
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.replay.log.CommandPayload
import org.oncraft.replay.model.CommandKind
import org.oncraft.replay.model.LoggedCommand
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionCommandExecutorTest {

    @Test
    fun `module destroyed marker validates without wear mutation or event publication`() {
        val bus = InMemoryEventBus()
        val published = mutableListOf<GameEvent>()
        bus.subscribe { published += it }
        val session = session(bus)
        val before = session.state
        val player = PlayerEngine(
            "player",
            PlayerState.Active(
                playerId = "player",
                inventory = Inventory.EMPTY.putInstalled(
                    ItemInstance.single("laser", "laser_mk1").copy(durability = 5)
                ),
            ),
        )
        val destroyed = ModuleDestroyedEvent(
            eventId = "destroyed-1",
            timestampMs = 100L,
            shipId = "player",
            moduleId = "laser_mk1",
            slotIndex = 3,
            tick = 9L,
        )

        val executed = SessionCommandExecutor(session).execute(
            LoggedCommand(
                tick = 9L,
                sequence = 0L,
                playerId = "player",
                kind = CommandKind.MODULE_DESTROYED,
                payload = CommandPayload.encode(destroyed),
            )
        )

        assertTrue(executed)
        assertEquals(before, session.state)
        assertEquals(
            5,
            kotlinx.coroutines.runBlocking {
                player.current().getOrThrow().inventory.find("laser")?.durability
            },
        )
        assertTrue(published.isEmpty())
    }

    @Test
    fun `module destroyed marker rejects malformed payloads without side effects`() {
        val bus = InMemoryEventBus()
        val published = mutableListOf<GameEvent>()
        bus.subscribe { published += it }
        val session = session(bus)
        val before = session.state
        val executor = SessionCommandExecutor(session)

        listOf("{}", "not-json", CommandPayload.UNENCODABLE).forEachIndexed { index, payload ->
            val executed = executor.execute(
                LoggedCommand(
                    tick = 9L,
                    sequence = index.toLong(),
                    playerId = "player",
                    kind = CommandKind.MODULE_DESTROYED,
                    payload = payload,
                )
            )
            assertFalse(executed, "payload must be rejected: $payload")
        }

        assertEquals(before, session.state)
        assertTrue(published.isEmpty())
    }

    private fun session(bus: InMemoryEventBus): SystemSession {
        val map = StarSystem(
            id = "system",
            name = "Test",
            description = "",
            starClass = "G",
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            width = 1000,
            height = 1000,
        )
        val ship = ShipInstance(id = "player", templateId = "hull_mk1")
        val state = SystemState(
            systemId = "system",
            ships = mapOf(
                "player" to ShipInSpace(
                    shipId = "player",
                    ship = ship,
                    coordinates = Coordinates(0, 0),
                    velocity = Velocity.ZERO,
                    heading = 0.0,
                    controller = ControllerType.PLAYER_MANUAL,
                    faction = "player",
                )
            ),
        )
        return SystemSession(map, "player", state, eventBus = bus)
    }
}
