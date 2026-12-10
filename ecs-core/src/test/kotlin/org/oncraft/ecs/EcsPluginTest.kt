package org.oncraft.ecs

import org.oncraft.engine.EngineApp
import org.oncraft.engine.EngineContext
import org.oncraft.engine.EnginePlugin
import org.oncraft.engine.FrameContext
import org.oncraft.engine.Phase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EcsPluginTest {

    @Test
    fun `plugin provides world and runner and registers one simulation system`() {
        var seenTick = -1L
        val plugin = EcsPlugin(id = "test.ecs") {
            add("spawner") { frame ->
                frame.commands.spawn()
            }
            add("observer") { frame ->
                seenTick = frame.tick
            }
        }

        val app = EngineApp.builder()
            .addPlugin(plugin)
            .build()

        val world = app.service<EcsWorld>()
        val runner = app.service<EcsRunner>()

        assertSame(world, runner.world)
        assertEquals("test.ecs.simulation", plugin.simulationSystemId)
        assertEquals(
            listOf("test.ecs.simulation"),
            app.schedule.systems(Phase.Simulation).map { it.id },
        )
        assertEquals(
            listOf("test.ecs.simulation"),
            app.schedule.systems.map { it.id },
        )

        app.runFrame(FrameContext(tick = 5))

        assertEquals(5L, seenTick)
        assertEquals(1, world.aliveCount)
        assertEquals(1, runner.stats().aliveEntities)
    }

    @Test
    fun `plugin metadata is explicit and globally unique`() {
        val app = EngineApp.builder()
            .addPlugin(EcsPlugin(id = "meta.ecs"))
            .build()

        val descriptor = app.installedPluginDescriptors.single()

        assertEquals("meta.ecs", descriptor.id)
        assertEquals("0.1.0", descriptor.version)
        assertEquals(setOf("ecs"), descriptor.features)
        assertTrue(descriptor.description.isNotBlank())
        assertTrue(descriptor.dependencies.isEmpty())
    }

    @Test
    fun `plugin simulation order is honored by the engine schedule`() {
        val order = mutableListOf<String>()
        val late = EcsPlugin(id = "late.ecs", simulationOrder = 10) {
            add("late") { order += "late" }
        }
        val early = object : EnginePlugin {
            override val id = "early.engine"

            override fun install(context: EngineContext) {
                context.addSystem(Phase.Simulation, 0, "early.engine.sim") {
                    order += "early"
                }
            }
        }

        val app = EngineApp.builder()
            .addPlugin(late)
            .addPlugin(early)
            .build()

        assertEquals(
            listOf("early.engine.sim", "late.ecs.simulation"),
            app.schedule.systems(Phase.Simulation).map { it.id },
        )

        app.runFrame(FrameContext(tick = 1))
        assertEquals(listOf("early", "late"), order)
    }

    @Test
    fun `plugin instances own independent worlds and schedules`() {
        fun spawnPlugin(id: String): EcsPlugin = EcsPlugin(id = id) {
            add("spawn") { frame -> frame.commands.spawn() }
        }

        val firstApp = EngineApp.builder()
            .addPlugin(spawnPlugin("first.ecs"))
            .build()
        val secondApp = EngineApp.builder()
            .addPlugin(spawnPlugin("second.ecs"))
            .build()

        val firstWorld = firstApp.service<EcsWorld>()
        val secondWorld = secondApp.service<EcsWorld>()
        assertNotSame(firstWorld, secondWorld)

        firstApp.runFrame(FrameContext(tick = 0))
        assertEquals(1, firstWorld.aliveCount)
        assertEquals(0, secondWorld.aliveCount)

        secondApp.runFrame(FrameContext(tick = 0))
        assertEquals(1, secondWorld.aliveCount)
        assertEquals(1, firstWorld.aliveCount)
    }
}
