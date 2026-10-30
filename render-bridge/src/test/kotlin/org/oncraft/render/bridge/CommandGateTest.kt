package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommandGateTest {
    @Test
    fun `start turn is applied once and completed duplicate gets same ack`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val command = RenderCommand(commandId = "turn-1", kind = RenderCommandKind.START_TURN)

        // Act
        val pending = gate.submit(command)
        val first = gate.drain(session)
        val duplicate = gate.submit(command)
        val second = gate.drain(session)

        // Assert
        assertNull(pending)
        assertEquals(1, first.size)
        assertTrue(first.single().accepted)
        assertEquals(first.single(), duplicate)
        assertTrue(second.isEmpty())
        assertEquals(WorldPhase.RESOLVING, session.worldPhase)
        assertEquals(1, session.commandLog.size())
    }

    @Test
    fun `autopilot command reaches player at tick boundary`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val command = RenderCommand(
            commandId = "move-1",
            kind = RenderCommandKind.SET_AUTOPILOT,
            x = 120,
            y = 240,
        )

        // Act
        assertNull(gate.submit(command))
        val beforeDrain = session.playerShip()?.targetCoordinates
        val acknowledgements = gate.drain(session)

        // Assert
        assertNull(beforeDrain)
        assertTrue(acknowledgements.single().accepted)
        assertEquals(Coordinates(120, 240), session.playerShip()?.targetCoordinates)
    }

    @Test
    fun `invalid and domain rejected commands do not mutate state`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val original = session.state
        val invalid = listOf(
            RenderCommand(schemaVersion = RENDER_SCHEMA_VERSION + 1, commandId = "version", kind = RenderCommandKind.START_TURN),
            RenderCommand(commandId = "", kind = RenderCommandKind.START_TURN),
            RenderCommand(commandId = "coordinates", kind = RenderCommandKind.SET_AUTOPILOT, x = 10),
            RenderCommand(commandId = "missing-x", kind = RenderCommandKind.SET_AUTOPILOT, y = 10),
        )

        // Act
        val validationAcks = invalid.map { assertNotNull(gate.submit(it)) }
        session.startTurn()
        val domainAck = gate.drain(session).let {
            gate.submit(RenderCommand(commandId = "turn-again", kind = RenderCommandKind.START_TURN))
            gate.drain(session).single()
        }

        // Assert
        assertEquals(
            listOf("INCOMPATIBLE_SCHEMA", "INVALID_COMMAND_ID", "INVALID_COORDINATES", "INVALID_COORDINATES"),
            validationAcks.map { it.code },
        )
        assertTrue(validationAcks.none(CommandAck::accepted))
        assertFalse(domainAck.accepted)
        assertEquals("DOMAIN_REJECTED", domainAck.code)
        assertEquals(original, session.state)
    }

    @Test
    fun `domain rejection without a message gets a stable fallback`() {
        // Arrange
        val realSession = session()
        val rejectingSession = object : FlightSession by realSession {
            override fun startTurn(): org.oncraft.core.errors.Result<SystemState> =
                org.oncraft.core.errors.Result.Failure(Throwable())
        }
        val gate = CommandGate()
        gate.submit(RenderCommand(commandId = "no-message", kind = RenderCommandKind.START_TURN))

        // Act
        val ack = gate.drain(rejectingSession).single()

        // Assert
        assertFalse(ack.accepted)
        assertEquals("Command rejected", ack.message)
    }

    @Test
    fun `duplicate while command is in flight is not applied twice`() {
        // Arrange
        val realSession = session()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blockingSession = object : FlightSession by realSession {
            override fun startTurn(): org.oncraft.core.errors.Result<SystemState> {
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                return realSession.startTurn()
            }
        }
        val gate = CommandGate()
        val command = RenderCommand(commandId = "slow-turn", kind = RenderCommandKind.START_TURN)
        assertNull(gate.submit(command))
        val executor = Executors.newSingleThreadExecutor()
        try {
            // Act
            val drained = executor.submit<List<CommandAck>> { gate.drain(blockingSession) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val duplicate = gate.submit(command)
            release.countDown()
            val result = drained.get(5, TimeUnit.SECONDS)

            // Assert
            assertEquals("ALREADY_PENDING", duplicate?.code)
            assertTrue(result.single().accepted)
            assertEquals(1, realSession.commandLog.size())
            assertEquals(result.single(), gate.submit(command))
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `concurrent duplicates produce one domain mutation`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val command = RenderCommand(commandId = "race", kind = RenderCommandKind.START_TURN)
        val workers = 8
        val ready = CountDownLatch(workers)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workers)
        try {
            val submissions = (1..workers).map {
                executor.submit<CommandAck?> {
                    ready.countDown()
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    gate.submit(command)
                }
            }

            // Act
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            val acknowledgements = submissions.map { it.get(5, TimeUnit.SECONDS) }
            val drained = gate.drain(session)

            // Assert
            assertEquals(1, acknowledgements.count { it == null })
            assertEquals(7, acknowledgements.count { it?.code == "ALREADY_PENDING" })
            assertEquals(1, drained.size)
            assertEquals(1, session.commandLog.size())
        } finally {
            executor.shutdownNow()
        }
    }

    private fun session(): SystemSession {
        val ship = ShipInSpace(
            shipId = "player",
            ship = ShipInstance(id = "player", templateId = "scout"),
            coordinates = Coordinates(10, 20),
        )
        return SystemSession(
            map = StarSystem(id = "sol"),
            playerShipId = ship.shipId,
            initialState = SystemState("sol", mapOf(ship.shipId to ship)),
        )
    }
}
