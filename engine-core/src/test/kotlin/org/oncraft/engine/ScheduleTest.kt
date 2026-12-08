package org.oncraft.engine

import kotlin.test.Test
import kotlin.test.assertEquals

class ScheduleTest {

    @Test
    fun `systems sort by phase then order then id`() {
        val executed = mutableListOf<String>()
        val app = appWith { context ->
            context.addSystem(Phase.Simulation, 10, "b") { executed += "b" }
            context.addSystem(Phase.Simulation, 10, "a") { executed += "a" }
            context.addSystem(Phase.Input, 5, "input") { executed += "input" }
            context.addSystem(Phase.Simulation, 1, "first") { executed += "first" }
        }

        assertEquals(
            listOf("input", "first", "a", "b"),
            app.schedule.systems.map { it.id },
        )

        app.runFrame(FrameContext(7))
        assertEquals(listOf("input", "first", "a", "b"), executed)
    }

    @Test
    fun `lifecycle phases run once and frame phases run each frame`() {
        val executed = mutableListOf<Phase>()
        val app = appWith { context ->
            Phase.entries.reversed().forEach { phase ->
                context.addSystem(phase, 0, "system-${phase.name}") { executed += phase }
            }
        }

        app.start(FrameContext(0))
        assertEquals(listOf(Phase.Startup), executed)

        executed.clear()
        app.runFrame(FrameContext(1))
        assertEquals(
            listOf(
                Phase.Input,
                Phase.Command,
                Phase.Simulation,
                Phase.PostSimulation,
                Phase.Extraction,
            ),
            executed,
        )

        executed.clear()
        app.shutdown(FrameContext(2))
        assertEquals(listOf(Phase.Shutdown), executed)
    }

    @Test
    fun `run phase executes only that phase with the frame context`() {
        val executed = mutableListOf<String>()
        var seenTick = -1L
        val app = appWith { context ->
            context.addSystem(Phase.Simulation, 0, "simulation") { frame ->
                seenTick = frame.tick
                executed += "simulation"
            }
            context.addSystem(Phase.Input, 0, "input") { executed += "input" }
        }

        app.runPhase(Phase.Simulation, FrameContext(tick = 42L))

        assertEquals(listOf("simulation"), executed)
        assertEquals(42L, seenTick)
    }

    @Test
    fun `systems are exposed per phase in execution order`() {
        val app = appWith { context ->
            context.addSystem(Phase.PostSimulation, 20, "late") {}
            context.addSystem(Phase.PostSimulation, 10, "early") {}
        }

        assertEquals(
            listOf("early", "late"),
            app.schedule.systems(Phase.PostSimulation).map { it.id },
        )
        assertEquals(emptyList(), app.schedule.systems(Phase.Shutdown).map { it.id })
    }

    private fun appWith(installer: (EngineContext) -> Unit): EngineApp =
        EngineApp.builder().addPlugin(TestPlugin("systems", installer = installer)).build()
}
