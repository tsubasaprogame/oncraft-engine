package org.oncraft.render.api

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class RenderJsonTest {
    @Test
    fun `snapshot survives json round trip`() {
        // Arrange
        val snapshot = RenderSnapshot(
            sequence = 4,
            tick = 120,
            systemId = "sol",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = listOf(
                RenderShip(
                    "player", true, RenderPoint(1f, 2f), 45.0, 2.0,
                    90, 100, 20, 30, "scout",
                    listOf(RenderModuleState(0, "laser_mk1", true, 100)),
                ),
                RenderShip(
                    "npc", false, RenderPoint(8f, 9f), 90.0, 1.0,
                    50, 50, 0, 0, "trader", emptyList(),
                ),
            ),
            bodies = listOf(
                RenderBody("earth", RenderBodyKind.PLANET, RenderPoint(30f, 40f), 5f, "rocky"),
                RenderBody("station", RenderBodyKind.STATION, RenderPoint(10f, 10f), 2f, "station"),
            ),
        )

        // Act
        val restored = RenderJson.decodeServerMessage(RenderJson.encode(snapshot))

        // Assert
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(listOf("player", "npc"), restored.ships.map { it.id })
    }

    @Test
    fun `command and acknowledgement survive json round trip`() {
        // Arrange
        val command = RenderCommand(commandId = "cmd-1", kind = RenderCommandKind.SET_AUTOPILOT, x = 20, y = 30)
        val ack = CommandAck(commandId = "cmd-1", accepted = true)

        // Act
        val restoredCommand = RenderJson.decodeCommand(RenderJson.encode(command))
        val restoredAck = RenderJson.decodeServerMessage(RenderJson.encode(ack))

        // Assert
        assertEquals(command, restoredCommand)
        assertEquals(ack, restoredAck)
    }

    @Test
    fun `protocol errors decode and invalid message directions are rejected`() {
        // Arrange
        val error = RenderProtocolError(code = "INVALID_MESSAGE", message = "Rejected")
        val command = RenderCommand(commandId = "cmd-2", kind = RenderCommandKind.START_TURN)
        val wrongCommandType = RenderJson.encode(command)
            .replace(RenderMessageType.COMMAND.name, RenderMessageType.SNAPSHOT.name)

        // Act / Assert
        assertEquals(error, RenderJson.decodeServerMessage(RenderJson.encode(error)))
        assertFailsWith<IllegalArgumentException> { RenderJson.decodeCommand(wrongCommandType) }
        assertFailsWith<IllegalArgumentException> { RenderJson.decodeServerMessage("{}") }
        assertFailsWith<IllegalArgumentException> {
            RenderJson.decodeServerMessage(RenderJson.encode(command))
        }
    }
}
