package org.oncraft.template

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TemplateServerTest {

    @Test
    fun `fake tcp client receives the initial template snapshot`() {
        val simulation = TemplateSimulation.new()
        TemplateServer(port = 0, simulation = simulation).use { server ->
            server.start()
            Socket("127.0.0.1", server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val snapshot = readSnapshot(reader)

                assertEquals(TemplateScene.SYSTEM_ID, snapshot.systemId)
                assertEquals(0L, snapshot.tick)
                assertEquals(1L, snapshot.sequence)
                assertTrue(snapshot.entities.isNotEmpty())
                assertEquals(TemplateScene.PLAYER_ID, snapshot.entities.last().id)
                assertEquals(
                    EXPECTED_INITIAL_IDS,
                    snapshot.entities.map { it.id },
                )

                val camera = assertNotNull(snapshot.camera)
                assertEquals(RenderCameraMode.CHASE, camera.mode)
                assertEquals(TemplateScene.PLAYER_ID, camera.targetId)

                val command = RenderCommand(
                    schemaVersion = RENDER_SCHEMA_VERSION,
                    commandId = "template-input-1",
                    kind = RenderCommandKind.START_TURN,
                )
                val output = socket.getOutputStream()
                output.write("${RenderJson.encode(command)}\n".toByteArray(Charsets.UTF_8))
                output.flush()

                val ack = readAck(reader, "template-input-1")
                assertFalse(ack.accepted)
                assertEquals("TEMPLATE_READ_ONLY", ack.code)
            }
        }
    }

    private fun readSnapshot(reader: BufferedReader): RenderSnapshot {
        while (true) {
            val line = reader.readLine() ?: error("server closed before the initial snapshot")
            when (val message = RenderJson.decodeServerMessage(line)) {
                is RenderSnapshot -> return message
                else -> Unit
            }
        }
    }

    private fun readAck(reader: BufferedReader, commandId: String): CommandAck {
        while (true) {
            val line = reader.readLine() ?: error("server closed before ack $commandId")
            when (val message = RenderJson.decodeServerMessage(line)) {
                is CommandAck -> if (message.commandId == commandId) return message
                else -> Unit
            }
        }
    }

    private companion object {
        val EXPECTED_INITIAL_IDS: List<String> = buildList {
            add(TemplateScene.ARENA_FLOOR_ID)
            for (index in 0 until TemplateScene.ARENA_MARKER_COUNT) {
                add(TemplateScene.ARENA_MARKER_ID_PREFIX + index.toString().padStart(2, '0'))
            }
            add(TemplateScene.PICKUP_ID_PREFIX + "1")
            add(TemplateScene.PICKUP_ID_PREFIX + "2")
            add(TemplateScene.PICKUP_ID_PREFIX + "3")
            add(TemplateScene.PLAYER_ID)
        }
    }
}
