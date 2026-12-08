package org.oncraft.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CommandQueueTest {

    private data class TestCommand(val value: String) : EngineCommand

    @Test
    fun `drain preserves insertion order`() {
        val queue = CommandQueue()
        queue.enqueue(TestCommand("first"))
        queue.enqueueAll(listOf(TestCommand("second"), TestCommand("third")))

        assertEquals(3, queue.size)
        assertEquals(
            listOf("first", "second", "third"),
            queue.snapshot().map { (it as TestCommand).value },
        )
        assertEquals(
            listOf("first", "second", "third"),
            queue.drain().map { (it as TestCommand).value },
        )
        assertTrue(queue.isEmpty)
        assertTrue(queue.drain().isEmpty())
    }

    @Test
    fun `snapshot does not remove commands`() {
        val queue = CommandQueue()
        queue.enqueue(TestCommand("kept"))

        assertEquals(1, queue.snapshot().size)
        assertEquals(1, queue.size)

        queue.clear()
        assertTrue(queue.isEmpty)
    }

    @Test
    fun `systems enqueue commands in schedule order`() {
        val app = EngineApp.builder()
            .addPlugin(
                TestPlugin("commands") { context ->
                    context.addSystem(Phase.Command, 20, "second") { frame ->
                        frame.commands.enqueue(TestCommand("second"))
                    }
                    context.addSystem(Phase.Command, 10, "first") { frame ->
                        frame.commands.enqueue(TestCommand("first"))
                    }
                },
            )
            .build()

        val frame = FrameContext(tick = 1L)
        app.runFrame(frame)

        assertEquals(
            listOf("first", "second"),
            frame.commands.drain().map { (it as TestCommand).value },
        )
    }
}
