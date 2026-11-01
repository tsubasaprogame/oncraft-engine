package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PendingCommandQueueTest {
    @Test
    fun `queue evicts oldest pending command and drains acknowledged remainder`() {
        val queue = PendingCommandQueue(retention = 2)
        val commands = listOf("first", "second", "third").map {
            RenderCommand(commandId = it, kind = RenderCommandKind.START_TURN)
        }
        commands.forEach(queue::add)

        val drained = queue.drainAcknowledged { id ->
            if (id == "third") CommandAck(commandId = id, accepted = true) else null
        }

        assertEquals(listOf("third"), drained.map { it.first.commandId })
        val second = queue.drainAcknowledged { id ->
            if (id == "second") CommandAck(commandId = id, accepted = true) else null
        }
        assertEquals(listOf("second"), second.map { it.first.commandId })
        assertTrue(queue.drainAcknowledged { null }.isEmpty())
    }
}
