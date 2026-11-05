package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PhysicsBodyMassTest {

    @Test
    fun `circle mass and inertia derive from area and density`() {
        val body = dynamicBody(Circle(2f), density = 3f)

        assertMass(body, expectedMass = 37.699112f, expectedInertia = 75.398224f)
    }

    @Test
    fun `box mass and inertia derive from dimensions and density`() {
        val body = dynamicBody(Box(2f, 1f), density = 3f)

        assertMass(body, expectedMass = 24f, expectedInertia = 40f)
    }

    @Test
    fun `polygon mass and origin inertia derive from vertices and density`() {
        val triangle = Polygon(listOf(Vec2(0f, 0f), Vec2(2f, 0f), Vec2(0f, 2f)))

        val body = dynamicBody(triangle, density = 3f)

        assertMass(body, expectedMass = 6f, expectedInertia = 8f)
    }

    @Test
    fun `clockwise polygon has identical mass properties`() {
        val clockwise = Polygon(listOf(Vec2(0f, 2f), Vec2(2f, 0f), Vec2(0f, 0f)))

        val body = dynamicBody(clockwise, density = 3f)

        assertMass(body, expectedMass = 6f, expectedInertia = 8f)
    }

    @Test
    fun `static and kinematic bodies have zero inverse mass and inertia for every shape`() {
        val shapes = listOf(
            Circle(2f),
            Box(2f, 1f),
            Polygon(listOf(Vec2(0f, 0f), Vec2(2f, 0f), Vec2(0f, 2f))),
        )

        for (type in listOf(BodyType.STATIC, BodyType.KINEMATIC)) {
            for (shape in shapes) {
                val body = PhysicsWorld().addBody(
                    BodyDef(entityId = "body", shape = shape, type = type),
                )
                assertEquals(0f, body.inverseMass, "$type $shape inverseMass")
                assertEquals(0f, body.inverseInertia, "$type $shape inverseInertia")
            }
        }
    }

    @Test
    fun `dynamic mass properties must be finite and positive`() {
        val world = PhysicsWorld()

        assertFailsWith<IllegalArgumentException> {
            world.addBody(
                BodyDef(
                    entityId = "overflow",
                    shape = Circle(Float.MAX_VALUE),
                    type = BodyType.DYNAMIC,
                    material = PhysicsMaterial(density = Float.MAX_VALUE),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            world.addBody(
                BodyDef(
                    entityId = "underflow",
                    shape = Circle(Float.MIN_VALUE),
                    type = BodyType.DYNAMIC,
                    material = PhysicsMaterial(density = Float.MIN_VALUE),
                ),
            )
        }
    }

    @Test
    fun `dynamic inverse mass properties must be finite`() {
        val world = PhysicsWorld()

        assertFailsWith<IllegalArgumentException> {
            world.addBody(
                BodyDef(
                    entityId = "inverse-overflow",
                    shape = Circle(1f),
                    type = BodyType.DYNAMIC,
                    material = PhysicsMaterial(density = 1e-42f),
                ),
            )
        }
    }

    private fun dynamicBody(shape: PhysicsShape, density: Float): PhysicsBody =
        PhysicsWorld().addBody(
            BodyDef(
                entityId = "dynamic",
                shape = shape,
                type = BodyType.DYNAMIC,
                material = PhysicsMaterial(density = density),
            ),
        )

    private fun assertMass(body: PhysicsBody, expectedMass: Float, expectedInertia: Float) {
        assertTrue(body.mass.isFinite() && body.mass > 0f)
        assertTrue(body.inertia.isFinite() && body.inertia > 0f)
        assertEquals(expectedMass, body.mass, EPSILON)
        assertEquals(expectedInertia, body.inertia, EPSILON)
        assertEquals(1f / expectedMass, body.inverseMass, EPSILON)
        assertEquals(1f / expectedInertia, body.inverseInertia, EPSILON)
    }

    private companion object {
        const val EPSILON = 0.00001f
    }
}
