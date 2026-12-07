package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NarrowphaseDeterminismTest {

    @Test
    fun `mixed shape dispatch is symmetric and canonical`() {
        val pairs = listOf(
            body("a-circle", Circle(1f), x = 1.5f) to body("z-box", Box(1f, 1f)),
            body("a-box", Box(1f, 1f)) to body("z-triangle", triangle(), x = 1.5f),
            body("a-circle", Circle(1f)) to body("z-circle", Circle(1f), x = 1.5f),
        )

        for ((first, second) in pairs) {
            val forward = assertNotNull(ConvexNarrowphase.collide(first, second))
            val reversed = assertNotNull(ConvexNarrowphase.collide(second, first))

            assertEquals(forward, reversed)
            assertEquals(first.entityId, forward.firstEntityId)
            assertEquals(second.entityId, forward.secondEntityId)
        }
    }

    @Test
    fun `body insertion permutations produce identical ordered manifolds`() {
        val bodies = listOf(
            body("circle", Circle(1f), x = 1.5f),
            body("box", Box(1f, 1f)),
            body("triangle", triangle(), x = 1.5f),
            body("remote", Circle(0.5f), x = 20f),
        )
        val expected = broadphaseManifolds(bodies)

        assertEquals(expected, broadphaseManifolds(bodies.reversed()))
        assertEquals(expected, broadphaseManifolds(listOf(bodies[2], bodies[0], bodies[3], bodies[1])))
        assertTrue(expected.isNotEmpty())
    }

    @Test
    fun `all degenerate contact cases stay finite`() {
        val cases = listOf(
            body("a", Circle(2f)) to body("b", Circle(1f)),
            body("a", Circle(0.5f)) to body("b", Box(2f, 2f), angle = 0.7f),
            body("a", Box(1f, 1f)) to body("b", Box(1f, 1f)),
            body("a", triangle()) to body("b", triangle()),
            body("a", Box(1f, 1f)) to body("b", Box(1f, 1f), x = 2f, y = 2f),
        )

        for ((first, second) in cases) {
            val manifold = assertNotNull(ConvexNarrowphase.collide(first, second))
            assertFiniteManifold(manifold)
            assertEquals(manifold, ConvexNarrowphase.collide(second, first))
        }
    }

    private fun broadphaseManifolds(bodies: List<PhysicsBody>): List<ContactManifold> {
        val broadphase = UniformHashGridBroadphase(cellSize = 2f)
        broadphase.rebuild(bodies)
        val byId = bodies.associateBy { it.entityId }
        return List(broadphase.pairCount) { index ->
            val first = byId.getValue(broadphase.firstEntityId(index))
            val second = byId.getValue(broadphase.secondEntityId(index))
            ConvexNarrowphase.collide(first, second)
        }.filterNotNull()
    }
}

internal const val EPSILON = 0.0001f

internal fun body(
    id: String,
    shape: PhysicsShape,
    x: Float = 0f,
    y: Float = 0f,
    angle: Float = 0f,
): PhysicsBody = PhysicsBody(entityId = id, shape = shape, x = x, y = y, angle = angle)

internal fun triangle(): Polygon = Polygon(
    listOf(Vec2(-1f, -1f), Vec2(1f, -1f), Vec2(0f, 1f)),
)

internal fun assertVector(expectedX: Float, expectedY: Float, actual: Vec2) {
    assertEquals(expectedX, actual.x, EPSILON)
    assertEquals(expectedY, actual.y, EPSILON)
}

internal fun assertFiniteManifold(manifold: ContactManifold) {
    assertTrue(manifold.normal.x.isFinite())
    assertTrue(manifold.normal.y.isFinite())
    assertEquals(1f, manifold.normal.x * manifold.normal.x + manifold.normal.y * manifold.normal.y, EPSILON)
    assertTrue(manifold.points.isNotEmpty())
    assertTrue(manifold.points.size <= 2)
    for (point in manifold.points) {
        assertTrue(point.position.x.isFinite())
        assertTrue(point.position.y.isFinite())
        assertTrue(point.penetration.isFinite())
        assertTrue(point.penetration >= 0f)
    }
}
