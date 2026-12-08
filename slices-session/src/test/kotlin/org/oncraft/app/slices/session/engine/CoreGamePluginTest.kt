package org.oncraft.app.slices.session.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.engine.EngineApp
import org.oncraft.engine.EngineConfigurationException
import org.oncraft.engine.EnginePlugin
import org.oncraft.engine.Phase
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CoreGamePluginTest {

    @Test
    fun `installs one system per phase in deterministic order`() {
        val engine = LiveGameEngine.create(RecordingHost())

        assertEquals(
            listOf(
                Phase.Startup,
                Phase.Input,
                Phase.Command,
                Phase.Simulation,
                Phase.PostSimulation,
                Phase.Extraction,
                Phase.Extraction,
                Phase.Shutdown,
            ),
            engine.app.schedule.systems.map { it.phase },
        )
        assertEquals(
            listOf(
                CoreGamePlugin.SYSTEM_STARTUP,
                CoreGamePlugin.SYSTEM_INPUT,
                CoreGamePlugin.SYSTEM_COMMAND,
                CoreGamePlugin.SYSTEM_SIMULATION,
                CoreGamePlugin.SYSTEM_POST,
                CoreGamePlugin.SYSTEM_EXTRACTION_SNAPSHOT,
                CoreGamePlugin.SYSTEM_EXTRACTION_FINALIZE,
                CoreGamePlugin.SYSTEM_SHUTDOWN,
            ),
            engine.app.schedule.systems.map { it.id },
        )
    }

    @Test
    fun `frame runs command simulation post snapshot landing and shutdown in order`() = runBlocking {
        val host = RecordingHost()
        val engine = LiveGameEngine.create(host)

        engine.start()
        val ranTicks = engine.runFrame()
        engine.shutdown()

        assertEquals(2, ranTicks)
        assertEquals(
            listOf(
                "command",
                "simulate",
                "post:2",
                "publish:2",
                "finalize:2",
                "shutdown",
            ),
            host.events,
        )
    }

    @Test
    fun `frame cannot run before start`() {
        val engine = LiveGameEngine.create(RecordingHost())

        assertFailsWith<IllegalStateException> { runBlocking { engine.runFrame() } }
    }

    @Test
    fun `one frame invokes simulation exactly once`() = runBlocking {
        val host = RecordingHost()
        val engine = LiveGameEngine.create(host)
        engine.start()
        repeat(5) { engine.runFrame() }
        engine.shutdown()

        assertEquals(5, host.simulateCalls)
    }

    @Test
    fun `duplicate plugin id is rejected`() {
        val host = RecordingHost()

        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(CoreGamePlugin(host))
                .addPlugin(CoreGamePlugin(host))
                .build()
        }

        assertEquals(true, error.message.orEmpty().contains("oncraft.core-game"))
    }

    @Test
    fun `missing plugin dependency is rejected before install`() {
        val error = assertFailsWith<EngineConfigurationException> {
            EngineApp.builder()
                .addPlugin(
                    object : EnginePlugin {
                        override val id: String = "broken"
                        override val dependencies: Set<String> = setOf("missing")
                        override fun install(context: org.oncraft.engine.EngineContext) = Unit
                    },
                )
                .build()
        }

        assertEquals(true, error.message.orEmpty().contains("broken"))
        assertEquals(true, error.message.orEmpty().contains("missing"))
    }

    private class RecordingHost : LiveGameHost {
        val events = mutableListOf<String>()
        var simulateCalls = 0

        override fun currentTick(): Long = 42L

        override suspend fun applyCommands() {
            events += "command"
        }

        override fun simulate(): Int {
            events += "simulate"
            simulateCalls++
            return 2
        }

        override fun afterSimulation(ranTicks: Int) {
            events += "post:$ranTicks"
        }

        override fun publishSnapshot(ranTicks: Int) {
            events += "publish:$ranTicks"
        }

        override suspend fun completeExtraction(ranTicks: Int) {
            events += "finalize:$ranTicks"
        }

        override fun shutdown() {
            events += "shutdown"
        }
    }
}
