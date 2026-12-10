package org.oncraft.net.render

import org.junit.jupiter.api.Test
import org.oncraft.net.NetCommand
import org.oncraft.net.mode.NetworkClient
import org.oncraft.net.mode.NetworkHost
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NetRenderIntegrationTest {

    @Test
    fun `network snapshots are served as render snapshots over tcp`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val bridge = NetRenderBridge(port = 0)
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            bridge.start()
            assertTrue(
                await(5_000L) {
                    client.poll()
                    host.poll()
                    client.ready && host.readyPlayerIds == listOf("player-1")
                },
                "handshake did not complete",
            )

            var lastTick = 0L
            repeat(12) {
                client.sendInput(
                    listOf(
                        NetCommand("thrust", mapOf("amount" to "1")),
                        NetCommand("turn", mapOf("amount" to "0.5")),
                    ),
                ).getOrThrow()
                assertTrue(
                    await(5_000L) {
                        host.poll()
                        host.pendingInputCount >= 1
                    },
                    "input did not arrive",
                )
                val report = host.tick().getOrThrow()
                assertTrue(
                    await(5_000L) {
                        client.poll()
                        client.latestSnapshot?.tick == report.tick
                    },
                    "snapshot tick ${report.tick} did not reach the client",
                )
                val networkSnapshot = assertNotNull(client.latestSnapshot)
                val render = assertNotNull(
                    NetRenderMapper.map(
                        NetWorldStateCodec.parse(networkSnapshot),
                        client.playerId,
                    ),
                )
                bridge.publish(render)
                lastTick = report.tick
            }

            Socket("127.0.0.1", bridge.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(
                    InputStreamReader(socket.getInputStream(), Charsets.UTF_8),
                )
                val snapshot = readSnapshot(reader, lastTick)
                assertEquals(NetRenderMapper.SYSTEM_ID, snapshot.systemId)
                assertEquals(1, snapshot.entities.size)
                val entity = snapshot.entities.single()
                assertEquals("net-player-player-1", entity.id)
                assertTrue(entity.position.x > 0.0, "thrust must move the player: ${entity.position}")
                assertEquals(NetRenderMapper.ENTITY_HEIGHT, entity.position.y)
                val camera = assertNotNull(snapshot.camera)
                assertEquals(RenderCameraMode.CHASE, camera.mode)
                assertEquals(entity.id, camera.targetId)
                assertEquals(NetRenderMapper.CAMERA_DISTANCE, camera.distance)
                assertEquals(NetRenderMapper.CAMERA_HEIGHT, camera.height)
            }
        } finally {
            client.close()
            bridge.close()
            host.close()
        }
    }

    @Test
    fun `render commands are rejected without touching the host world`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val bridge = NetRenderBridge(port = 0)
        try {
            bridge.start()
            Socket("127.0.0.1", bridge.localPort).use { socket ->
                socket.soTimeout = 5_000
                val command = org.oncraft.render.api.RenderCommand(
                    commandId = "cmd-1",
                    kind = org.oncraft.render.api.RenderCommandKind.START_TURN,
                )
                socket.getOutputStream().write(
                    "${RenderJson.encode(command)}\n".toByteArray(Charsets.UTF_8),
                )
                socket.getOutputStream().flush()
                val reader = BufferedReader(
                    InputStreamReader(socket.getInputStream(), Charsets.UTF_8),
                )
                val ack = when (val message = RenderJson.decodeServerMessage(reader.readLine())) {
                    is org.oncraft.render.api.CommandAck -> message
                    else -> error("expected a CommandAck, got $message")
                }
                assertEquals("cmd-1", ack.commandId)
                assertEquals(false, ack.accepted)
                assertEquals(NetRenderBridge.READ_ONLY_CODE, ack.code)
                assertTrue(
                    host.worldSnapshot().players.isEmpty(),
                    "read-only render commands must not mutate the host world",
                )
            }
        } finally {
            bridge.close()
            host.close()
        }
    }

    private fun readSnapshot(reader: BufferedReader, minTick: Long): RenderSnapshot {
        while (true) {
            val line = reader.readLine() ?: error("server closed before snapshot tick >= $minTick")
            when (val message = RenderJson.decodeServerMessage(line)) {
                is RenderSnapshot -> if (message.tick >= minTick) return message
                else -> Unit
            }
        }
    }

    private fun await(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(1)
        }
        return condition()
    }
}
