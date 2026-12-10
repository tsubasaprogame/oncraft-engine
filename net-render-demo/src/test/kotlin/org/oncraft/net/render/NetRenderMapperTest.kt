package org.oncraft.net.render

import org.junit.jupiter.api.Test
import org.oncraft.net.mode.PlayerSnapshot
import org.oncraft.net.mode.WorldSnapshot
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderWorldPhase
import kotlin.math.PI
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetRenderMapperTest {

    @Test
    fun `players are ordered by id with deterministic entity ids`() {
        val world = world(
            PlayerSnapshot("player-2", x = 2.0, y = 3.0, vx = 0.0, vy = 0.0, heading = 0.0),
            PlayerSnapshot("player-1", x = 1.0, y = 2.0, vx = 0.0, vy = 0.0, heading = 0.0),
        )

        val render = assertNotNull(NetRenderMapper.map(world, "player-1"))

        assertEquals(
            listOf("net-player-player-1", "net-player-player-2"),
            render.entities.map { it.id },
        )
        assertEquals(NetRenderMapper.SYSTEM_ID, render.systemId)
        assertEquals(RenderWorldPhase.RESOLVING, render.worldPhase)
        assertTrue(render.ships.isEmpty())
        assertTrue(render.bodies.isEmpty())
        assertEquals(world.tick, render.tick)
        assertEquals(world.tick, render.sequence)
    }

    @Test
    fun `world position heading and color map deterministically`() {
        val world = world(
            PlayerSnapshot("player-1", x = 2.5, y = -3.5, vx = 0.0, vy = 0.0, heading = 0.0),
        )

        val first = assertNotNull(NetRenderMapper.map(world, "player-1"))
        val second = assertNotNull(NetRenderMapper.map(world, "player-1"))
        assertEquals(first, second)

        val entity = first.entities.single()
        assertEquals(2.5, entity.position.x)
        assertEquals(NetRenderMapper.ENTITY_HEIGHT, entity.position.y)
        assertEquals(-3.5, entity.position.z)
        assertEquals(NetRenderMapper.yawForHeading(0.0), entity.rotation.y)
        assertEquals(PI / 2.0, entity.rotation.y)
        assertEquals(NetRenderMapper.ENTITY_SCALE_X, entity.scale.x)
        assertEquals(NetRenderMapper.ENTITY_SCALE_Y, entity.scale.y)
        assertEquals(NetRenderMapper.ENTITY_SCALE_Z, entity.scale.z)
        assertEquals(NetRenderMapper.playerColor("player-1"), entity.baseColor)
        assertEquals(NetRenderMapper.ENTITY_LAYER, entity.layer)
    }

    @Test
    fun `heading maps to a normalized render yaw`() {
        assertEquals(0.0, NetRenderMapper.yawForHeading(PI / 2.0), 1e-12)
        assertEquals(-PI / 2.0, NetRenderMapper.yawForHeading(PI), 1e-12)
        assertEquals(-PI, NetRenderMapper.yawForHeading(-PI / 2.0), 1e-12)

        val world = world(
            PlayerSnapshot("p", x = 0.0, y = 0.0, vx = 0.0, vy = 0.0, heading = -3.0),
        )
        val yaw = assertNotNull(NetRenderMapper.map(world, "p")).entities.single().rotation.y
        assertTrue(yaw in -PI..PI)
        assertEquals(NetRenderMapper.yawForHeading(-3.0), yaw)
    }

    @Test
    fun `color is stable per player regardless of roster order`() {
        val alone = assertNotNull(
            NetRenderMapper.map(
                world(
                    PlayerSnapshot("player-1", x = 0.0, y = 0.0, vx = 0.0, vy = 0.0, heading = 0.0),
                ),
                "player-1",
            ),
        ).entities.single()

        val withOther = assertNotNull(
            NetRenderMapper.map(
                world(
                    PlayerSnapshot("player-2", x = 0.0, y = 0.0, vx = 0.0, vy = 0.0, heading = 0.0),
                    PlayerSnapshot("player-1", x = 0.0, y = 0.0, vx = 0.0, vy = 0.0, heading = 0.0),
                ),
                "player-1",
            ),
        ).entities.single { it.id == "net-player-player-1" }

        assertEquals(alone.baseColor, withOther.baseColor)
        assertEquals(alone.baseColor, NetRenderMapper.playerColor("player-1"))
    }

    @Test
    fun `camera chases the local player entity`() {
        val world = world(
            PlayerSnapshot("player-1", x = 0.0, y = 0.0, vx = 0.0, vy = 0.0, heading = 0.0),
            PlayerSnapshot("player-2", x = 0.0, y = 0.0, vx = 0.0, vy = 0.0, heading = 0.0),
        )

        val camera = assertNotNull(NetRenderMapper.map(world, "player-2")).camera!!

        assertEquals(RenderCameraMode.CHASE, camera.mode)
        assertEquals("net-player-player-2", camera.targetId)
        assertEquals(NetRenderMapper.CAMERA_DISTANCE, camera.distance)
        assertEquals(NetRenderMapper.CAMERA_HEIGHT, camera.height)
    }

    @Test
    fun `unknown local player falls back to orbit`() {
        val world = world(
            PlayerSnapshot("player-1", x = 0.0, y = 0.0, vx = 0.0, vy = 0.0, heading = 0.0),
        )

        val camera = assertNotNull(NetRenderMapper.map(world, "missing")).camera!!

        assertEquals(RenderCameraMode.ORBIT, camera.mode)
        assertNull(camera.targetId)
    }

    @Test
    fun `no snapshot produces no render snapshot`() {
        assertNull(NetRenderMapper.map(null, "player-1"))
    }

    @Test
    fun `empty world snapshot has no entities and an orbit camera`() {
        val render = assertNotNull(NetRenderMapper.map(world(), "player-1"))

        assertTrue(render.entities.isEmpty())
        assertEquals(RenderCameraMode.ORBIT, render.camera?.mode)
        assertNull(render.camera?.targetId)
    }

    private fun world(vararg players: PlayerSnapshot): WorldSnapshot = WorldSnapshot(
        tick = 7L,
        players = players.toList(),
        checksum = "checksum",
        state = "{}",
    )
}
