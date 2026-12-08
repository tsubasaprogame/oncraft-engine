package org.oncraft.engine

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SuspendScheduleTest {

    @Test
    fun `suspend and sync systems share one deterministic order`() = runBlocking {
        val executed = mutableListOf<String>()
        val app = EngineApp.builder()
            .addPlugin(
                TestPlugin("mixed") { context ->
                    context.addSystem(Phase.Simulation, 20, "sync") { executed += "sync" }
                    context.addSuspendSystem(Phase.Simulation, 10, "suspend") {
                        executed += "suspend"
                    }
                    context.addSystem(Phase.Input, 0, "input") { executed += "input" }
                },
            )
            .build()

        app.runFrameSuspend(FrameContext(1))

        assertEquals(listOf("input", "suspend", "sync"), executed)
    }

    @Test
    fun `sync runner rejects a suspend system before running the phase`() {
        var inputRan = false
        var syncRan = false
        val app = EngineApp.builder()
            .addPlugin(
                TestPlugin("suspend") { context ->
                    context.addSystem(Phase.Input, 0, "input") { inputRan = true }
                    context.addSystem(Phase.Command, 0, "sync") { syncRan = true }
                    context.addSuspendSystem(Phase.Command, 1, "async") {}
                },
            )
            .build()

        val error = assertFailsWith<EngineConfigurationException> {
            app.runFrame(FrameContext(1))
        }

        assertEquals(false, inputRan)
        assertEquals(false, syncRan)
        assertEquals(true, error.message.orEmpty().contains("async"))
        assertEquals(true, error.message.orEmpty().contains("suspend"))
    }

    @Test
    fun `suspend lifecycle hooks run once`() = runBlocking {
        val executed = mutableListOf<Phase>()
        val app = EngineApp.builder()
            .addPlugin(
                TestPlugin("lifecycle") { context ->
                    context.addSuspendSystem(Phase.Startup, 0, "startup") {
                        executed += Phase.Startup
                    }
                    context.addSuspendSystem(Phase.Shutdown, 0, "shutdown") {
                        executed += Phase.Shutdown
                    }
                },
            )
            .build()

        app.startSuspend(FrameContext(0))
        app.shutdownSuspend(FrameContext(1))

        assertEquals(listOf(Phase.Startup, Phase.Shutdown), executed)
    }
}
