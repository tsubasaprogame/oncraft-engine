package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.junit.jupiter.api.Test
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OrbitCameraTest {
    @Test
    fun `view keeps the requested target at its centre`() {
        // Arrange
        val camera = OrbitCamera()
        val target = Vector3f(10f, 0f, -20f)

        // Act
        val targetInView = camera.view(target).transformPosition(Vector3f(target))

        // Assert
        assertEquals(0f, targetInView.x, 0.0001f)
        assertEquals(0f, targetInView.y, 0.0001f)
        assertTrue(targetInView.z < 0f)
    }

    @Test
    fun `zoom is clamped to the supported distance range`() {
        // Arrange
        val camera = OrbitCamera()

        // Act
        camera.zoom(-1_000f)
        val minimum = camera.distance
        camera.zoom(1_000f)
        val maximum = camera.distance

        // Assert
        assertEquals(10f, minimum)
        assertEquals(250f, maximum)
    }

    @Test
    fun `centre screen ray intersects the ground at the target`() {
        // Arrange
        val camera = OrbitCamera()
        val target = Vector3f(10f, 0f, -20f)

        // Act
        val ground = assertNotNull(camera.screenToGround(640.0, 360.0, 1280, 720, target))

        // Assert
        assertEquals(target.x, ground.x, 0.001f)
        assertEquals(target.y, ground.y, 0.001f)
        assertEquals(target.z, ground.z, 0.001f)
    }

    @Test
    fun `world target stays at screen centre through camera and viewport changes`() {
        val camera = OrbitCamera()
        val target = Vector3f(10f, 0f, -20f)
        camera.rotate(1.2f)
        camera.zoom(-20f)

        for ((width, height) in listOf(1280 to 720, 800 to 1000)) {
            val screen = assertNotNull(camera.worldToScreen(target, width, height, target))
            assertEquals(width / 2f, screen.x, 0.0001f)
            assertEquals(height / 2f, screen.y, 0.0001f)
        }
    }

    @Test
    fun `world to screen and ground picking share window coordinates`() {
        val camera = OrbitCamera()
        val target = Vector3f(10f, 0f, -20f)
        val world = Vector3f(12f, 0f, -17f)
        camera.rotate(0.8f)
        camera.zoom(15f)

        val screen = assertNotNull(camera.worldToScreen(world, 1024, 768, target))
        val ground = assertNotNull(
            camera.screenToGround(screen.x.toDouble(), screen.y.toDouble(), 1024, 768, target),
        )

        assertEquals(world.x, ground.x, 0.001f)
        assertEquals(world.y, ground.y, 0.001f)
        assertEquals(world.z, ground.z, 0.001f)
    }

    @Test
    fun `world to screen rejects a point behind the camera`() {
        val camera = OrbitCamera()
        val target = Vector3f()
        val eye = camera.position(target)
        val behind = Vector3f(eye).add(Vector3f(eye).sub(target).normalize().mul(5f))

        assertNull(camera.worldToScreen(behind, 1280, 720, target))
    }

    @Test
    fun `world to screen rejects an invalid viewport`() {
        assertNull(OrbitCamera().worldToScreen(Vector3f(), 0, 720, Vector3f()))
    }

    @Test
    fun `cube has independent face normals and complete triangles`() {
        // Arrange / Act
        val cube = Mesh.cube()

        // Assert
        assertEquals(24, cube.vertices.size / 6)
        assertEquals(36, cube.indices.size)
        assertTrue(cube.indices.all { it in 0 until 24 })
    }

    @Test
    fun `sphere normals are unit length and indices address existing vertices`() {
        // Arrange / Act
        val sphere = Mesh.sphere()
        val vertexCount = sphere.vertices.size / 6

        // Assert
        for (vertex in 0 until vertexCount) {
            val offset = vertex * 6 + 3
            val length = sqrt(
                sphere.vertices[offset] * sphere.vertices[offset] +
                    sphere.vertices[offset + 1] * sphere.vertices[offset + 1] +
                    sphere.vertices[offset + 2] * sphere.vertices[offset + 2],
            )
            assertEquals(1f, length, 0.0001f)
        }
        assertTrue(sphere.indices.all { it in 0 until vertexCount })
    }
}
