package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class UniformHashGridBroadphaseTest {

    @Test
    fun `multi-cell bodies produce each actual overlap once`() {
        val bodies = listOf(
            body("large", Box(2f, 2f), x = 0f, y = 0f),
            body("left", Circle(0.75f), x = -1.5f, y = 0f),
            body("right", Circle(0.75f), x = 1.5f, y = 0f),
            body("outside", Circle(0.25f), x = 4f, y = 0f),
        )

        val broadphase = UniformHashGridBroadphase(cellSize = 1f)
        broadphase.rebuild(bodies)

        assertEquals(
            listOf("large" to "left", "large" to "right"),
            broadphase.pairs(),
        )
    }

    @Test
    fun `negative exact and diagonal cell boundaries match brute force`() {
        val bodies = listOf(
            body("negative", Circle(0.5f), x = -1f, y = -1f),
            body("exact", Circle(0.5f), x = 0f, y = 0f),
            body("diagonal", Circle(0.25f), x = 0.5f, y = 0.5f),
        )

        val broadphase = UniformHashGridBroadphase(cellSize = 1f)
        broadphase.rebuild(bodies)

        assertEquals(
            listOf("diagonal" to "exact", "exact" to "negative"),
            broadphase.pairs(),
        )
        assertEquals(bruteForcePairs(bodies), broadphase.pairs())
    }

    @Test
    fun `same-cell bodies without AABB overlap are not candidates`() {
        val bodies = listOf(
            body("a", Circle(0.1f), x = 0.1f, y = 0.1f),
            body("b", Circle(0.1f), x = 0.8f, y = 0.8f),
        )

        val broadphase = UniformHashGridBroadphase(cellSize = 1f)
        broadphase.rebuild(bodies)

        assertEquals(0, broadphase.pairCount)
    }

    @Test
    fun `single body never produces a self pair`() {
        val broadphase = UniformHashGridBroadphase(cellSize = 0.5f)

        broadphase.rebuild(listOf(body("alone", Box(3f, 3f))))

        assertEquals(0, broadphase.pairCount)
    }

    @Test
    fun `empty rebuild clears previous results`() {
        val broadphase = UniformHashGridBroadphase(cellSize = 1f)
        broadphase.rebuild(
            listOf(
                body("a", Circle(1f)),
                body("b", Circle(1f)),
            ),
        )
        assertEquals(1, broadphase.pairCount)

        broadphase.rebuild(emptyList())

        assertEquals(0, broadphase.pairCount)
        assertFailsWith<IndexOutOfBoundsException> { broadphase.firstEntityId(0) }
        assertFailsWith<IndexOutOfBoundsException> { broadphase.secondEntityId(0) }
    }

    @Test
    fun `cell size must be finite and positive`() {
        listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY).forEach { cellSize ->
            assertFailsWith<IllegalArgumentException> {
                UniformHashGridBroadphase(cellSize)
            }
        }
    }

    @Test
    fun `duplicate entity IDs are rejected`() {
        val broadphase = UniformHashGridBroadphase(cellSize = 1f)

        assertFailsWith<IllegalArgumentException> {
            broadphase.rebuild(
                listOf(
                    body("duplicate", Circle(1f), x = -3f),
                    body("duplicate", Circle(1f), x = 3f),
                ),
            )
        }
    }

    @Test
    fun `pair accessors reject every index outside current results`() {
        val broadphase = UniformHashGridBroadphase(cellSize = 1f)
        broadphase.rebuild(
            listOf(
                body("a", Circle(1f)),
                body("b", Circle(1f)),
            ),
        )

        listOf(-1, 1, 2).forEach { index ->
            assertFailsWith<IndexOutOfBoundsException> { broadphase.firstEntityId(index) }
            assertFailsWith<IndexOutOfBoundsException> { broadphase.secondEntityId(index) }
        }
        assertEquals("a", broadphase.firstEntityId(0))
        assertEquals("b", broadphase.secondEntityId(0))
    }
}

internal fun body(
    id: String,
    shape: PhysicsShape = Circle(1f),
    x: Float = 0f,
    y: Float = 0f,
): PhysicsBody = PhysicsBody(id, shape, x, y)

internal fun UniformHashGridBroadphase.pairs(): List<Pair<String, String>> =
    List(pairCount) { index -> firstEntityId(index) to secondEntityId(index) }

internal fun bruteForcePairs(bodies: List<PhysicsBody>): List<Pair<String, String>> {
    val result = mutableListOf<Pair<String, String>>()
    for (firstIndex in bodies.indices) {
        val first = bodies[firstIndex]
        for (secondIndex in firstIndex + 1 until bodies.size) {
            val second = bodies[secondIndex]
            if (overlaps(first.aabb, second.aabb)) {
                result += if (first.entityId < second.entityId) {
                    first.entityId to second.entityId
                } else {
                    second.entityId to first.entityId
                }
            }
        }
    }
    return result.sortedWith(compareBy({ it.first }, { it.second }))
}

private fun overlaps(first: Aabb, second: Aabb): Boolean =
    first.minX <= second.maxX && first.maxX >= second.minX &&
        first.minY <= second.maxY && first.maxY >= second.minY
