package org.oncraft.physics.jolt

import com.github.stephengold.joltjni.JoltPhysicsObject
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JoltRuntimeTest {

    @Test
    fun `availability reports a platform and a clear reason when unsupported`() {
        val availability = JoltRuntime.availability()

        assertTrue(availability.platform.isNotBlank())
        if (availability.available) {
            assertNull(availability.reason)
            assertNotNull(availability.version)
            assertTrue(availability.version.isNotBlank())
        } else {
            assertNotNull(availability.reason)
            assertTrue(availability.reason.isNotBlank())
        }
    }

    @Test
    fun `native load is idempotent and the cleaner is running`() {
        assumeJoltAvailable()

        val first = JoltRuntime.ensureLoaded()
        val second = JoltRuntime.ensureLoaded()

        assertEquals(first, second)
        assertTrue(JoltRuntime.isLoaded())
        assertTrue(JoltPhysicsObject.isCleanerStarted())
    }

    @Test
    fun `native smoke test creates and steps a sphere`() {
        assumeJoltAvailable()

        JoltPhysicsWorld().use { world ->
            val sphere = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.5f),
                    transform = PhysicsTransform3(Vec3(0f, 5f, 0f)),
                ),
            )
            world.stepFixed()
            repeat(59) { world.stepFixed() }

            val transform = world.transform(sphere)
            assertTrue(transform.position.y < 5f)
            assertTrue(transform.position.y.isFinite())
            assertEquals(60L, world.tickCount)
        }
    }
}
