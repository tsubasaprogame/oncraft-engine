package org.oncraft.app.system

import org.oncraft.physics.BodyDef
import org.oncraft.physics.BodyType
import org.oncraft.physics.Circle
import org.oncraft.physics.Transform
import org.oncraft.replay.save.AutoSaveService
import org.oncraft.replay.save.SessionSnapshotter
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.DynamicPhysicsBodySnapshot
import org.oncraft.system.state.SystemPhysicsSnapshot
import org.oncraft.system.state.SystemState
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SystemPhysicsReplayTest {

    private val dir: Path = createTempDirectory("oncraft-physics-replay")

    @AfterTest
    fun cleanUp() {
        runCatching {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    @Test
    fun `dynamic snapshot survives filesystem save and replay continuation`() {
        val initial = SystemState(
            systemId = "sys",
            physics = SystemPhysicsSnapshot(
                dynamicBodies = listOf(
                    DynamicPhysicsBodySnapshot(
                        entityId = "dynamic",
                        x = 2f,
                        y = -1f,
                        angle = 0.25f,
                        velocityX = 12f,
                        velocityY = -6f,
                        angularVelocity = 3f,
                    ),
                ),
            ),
        )
        val live = SystemSession(map(), "player", initial, dynamicBodyDefinitions = definitions())
        live.tick(2)

        val service = AutoSaveService(dir)
        val snapshotter = SessionSnapshotter(service)
        val save = snapshotter.capture(live.state, player = null, seed = 7L)
        assertNotNull(save)
        assertTrue(service.write(save))
        val restoredState = snapshotter.restore(assertNotNull(service.read()))?.first
        assertNotNull(restoredState)

        live.tick(4)
        val replayed = SystemSession(map(), "player", restoredState, dynamicBodyDefinitions = definitions())
        val result = replayed.replayCommands(emptyList(), targetTick = live.state.tick)

        assertEquals(0, result.skipped)
        assertEquals(live.state, replayed.state)
        assertEquals(
            live.physics.snapshot().dynamicBodies.single(),
            replayed.physics.snapshot().dynamicBodies.single(),
        )
    }

    private fun definitions() = listOf(
        BodyDef(
            entityId = "dynamic",
            shape = Circle(0.5f),
            type = BodyType.DYNAMIC,
            transform = Transform(2f, -1f, 0.25f),
        ),
    )

    private fun map() = StarSystem(
        id = "sys",
        name = "Test",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
    )
}
