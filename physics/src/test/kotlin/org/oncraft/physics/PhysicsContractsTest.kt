package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhysicsContractsTest {

    @Test
    fun `collision filtering requires mutual category and mask inclusion`() {
        val first = CollisionFilter(categoryBits = 0x1, maskBits = 0x2)
        val second = CollisionFilter(categoryBits = 0x2, maskBits = 0x1)

        assertTrue(first.collidesWith(second))
        assertTrue(second.collidesWith(first))
    }

    @Test
    fun `one-way mask inclusion does not allow a collision`() {
        val first = CollisionFilter(categoryBits = 0x1, maskBits = 0x0)
        val second = CollisionFilter(categoryBits = 0x2, maskBits = 0x1)

        assertFalse(first.collidesWith(second))
        assertFalse(second.collidesWith(first))
        assertFalse(first.collidesWith(CollisionFilter(categoryBits = 0x4, maskBits = -1)))
    }

    @Test
    fun `fixed dt must be finite and positive`() {
        for (value in invalidPositiveValues) {
            assertFailsWith<IllegalArgumentException> { PhysicsConfig(fixedDt = value) }
        }
    }

    @Test
    fun `transform components must be finite`() {
        for (value in invalidFiniteValues) {
            assertFailsWith<IllegalArgumentException> { Transform(x = value) }
            assertFailsWith<IllegalArgumentException> { Transform(y = value) }
            assertFailsWith<IllegalArgumentException> { Transform(angle = value) }
        }
    }

    @Test
    fun `material density and friction must be finite with positive density`() {
        for (value in invalidPositiveValues) {
            assertFailsWith<IllegalArgumentException> { PhysicsMaterial(density = value) }
        }
        for (value in invalidNonNegativeValues) {
            assertFailsWith<IllegalArgumentException> { PhysicsMaterial(friction = value) }
        }
    }

    @Test
    fun `restitution must be finite and normalized`() {
        for (value in invalidNonNegativeValues + 1.01f) {
            assertFailsWith<IllegalArgumentException> { PhysicsMaterial(restitution = value) }
        }
    }

    @Test
    fun `body IDs must not be blank`() {
        for (entityId in listOf("", " ", "\t\n")) {
            assertFailsWith<IllegalArgumentException> {
                BodyDef(entityId = entityId, shape = Circle(1f))
            }
        }
    }

    @Test
    fun `body damping must be finite and non-negative`() {
        for (value in invalidNonNegativeValues) {
            assertFailsWith<IllegalArgumentException> {
                BodyDef(entityId = "body", shape = Circle(1f), linearDamping = value)
            }
            assertFailsWith<IllegalArgumentException> {
                BodyDef(entityId = "body", shape = Circle(1f), angularDamping = value)
            }
        }
    }

    private companion object {
        val invalidFiniteValues = listOf(
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
        )
        val invalidPositiveValues = invalidFiniteValues + listOf(0f, -1f)
        val invalidNonNegativeValues = invalidFiniteValues + -1f
    }
}
