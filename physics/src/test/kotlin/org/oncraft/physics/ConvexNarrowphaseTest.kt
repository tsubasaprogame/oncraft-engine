package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConvexNarrowphaseTest {

    @Test
    fun `separated convex shapes have no manifold`() {
        val first = body("a", Box(1f, 1f))
        val second = body("b", Box(1f, 1f), x = 2.01f)

        assertNull(ConvexNarrowphase.collide(first, second))
    }

    @Test
    fun `touching box edges produce two ordered contacts`() {
        val manifold = collide(
            body("a", Box(1f, 1f)),
            body("b", Box(1f, 1f), x = 2f),
        )

        assertVector(1f, 0f, manifold.normal)
        assertEquals(2, manifold.points.size)
        assertEquals(0f, manifold.points[0].penetration, EPSILON)
        assertVector(1f, -1f, manifold.points[0].position)
        assertVector(1f, 1f, manifold.points[1].position)
    }

    @Test
    fun `overlapping box edges have midpoint witnesses and stable order`() {
        val manifold = collide(
            body("a", Box(1f, 1f)),
            body("b", Box(1f, 1f), x = 1.5f),
        )

        assertVector(1f, 0f, manifold.normal)
        assertEquals(listOf(-1f, 1f), manifold.points.map { it.position.y })
        for (point in manifold.points) {
            assertEquals(0.5f, point.penetration, EPSILON)
            assertVector(0.75f, point.position.y, point.position)
        }
    }

    @Test
    fun `convex vertex touch is clipped to one contact`() {
        val manifold = collide(
            body("a", Box(1f, 1f)),
            body("b", Box(1f, 1f), x = 2f, y = 2f),
        )

        assertEquals(1, manifold.points.size)
        assertEquals(0f, manifold.points.single().penetration, EPSILON)
        assertVector(1f, 1f, manifold.points.single().position)
    }

    @Test
    fun `rotated box vertex touching an edge has one contact`() {
        val manifold = collide(
            body("a", Box(1f, 1f)),
            body(
                "b",
                Box(1f, 1f),
                x = 1f + sqrt(2.0).toFloat(),
                angle = (Math.PI / 4).toFloat(),
            ),
        )

        assertVector(1f, 0f, manifold.normal)
        assertEquals(0f, manifold.points.single().penetration, EPSILON)
        assertEquals(1, manifold.points.size)
        assertVector(1f, 0f, manifold.points.single().position)
    }

    @Test
    fun `box and polygon use SAT and clipping`() {
        val manifold = collide(
            body("a-box", Box(1f, 1f)),
            body("b-triangle", triangle(), x = 2f),
        )

        assertVector(1f, 0f, manifold.normal)
        assertEquals(0f, manifold.points.single().penetration, EPSILON)
        assertVector(1f, -1f, manifold.points.single().position)
    }

    @Test
    fun `clockwise polygons collide with counterclockwise polygons`() {
        val clockwise = Polygon(
            listOf(Vec2(-1f, -1f), Vec2(0f, 1f), Vec2(1f, -1f)),
        )
        val manifold = collide(
            body("a-clockwise", clockwise),
            body("b-counterclockwise", triangle(), x = 1.5f),
        )

        assertFiniteManifold(manifold)
        assertTrue(manifold.points.single().penetration > 0f)
    }

    @Test
    fun `coincident convex centers use a finite deterministic manifold`() {
        val first = body("a", Box(1f, 1f), angle = 0.4f)
        val second = body("b", Box(1f, 1f), angle = 0.4f)

        val manifold = collide(first, second)

        assertEquals(manifold, ConvexNarrowphase.collide(first, second))
        assertFiniteManifold(manifold)
        assertTrue(manifold.points.size <= 2)
    }

    @Test
    fun `contained convex polygon has finite contacts and penetration`() {
        val manifold = collide(
            body("a-large", Box(4f, 4f)),
            body("b-small", triangle(), x = 0.25f, y = 0.25f, angle = 0.3f),
        )

        assertFiniteManifold(manifold)
        assertTrue(manifold.points.isNotEmpty())
        assertTrue(manifold.points.size <= 2)
        assertTrue(manifold.points.all { it.penetration > 0f })
    }

    private fun collide(first: PhysicsBody, second: PhysicsBody): ContactManifold =
        assertNotNull(ConvexNarrowphase.collide(first, second))
}
