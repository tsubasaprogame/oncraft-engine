package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BridgeRuntimeTest {
    @Test
    fun `bridge mapping and command gate preserve deterministic domain run`() {
        // Arrange
        val direct = session()
        val bridged = session()
        val server = RenderTcpServer(0) { null }
        val gate = CommandGate()
        val runtime = BridgeRuntime(bridged, SnapshotMapper(), gate, server)

        try {
            // Act
            direct.startTurn()
            direct.tick(1)
            gate.submit(RenderCommand(commandId = "turn", kind = RenderCommandKind.START_TURN))
            runtime.drainCommands()
            bridged.tick(1)
            runtime.publishSnapshot()

            // Assert
            assertEquals(direct.state, bridged.state)
            assertEquals(direct.gameTime, bridged.gameTime)
            assertEquals(direct.commandLog.snapshot(), bridged.commandLog.snapshot())
        } finally {
            server.close()
        }
    }

    @Test
    fun `runtime publishes successive snapshots and drained acknowledgements`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(session, SnapshotMapper(), gate, server)
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

                // Act
                runtime.publishSnapshot()
                val first = RenderJson.decodeServerMessage(reader.readLine())
                val pending = gate.submit(RenderCommand(commandId = "turn", kind = RenderCommandKind.START_TURN))
                runtime.drainCommands()
                val ack = RenderJson.decodeServerMessage(reader.readLine())
                session.tick(1)
                runtime.publishSnapshot()
                val second = RenderJson.decodeServerMessage(reader.readLine())

                // Assert
                assertEquals(1, assertIs<RenderSnapshot>(first).sequence)
                assertNull(pending)
                assertTrue(assertIs<CommandAck>(ack).accepted)
                assertEquals(2, assertIs<RenderSnapshot>(second).sequence)
                assertEquals(1, second.tick)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `runtime applies benchmark load before publishing`() {
        // Arrange
        val session = session()
        val gate = CommandGate()
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        val runtime = BridgeRuntime(
            session,
            SnapshotMapper(),
            gate,
            server,
            snapshotTransform = { BenchmarkScene.withShipCount(it, 30) },
        )
        try {
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

                // Act
                runtime.publishSnapshot()
                val published = RenderJson.decodeServerMessage(reader.readLine())

                // Assert
                assertEquals(30, assertIs<RenderSnapshot>(published).ships.size)
                assertEquals(1, session.state.ships.size)
            }
        } finally {
            server.close()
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
