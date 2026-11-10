package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class PhysicsBodyTest {

    @Test
    fun `circle bounds follow movement into negative coordinates`() {
        val body = PhysicsBody("circle", Circle(2f), x = -3f, y = 4f)

        assertAabb(body.aabb, -5f, 2f, -1f, 6f)

        body.setPosition(-7f, -8f)

        assertAabb(body.aabb, -9f, -10f, -5f, -6f)
    }

    @Test
    fun `box bounds include rotation and translation`() {
        val body = PhysicsBody("box", Box(2f, 1f), x = 1f, y = 2f)

        assertAabb(body.aabb, -1f, 1f, 3f, 3f)

        body.setPose(1f, 2f, HALF_PI)

        assertAabb(body.aabb, 0f, 0f, 2f, 4f)
    }

    @Test
    fun `polygon bounds include every rotated vertex`() {
        val body = PhysicsBody(
            "triangle",
            Polygon(listOf(Vec2(0f, 0f), Vec2(2f, 0f), Vec2(0f, 1f))),
        )

        body.setPose(-1f, -2f, HALF_PI)

        assertAabb(body.aabb, -2f, -2f, -1f, 0f)
    }

    @Test
    fun `circle bounds are unchanged by rotation`() {
        val body = PhysicsBody("circle", Circle(3f), x = 1f, y = -1f)
        val before = body.aabb

        body.setPose(1f, -1f, 0.75f)

        assertAabb(body.aabb, -2f, -4f, 4f, 2f)
        assertNotSame(before, body.aabb)
    }

    @Test
    fun `world bounds are cached until a pose change`() {
        val body = PhysicsBody("box", Box(1f, 2f))
        val initial = body.aabb

        assertSame(initial, body.aabb)
        assertSame(initial, body.aabb)

        body.setPosition(4f, 5f)
        val moved = body.aabb

        assertNotSame(initial, moved)
        assertSame(moved, body.aabb)

        body.setPose(4f, 5f, 0.5f)

        assertNotSame(moved, body.aabb)
    }

    @Test
    fun `body exposes its current pose`() {
        val body = PhysicsBody("box", Box(1f, 1f))

        body.setPose(-2f, 3f, -0.25f)

        assertEquals(-2f, body.x)
        assertEquals(3f, body.y)
        assertEquals(-0.25f, body.angle)
    }

    @Test
    fun `polygon copies its input vertices`() {
        val input = mutableListOf(Vec2(0f, 0f), Vec2(2f, 0f), Vec2(0f, 2f))
        val polygon = Polygon(input)

        input[0] = Vec2(-100f, -100f)
        input.clear()

        assertEquals(
            listOf(Vec2(0f, 0f), Vec2(2f, 0f), Vec2(0f, 2f)),
            polygon.vertices,
        )
        assertAabb(PhysicsBody("polygon", polygon).aabb, 0f, 0f, 2f, 2f)
    }

    @Test
    fun `polygon accepts either convex winding`() {
        val clockwise = Polygon(
            listOf(Vec2(0f, 0f), Vec2(0f, 2f), Vec2(2f, 2f), Vec2(2f, 0f)),
        )
        val counterClockwise = Polygon(
            listOf(Vec2(0f, 0f), Vec2(2f, 0f), Vec2(2f, 2f), Vec2(0f, 2f)),
        )

        assertAabb(PhysicsBody("cw", clockwise).aabb, 0f, 0f, 2f, 2f)
        assertAabb(PhysicsBody("ccw", counterClockwise).aabb, 0f, 0f, 2f, 2f)
    }

    @Test
    fun `concave polygon is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            Polygon(
                listOf(
                    Vec2(0f, 0f),
                    Vec2(2f, 0f),
                    Vec2(1f, 0.5f),
                    Vec2(2f, 2f),
                    Vec2(0f, 2f),
                ),
            )
        }
    }

    @Test
    fun `too few or collinear polygon vertices are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            Polygon(listOf(Vec2(0f, 0f), Vec2(1f, 0f)))
        }
        assertFailsWith<IllegalArgumentException> {
            Polygon(listOf(Vec2(0f, 0f), Vec2(1f, 0f), Vec2(2f, 0f)))
        }
    }

    @Test
    fun `shape dimensions must be finite and positive`() {
        val invalid = listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)

        invalid.forEach { value ->
            assertFailsWith<IllegalArgumentException> { Circle(value) }
            assertFailsWith<IllegalArgumentException> { Box(value, 1f) }
            assertFailsWith<IllegalArgumentException> { Box(1f, value) }
        }
    }

    @Test
    fun `vector components must be finite`() {
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { value ->
            assertFailsWith<IllegalArgumentException> { Vec2(value, 0f) }
            assertFailsWith<IllegalArgumentException> { Vec2(0f, value) }
        }
    }

    @Test
    fun `body poses must be finite`() {
        val invalid = listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)

        invalid.forEach { value ->
            assertFailsWith<IllegalArgumentException> {
                PhysicsBody("body", Circle(1f), x = value)
            }
            assertFailsWith<IllegalArgumentException> {
                PhysicsBody("body", Circle(1f)).setPosition(0f, value)
            }
            assertFailsWith<IllegalArgumentException> {
                PhysicsBody("body", Circle(1f)).setPose(0f, 0f, value)
            }
        }
    }

    private fun assertAabb(
        actual: Aabb,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
    ) {
        assertEquals(minX, actual.minX, EPSILON, "minX")
        assertEquals(minY, actual.minY, EPSILON, "minY")
        assertEquals(maxX, actual.maxX, EPSILON, "maxX")
        assertEquals(maxY, actual.maxY, EPSILON, "maxY")
    }

    private companion object {
        const val HALF_PI = 1.5707964f
        const val EPSILON = 0.00001f
    }
}
