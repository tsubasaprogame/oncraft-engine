package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClientSessionRegistryTest {
    @Test
    fun `two real clients keep independent inventories and transfer without duplication`() = runBlocking {
        val root = PlayerEngine(
            "player-1",
            PlayerState.Active(
                playerId = "player-1",
                name = "Рейнджер",
                inventory = Inventory.EMPTY.add(ItemInstance.stack("iron-1", "iron", 5)),
            ),
        )
        val players = ConnectedPlayerRegistry()
        val rootGate = CommandGate(itemTransferBoundary = ItemTransferBoundary(root, players = players))
        val registry = ClientSessionRegistry(root, rootGate, players)
        val disconnected = CountDownLatch(1)
        val server = RenderTcpServer(
            port = 0,
            onCommand = { null },
            multiClient = true,
            onClientCommand = registry::submit,
            onClientConnected = registry::connect,
            onClientDisconnected = { clientId ->
                registry.disconnect(clientId)
                disconnected.countDown()
            },
            snapshotForClient = registry::snapshotForClient,
        )
        val flight = flightSession()
        server.start()
        server.publish(snapshot())
        try {
            connect(server.localPort).use { first ->
                val initialRoot = first.readSnapshot()
                assertEquals("player-1", initialRoot.interaction?.player?.playerId)
                assertEquals(5, initialRoot.interaction?.inventory?.single()?.count)
                assertTrue(initialRoot.interaction?.tradePartners.orEmpty().isEmpty())

                connect(server.localPort).use { second ->
                    val initialSecondary = second.readSnapshot()
                    assertEquals("player-2", initialSecondary.interaction?.player?.playerId)
                    assertTrue(initialSecondary.interaction?.inventory.orEmpty().isEmpty())
                    assertEquals(listOf("player-1"), initialSecondary.interaction?.tradePartners?.map { it.playerId })

                    registry.refreshAndPublish(server)
                    val rootWithPartner = first.readSnapshot()
                    assertEquals(listOf("player-2"), rootWithPartner.interaction?.tradePartners?.map { it.playerId })

                    val transfer = RenderCommand(
                        commandId = "transfer-1",
                        kind = RenderCommandKind.TRANSFER_ITEM,
                        targetId = "player-2",
                        choiceId = "iron",
                        quantity = 2,
                    )
                    first.output.write(RenderJson.encode(transfer) + "\n")
                    val accepted = kotlinx.coroutines.withTimeout<CommandAck>(5_000) {
                        var drained = rootGate.drain(flight)
                        while (drained.isEmpty()) {
                            kotlinx.coroutines.delay(10)
                            drained = rootGate.drain(flight)
                        }
                        drained.single()
                    }
                    assertTrue(accepted.accepted, accepted.message)
                    server.sendAck(accepted)
                    registry.refreshAndPublish(server)

                    val networkAck = assertIs<CommandAck>(first.readMessage())
                    assertEquals("transfer-1", networkAck.commandId)
                    assertTrue(networkAck.accepted, networkAck.message)
                    assertEquals(3, first.readSnapshot().interaction?.inventory?.single()?.count)
                    assertEquals(2, second.readSnapshot().interaction?.inventory?.single()?.count)

                    first.output.write(RenderJson.encode(transfer) + "\n")
                    val duplicate = assertIs<CommandAck>(first.readMessage())
                    assertTrue(duplicate.accepted)
                    assertEquals("transfer-1", duplicate.commandId)
                    assertEquals(3, root.itemCount("iron"))
                    assertTrue(rootGate.drain(flight).isEmpty())

                    second.output.write(RenderJson.encode(RenderCommand(
                        commandId = "not-allowed",
                        kind = RenderCommandKind.START_TURN,
                    )) + "\n")
                    val rejected = assertIs<CommandAck>(second.readMessage())
                    assertEquals("COMMAND_NOT_ALLOWED", rejected.code)
                    assertTrue(registry.drainSecondary(flight, server).isEmpty())
                }
                assertTrue(disconnected.await(5, TimeUnit.SECONDS))
                registry.refreshAndPublish(server)
                assertTrue(first.readSnapshot().interaction?.tradePartners.orEmpty().isEmpty())
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `disconnected clients are rejected and root is reassigned only after all sessions close`() = runBlocking {
        val root = PlayerEngine(
            "player-1",
            PlayerState.Active(playerId = "player-1", name = "Рейнджер"),
        )
        val players = ConnectedPlayerRegistry()
        val registry = ClientSessionRegistry(root, CommandGate(), players)
        val command = RenderCommand(commandId = "offline", kind = RenderCommandKind.START_TURN)

        assertEquals("CLIENT_NOT_CONNECTED", registry.submit(99, command)?.code)
        assertNull(registry.snapshotForClient(snapshot(), 99).interaction)
        registry.disconnect(99)

        registry.connect(7)
        registry.connect(8)
        registry.disconnect(7)

        assertNull(players.find("player-1"))
        assertEquals("player-8", players.find("player-8")?.playerId)
        assertNull(registry.snapshotForClient(snapshot(), 7).interaction)
        assertEquals("player-8", registry.snapshotForClient(snapshot(), 8).interaction?.player?.playerId)

        registry.disconnect(8)
        registry.connect(9)

        assertEquals("player-1", registry.snapshotForClient(snapshot(), 9).interaction?.player?.playerId)
        assertEquals(listOf("player-1"), players.recipients().map { it.playerId })
    }

    private fun snapshot() = RenderSnapshot(
        sequence = 1,
        tick = 0,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(RenderShip(
            "player", true, org.oncraft.render.api.RenderPoint(1f, 2f),
            0.0, 0.0, 100, 100, 0, 0, "scout", emptyList(),
        )),
        bodies = emptyList(),
    )

    private fun flightSession(): SystemSession {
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

    private fun connect(port: Int): TestClient {
        val socket = Socket(InetAddress.getLoopbackAddress(), port)
        socket.soTimeout = 5_000
        return TestClient(socket)
    }

    private class TestClient(val socket: Socket) : AutoCloseable {
        val output = TestOutput(socket.getOutputStream())
        private val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

        fun readMessage() = RenderJson.decodeServerMessage(reader.readLine())
        fun readSnapshot() = assertIs<RenderSnapshot>(readMessage())
        override fun close() = socket.close()
    }

    private class TestOutput(private val output: OutputStream) {
        fun write(value: String) {
            output.write(value.toByteArray(Charsets.UTF_8))
            output.flush()
        }
    }
}
