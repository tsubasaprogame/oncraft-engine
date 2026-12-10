package org.oncraft.destruction.demo

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.destruction.PartId
import org.oncraft.destruction.jolt.JoltDestructionDemo
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.render.api.RenderCameraMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DestructionDemoSimulationTest {

    @Test
    fun `initial snapshot is deterministic and has stable entity ids`() {
        assumeJolt()
        DestructionDemoSimulation().use { first ->
            DestructionDemoSimulation().use { second ->
                val a = first.initialSnapshot()
                val b = second.initialSnapshot()

                assertEquals(DestructionDemoScene.SYSTEM_ID, a.systemId)
                assertEquals(0L, a.tick)
                assertEquals(1L, a.sequence)
                assertEquals(EXPECTED_ENTITY_IDS, a.entities.map { it.id })
                assertEquals(a.entities, b.entities)
                assertEquals(a.camera, b.camera)

                val camera = requireNotNull(a.camera)
                assertEquals(RenderCameraMode.CHASE, camera.mode)
                assertEquals(DestructionDemoScene.CHASSIS_ENTITY_ID, camera.targetId)

                val again = first.initialSnapshot()
                assertEquals(a.entities, again.entities)
                assertEquals(2L, again.sequence)
            }
        }
    }

    @Test
    fun `scripted impacts detach every part in the authored order`() {
        assumeJolt()
        DestructionDemoSimulation().use { simulation ->
            for (impact in DestructionDemoSimulation.DEFAULT_IMPACT_SCHEDULE) {
                stepTo(simulation, impact.tick + 1L)
                val diagnostics = simulation.diagnostics()
                assertEquals(impact.tick, diagnostics.lastImpactTick)
                assertEquals(impact.partId, diagnostics.lastImpactPart)
                assertTrue(
                    simulation.isPartDetached(impact.partId),
                    "expected ${impact.partId.name} to detach at tick ${impact.tick}",
                )
            }

            val diagnostics = simulation.diagnostics()
            assertEquals(0, diagnostics.attachedPartCount)
            assertEquals(simulation.partCount, diagnostics.detachedPartCount)
            assertEquals(DestructionDemoSimulation.DEFAULT_IMPACT_SCHEDULE.size, diagnostics.impactCount)
            assertTrue(diagnostics.eventCount > 0L)
            assertTrue(simulation.visualSnapshot().destroyed)
        }
    }

    @Test
    fun `fixed cycle reset restores constraints health and attachment`() {
        assumeJolt()
        DestructionDemoSimulation().use { simulation ->
            stepTo(simulation, DestructionDemoSimulation.CYCLE_TICKS)

            val diagnostics = simulation.diagnostics()
            assertEquals(DestructionDemoSimulation.CYCLE_TICKS, diagnostics.tick)
            assertEquals(1, diagnostics.resetCount)
            assertEquals(simulation.partCount, diagnostics.attachedPartCount)
            assertEquals(0, diagnostics.detachedPartCount)
            assertFalse(simulation.isPartDetached(PartId("chassis")))

            val snapshot = simulation.visualSnapshot()
            assertFalse(snapshot.destroyed)
            assertTrue(snapshot.parts.all { !it.detached })
            assertEquals(
                testSpecConstraintCount(),
                snapshot.constraintCount,
                "reset must recreate one fixed constraint per non-root part",
            )

            // The next cycle repeats the same script from a clean assembly.
            stepTo(simulation, DestructionDemoSimulation.CYCLE_TICKS + 31L)
            assertEquals(
                DestructionDemoSimulation.CYCLE_TICKS +
                    DestructionDemoSimulation.DEFAULT_IMPACT_SCHEDULE.first().tick,
                simulation.diagnostics().lastImpactTick,
            )
            assertTrue(simulation.isPartDetached(PartId("hood")))
            assertEquals(1, simulation.diagnostics().resetCount)
        }
    }

    @Test
    fun `wall clock pauses do not change the tick-driven result`() {
        assumeJolt()
        val withoutPause = runScript(pauseBetweenSteps = false)
        val withPause = runScript(pauseBetweenSteps = true)
        assertEquals(withoutPause, withPause)
    }

    private fun runScript(pauseBetweenSteps: Boolean): String {
        DestructionDemoSimulation().use { simulation ->
            repeat(200) { index ->
                simulation.stepTick()
                if (pauseBetweenSteps && index % 25 == 0) {
                    Thread.sleep(2L)
                }
            }
            return simulation.visualSnapshot().toText() + "\n" + simulation.diagnostics()
        }
    }

    private fun stepTo(simulation: DestructionDemoSimulation, targetTick: Long) {
        while (simulation.tickCount < targetTick) {
            simulation.stepTick()
        }
    }

    private fun testSpecConstraintCount(): Int =
        JoltDestructionDemo.assembly().parts.count { it.parentId != null }

    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }

    private companion object {
        val EXPECTED_ENTITY_IDS = listOf(
            "base",
            "part-bumper-front",
            "part-bumper-rear",
            "part-chassis",
            "part-door-left",
            "part-door-right",
            "part-engine",
            "part-glass",
            "part-hood",
            "part-wheel-front-left",
            "part-wheel-front-right",
        )
    }
}
