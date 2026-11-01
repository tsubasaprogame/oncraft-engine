package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ShipPickerTest {
    private val target = Vector3f()

    @Test
    fun `pick includes the twenty-two pixel boundary and rejects points outside it`() {
        val camera = OrbitCamera()
        val npc = ship("npc", x = 50f)
        val screen = screen(camera, npc)

        assertEquals(
            "npc",
            ShipPicker.pick(snapshot(npc), camera, screen.x.toDouble() + 22.0, screen.y.toDouble(), 1280, 720, target),
        )
        assertNull(
            ShipPicker.pick(snapshot(npc), camera, screen.x.toDouble() + 22.1, screen.y.toDouble(), 1280, 720, target),
        )
    }

    @Test
    fun `nearest ship wins when pick circles overlap`() {
        val camera = OrbitCamera()
        val first = ship("first", x = 50f)
        val second = ship("second", x = 52f)
        val secondScreen = screen(camera, second)

        val picked = ShipPicker.pick(
            snapshot(first, second), camera,
            secondScreen.x.toDouble(), secondScreen.y.toDouble(), 1280, 720, target,
        )

        assertEquals("second", picked)
    }

    @Test
    fun `player and dead ships are skipped even when they overlap a live npc`() {
        val camera = OrbitCamera()
        val player = ship("player", player = true)
        val dead = ship("dead", hullHp = 0)
        val alive = ship("alive")

        val picked = ShipPicker.pick(snapshot(player, dead, alive), camera, 640.0, 360.0, 1280, 720, target)

        assertEquals("alive", picked)
        assertNull(ShipPicker.pick(snapshot(player, dead), camera, 640.0, 360.0, 1280, 720, target))
    }

    @Test
    fun `pick follows camera yaw zoom and window resize`() {
        val camera = OrbitCamera()
        camera.rotate(1.15f)
        camera.zoom(-25f)
        val npc = ship("npc", x = 50f, y = -30f)

        for ((width, height) in listOf(1280 to 720, 800 to 1000)) {
            val screen = screen(camera, npc, width, height)
            assertEquals(
                "npc",
                ShipPicker.pick(
                    snapshot(npc), camera,
                    screen.x.toDouble(), screen.y.toDouble(), width, height, target,
                ),
            )
        }
    }

    @Test
    fun `ships behind the camera cannot be picked`() {
        val camera = OrbitCamera()
        val eye = camera.position(target)
        val behind = Vector3f(eye).add(Vector3f(eye).sub(target).normalize().mul(10f))
        val npc = ship("npc", x = behind.x * 10f, y = -behind.z * 10f)

        assertNull(ShipPicker.pick(snapshot(npc), camera, 640.0, 360.0, 1280, 720, target))
    }

    @Test
    fun `empty scene and invalid viewport have no pick`() {
        val camera = OrbitCamera()

        assertNull(ShipPicker.pick(snapshot(), camera, 0.0, 0.0, 1280, 720, target))
        assertNull(ShipPicker.pick(snapshot(ship("npc")), camera, 0.0, 0.0, 0, 720, target))
    }

    private fun screen(camera: OrbitCamera, ship: RenderShip, width: Int = 1280, height: Int = 720) =
        assertNotNull(
            camera.worldToScreen(
                Vector3f(ship.position.x / 10f, 0.65f, -ship.position.y / 10f),
                width,
                height,
                target,
            ),
        )

    private fun snapshot(vararg ships: RenderShip) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = ships.toList(),
        bodies = emptyList(),
    )

    private fun ship(
        id: String,
        player: Boolean = false,
        hullHp: Int = 100,
        x: Float = 0f,
        y: Float = 0f,
    ) = RenderShip(
        id = id,
        player = player,
        position = RenderPoint(x, y),
        heading = 0.0,
        speed = 0.0,
        hullHp = hullHp,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "scout",
        modules = emptyList(),
    )
}
