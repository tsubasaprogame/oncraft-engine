package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CircleNarrowphaseTest {

    @Test
    fun `separated circles have no manifold`() {
        val first = body("a", Circle(1f))
        val second = body("b", Circle(1f), x = 2.01f)

        assertNull(ConvexNarrowphase.collide(first, second))
    }

    @Test
    fun `touching circles have zero penetration and one witness point`() {
        val manifold = collide(
            body("a", Circle(1f)),
            body("b", Circle(1f), x = 2f),
        )

        assertVector(1f, 0f, manifold.normal)
        assertEquals(1, manifold.points.size)
        assertEquals(0f, manifold.points[0].penetration)
        assertVector(1f, 0f, manifold.points[0].position)
    }

    @Test
    fun `overlapping circles use analytic penetration and midpoint witness`() {
        val manifold = collide(
            body("a", Circle(1f)),
            body("b", Circle(1f), x = 1.5f),
        )

        assertVector(1f, 0f, manifold.normal)
        assertEquals(0.5f, manifold.points.single().penetration, EPSILON)
        assertVector(0.75f, 0f, manifold.points.single().position)
    }

    @Test
    fun `contained circles retain a finite canonical normal`() {
        val manifold = collide(
            body("a", Circle(5f)),
            body("b", Circle(1f), x = 1f),
        )

        assertVector(1f, 0f, manifold.normal)
        assertEquals(5f, manifold.points.single().penetration, EPSILON)
        assertVector(2.5f, 0f, manifold.points.single().position)
    }

    @Test
    fun `coincident circles use deterministic fallback without NaN`() {
        val manifold = collide(
            body("a", Circle(1f)),
            body("b", Circle(1f)),
        )

        assertVector(1f, 0f, manifold.normal)
        assertEquals(2f, manifold.points.single().penetration)
        assertVector(0f, 0f, manifold.points.single().position)
    }

    @Test
    fun `circle and rotated box collide through their closest edge`() {
        val manifold = collide(
            body("a-circle", Circle(1f), x = 1.5f, y = 0.25f),
            body("b-box", Box(1f, 1f), angle = (Math.PI / 2).toFloat()),
        )

        assertVector(-1f, 0f, manifold.normal)
        assertEquals(0.5f, manifold.points.single().penetration, EPSILON)
        assertVector(0.75f, 0.25f, manifold.points.single().position)
    }

    @Test
    fun `circle and box vertex produce a diagonal normal`() {
        val manifold = collide(
            body("a-circle", Circle(1f), x = 1.5f, y = 1.5f),
            body("b-box", Box(1f, 1f)),
        )

        val component = (-1.0 / sqrt(2.0)).toFloat()
        assertVector(component, component, manifold.normal)
        assertEquals(1f - sqrt(0.5).toFloat(), manifold.points.single().penetration, EPSILON)
    }

    @Test
    fun `circle and polygon use the closest polygon feature`() {
        val manifold = collide(
            body("a-circle", Circle(1f), y = -1.5f),
            body("b-triangle", triangle()),
        )

        assertVector(0f, 1f, manifold.normal)
        assertEquals(0.5f, manifold.points.single().penetration, EPSILON)
        assertVector(0f, -0.75f, manifold.points.single().position)
    }

    @Test
    fun `inside circle witness uses closest feature in direct and reversed calls`() {
        val circle = body("a-circle", Circle(0.5f))
        val box = body("b-box", Box(1f, 1f))

        val direct = assertNotNull(ConvexNarrowphase.collide(circle, box))
        val reversed = assertNotNull(ConvexNarrowphase.collide(box, circle))

        assertEquals(direct, reversed)
        assertVector(0f, 1f, direct.normal)
        assertEquals(1.5f, direct.points.single().penetration)
        assertEquals(Vec2(0f, -0.25f), direct.points.single().position)
    }

    @Test
    fun `circle center inside a rotated box is finite and deterministic`() {
        val first = body("a-circle", Circle(0.5f), x = 0.1f)
        val second = body("b-box", Box(2f, 1f), angle = 0.3f)

        val forward = assertNotNull(ConvexNarrowphase.collide(first, second))
        val repeated = assertNotNull(ConvexNarrowphase.collide(first, second))

        assertEquals(forward, repeated)
        assertFiniteManifold(forward)
    }

    private fun collide(first: PhysicsBody, second: PhysicsBody): ContactManifold =
        assertNotNull(ConvexNarrowphase.collide(first, second))
}
