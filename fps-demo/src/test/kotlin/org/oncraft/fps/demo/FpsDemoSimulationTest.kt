package org.oncraft.fps.demo

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FpsDemoSimulationTest {
    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }

    private fun command(
        id: String,
        moveX: Double? = null,
        moveZ: Double? = null,
        lookYaw: Double? = null,
        fire: Boolean? = null,
        reset: Boolean? = null,
    ): RenderCommand = RenderCommand(
        schemaVersion = RENDER_SCHEMA_VERSION,
        commandId = id,
        kind = RenderCommandKind.SET_FPS_INPUT,
        moveX = moveX,
        moveZ = moveZ,
        lookYawDelta = lookYaw,
        fire = fire,
        reset = reset,
    )

    @Test
    fun `initial snapshot is first person with arena entities`() {
        assumeJolt()

        FpsDemoSimulation().use { simulation ->
            val snapshot = simulation.initialSnapshot()
            assertEquals("fps-demo", snapshot.systemId)
            assertEquals(RenderCameraMode.FIRST_PERSON, snapshot.camera?.mode)
            assertNotNull(snapshot.camera?.eyePosition)
            assertTrue(snapshot.entities.any { it.id == "floor" })
            assertTrue(snapshot.entities.any { it.id == "target-1" })
        }
    }

    @Test
    fun `held forward input moves the player`() {
        assumeJolt()

        FpsDemoSimulation().use { simulation ->
            val start = simulation.currentSnapshot().player.position
            assertTrue(simulation.handleCommand(command("fps-1", moveZ = 1.0)).accepted)
            repeat(60) { simulation.stepTick() }
            val end = simulation.currentSnapshot().player.position
            assertTrue(end.z > start.z + 2f, "expected forward movement, got $end")
            assertTrue(abs(end.x - start.x) < 0.2f)
        }
    }

    @Test
    fun `look deltas are one-shot impulses`() {
        assumeJolt()

        FpsDemoSimulation().use { simulation ->
            simulation.handleCommand(command("look-1", lookYaw = 100.0))
            simulation.stepTick()
            val first = simulation.currentSnapshot().player.yaw
            simulation.stepTick()
            val second = simulation.currentSnapshot().player.yaw

            assertEquals(0.25f, first, 1e-4f)
            assertEquals(first, second, 1e-6f)
        }
    }

    @Test
    fun `rejects wrong schema kind and non-finite input`() {
        assumeJolt()

        FpsDemoSimulation().use { simulation ->
            val wrongSchema = simulation.handleCommand(
                command("bad-schema").copy(schemaVersion = 99),
            )
            assertEquals("INCOMPATIBLE_SCHEMA", wrongSchema.code)

            val wrongKind = simulation.handleCommand(
                RenderCommand(commandId = "bad-kind", kind = RenderCommandKind.START_TURN),
            )
            assertEquals("UNSUPPORTED_COMMAND", wrongKind.code)

            val nonFinite = simulation.handleCommand(
                command("bad-input", moveX = Double.NaN),
            )
            assertEquals("INVALID_INPUT", nonFinite.code)
        }
    }

    @Test
    fun `fire command produces a tracer entity`() {
        assumeJolt()

        FpsDemoSimulation().use { simulation ->
            simulation.handleCommand(command("fire-1", fire = true))
            simulation.stepTick()
            val snapshot = simulation.currentSnapshot()
            assertTrue(snapshot.shots.isNotEmpty())
            val render = FpsSceneMapper.map(snapshot, 1)
            assertTrue(render.entities.any { it.layer == "tracer" })
            assertTrue(
                snapshot.targets.first { it.id == "target-1" }.health <
                    snapshot.targets.first { it.id == "target-1" }.maxHealth,
            )
        }
    }

    @Test
    fun `reset restores the player and targets`() {
        assumeJolt()

        FpsDemoSimulation().use { simulation ->
            simulation.handleCommand(command("move-1", moveZ = 1.0, fire = true))
            repeat(30) { simulation.stepTick() }
            simulation.handleCommand(command("reset-1", reset = true))
            simulation.stepTick()

            val state = simulation.currentSnapshot()
            assertEquals(-22f, state.player.position.z, 0.1f)
            assertTrue(state.targets.all { it.health == it.maxHealth })
            assertTrue(state.shots.isEmpty())
        }
    }
}
