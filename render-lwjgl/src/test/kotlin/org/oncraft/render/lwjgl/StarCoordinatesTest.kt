package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StarCoordinatesTest {
    @Test
    fun `known equatorial directions use one right handed scene mapping`() {
        assertVector(1f, 0f, 0f, StarCoordinates.direction(0.0, 0.0))
        assertVector(0f, 0f, -1f, StarCoordinates.direction(90.0, 0.0))
        assertVector(0f, 1f, 0f, StarCoordinates.direction(0.0, 90.0))
    }

    @Test
    fun `distance compression is monotonic and bounded`() {
        val near = StarCoordinates.renderDistance(1_000.0)
        val far = StarCoordinates.renderDistance(1.0)
        assertTrue(near < far)
        assertTrue(near >= 500f && far < 1_500f)
    }

    @Test
    fun `near star shifts more and zero gain preserves direction`() {
        val direction = StarCoordinates.direction(0.0, 0.0)
        val camera = Vector3f(0f, 0f, 10f)
        val near = apparent(direction, 500f, camera, 8f)
        val far = apparent(direction, 1_400f, camera, 8f)
        assertTrue(near.z < far.z)
        val fixed = apparent(direction, 500f, camera, 0f)
        assertVector(StarCoordinates.SHELL_RADIUS, 0f, 0f, fixed)
    }

    @Test
    fun `invalid astronomical inputs are rejected`() {
        assertFailsWith<IllegalArgumentException> { StarCoordinates.direction(Double.NaN, 0.0) }
        assertFailsWith<IllegalArgumentException> { StarCoordinates.direction(0.0, Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { StarCoordinates.renderDistance(0.0) }
        assertFailsWith<IllegalArgumentException> { StarCoordinates.renderDistance(Double.NaN) }
        assertFailsWith<IllegalArgumentException> {
            apparent(Vector3f(1f, 0f, 0f), 500f, Vector3f(Float.NaN, 0f, 0f), 8f)
        }
    }

    private fun apparent(d: Vector3f, distance: Float, camera: Vector3f, gain: Float) =
        StarCoordinates.apparentPosition(d, distance, camera, gain, Vector3f())

    private fun assertVector(x: Float, y: Float, z: Float, actual: Vector3f) {
        assertEquals(x, actual.x, 0.0001f)
        assertEquals(y, actual.y, 0.0001f)
        assertEquals(z, actual.z, 0.0001f)
    }
}
