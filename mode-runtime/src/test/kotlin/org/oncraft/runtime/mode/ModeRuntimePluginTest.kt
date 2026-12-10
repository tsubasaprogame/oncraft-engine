package org.oncraft.runtime.mode

import org.oncraft.engine.EngineApp
import org.oncraft.engine.FrameContext
import org.oncraft.engine.Phase
import org.oncraft.event.engine.InMemoryEventBus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ModeRuntimePluginTest {

    private val shooterId = RuntimeModeId("SHOOTER")
    private val pocketId = RuntimeModeId("POCKET_WORLD")

    @Test
    fun `plugin provides the host and registers one simulation system`() {
        var shooterEntity: org.oncraft.ecs.EntityId? = null
        val plugin = ModeRuntimePlugin(id = "test.mode-runtime") {
            register(
                RuntimeModeConfig(
                    id = shooterId,
                    renderPolicy = RenderPolicy.FULL,
                ),
                activate = true,
            ) { mode ->
                shooterEntity = mode.installCounter("shooter.counter")
            }
            register(
                RuntimeModeConfig(
                    id = pocketId,
                    backgroundTickEveryTicks = 2,
                    renderPolicy = RenderPolicy.HEADLESS,
                ),
            ) { mode ->
                mode.installCounter("pocket.counter")
            }
        }

        val app = EngineApp.builder()
            .addPlugin(plugin)
            .build()

        val host = app.service<ModeHost>()
        assertEquals(1, app.services().size)
        assertSame(host, app.service<ModeHost>())
        assertEquals("test.mode-runtime.simulation", plugin.simulationSystemId)
        assertEquals(
            listOf("test.mode-runtime.simulation"),
            app.schedule.systems(Phase.Simulation).map { it.id },
        )
        assertEquals(listOf(pocketId, shooterId), host.modes())
        assertEquals(shooterId, host.active)

        app.runFrame(FrameContext(tick = 0))

        val shooter = host.mode(shooterId)!!
        val pocket = host.mode(pocketId)!!
        assertEquals(1, shooter.counter(shooterEntity!!))
        assertEquals(1, pocket.world!!.entities().size)
        assertEquals(true, host.canPublish(shooterId))
        assertEquals(false, host.canPublish(pocketId))

        app.runFrame(FrameContext(tick = 1))
        assertEquals(2, shooter.counter(shooterEntity!!))
        assertEquals(1, host.report!!.ticksRun)
    }

    @Test
    fun `plugin accepts an explicit event bus and exposes mode-scoped events`() {
        val bus = InMemoryEventBus()
        var received = 0
        val plugin = ModeRuntimePlugin(eventBus = bus) {
            register(
                RuntimeModeConfig(id = shooterId),
                activate = true,
            ) { mode ->
                mode.subscribe(TEST_EVENT_TYPE) { received++ }
            }
        }

        val app = EngineApp.builder().addPlugin(plugin).build()
        val host = app.service<ModeHost>()
        val shooter = host.mode(shooterId)!!

        assertTrue(shooter.publish(worldEvent("s1")).isSuccess())
        assertEquals(1, received)
        assertEquals(0, bus.subscriberCount(), "mode listener is not global")

        bus.subscribe(TEST_EVENT_TYPE) { received += 10 }
        assertTrue(shooter.publish(worldEvent("s2")).isSuccess())
        assertEquals(12, received)
    }

    @Test
    fun `plugin metadata is explicit`() {
        val app = EngineApp.builder()
            .addPlugin(ModeRuntimePlugin(id = "meta.mode-runtime"))
            .build()

        val descriptor = app.installedPluginDescriptors.single()
        assertEquals("meta.mode-runtime", descriptor.id)
        assertEquals("0.1.0", descriptor.version)
        assertEquals(setOf("runtime", "modes", "ecs"), descriptor.features)
        assertTrue(descriptor.description.isNotBlank())
    }
}
