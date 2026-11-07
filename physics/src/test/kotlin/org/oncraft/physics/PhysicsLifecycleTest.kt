package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PhysicsLifecycleTest {

    @Test
    fun `impact processing can request destruction and fragments for the next step`() {
        val world = PhysicsWorld()
        val dynamic = world.addBody(
            BodyDef(
                "a-dynamic",
                Circle(0.5f),
                transform = Transform(-0.5f, 0f),
                material = PhysicsMaterial(friction = 0f),
            ),
        )
        world.addBody(
            BodyDef("b-static", Circle(0.5f), type = BodyType.STATIC, transform = Transform(0.5f, 0f)),
        )
        world.applyImpulse(dynamic.entityId, Vec2(dynamic.mass * 6f, 0f))
        world.step()

        for (event in world.drainEvents()) {
            if (event is Impact) {
                world.destroyBody(dynamic.entityId)
                world.spawnFragment(fragmentDef("fragment"), Vec2(2f, 0f), 3f)
            }
        }

        assertSame(dynamic, world.body(dynamic.entityId))
        assertNull(world.body("fragment"))
        assertTrue(world.drainEvents().isEmpty())

        world.step()

        assertNull(world.body(dynamic.entityId))
        assertNotNull(world.body("fragment"))
        assertEquals(
            listOf(BodyDestroyed(2L, "a-dynamic"), FragmentSpawned(2L, "fragment")),
            world.drainEvents(),
        )
    }

    @Test
    fun `fragment activates with supplied definition and velocities on the next step`() {
        val world = PhysicsWorld()
        val material = PhysicsMaterial(density = 2f, friction = 0.4f, restitution = 0.25f)
        val filter = CollisionFilter(categoryBits = 0x2, maskBits = 0x4)
        val definition = BodyDef(
            entityId = "fragment",
            shape = Box(2f, 1f),
            transform = Transform(3f, -2f, 0.5f),
            material = material,
            filter = filter,
            motionMode = MotionMode.CONTINUOUS,
            linearDamping = 0.1f,
            angularDamping = 0.2f,
        )

        world.spawnFragment(definition, Vec2(6f, -3f), 12f)

        assertNull(world.body("fragment"))
        assertTrue(world.drainEvents().isEmpty())
        world.step()

        val fragment = assertNotNull(world.body("fragment"))
        assertEquals(BodyType.DYNAMIC, fragment.type)
        assertEquals(Box(2f, 1f), fragment.shape)
        assertEquals(material, fragment.material)
        assertEquals(filter, fragment.filter)
        assertEquals(MotionMode.CONTINUOUS, fragment.motionMode)
        assertEquals(0.1f, fragment.linearDamping)
        assertEquals(0.2f, fragment.angularDamping)
        assertEquals(6f / (1f + 0.1f / 60f), fragment.linearVelocity.x, 0.0001f)
        assertEquals(-3f / (1f + 0.1f / 60f), fragment.linearVelocity.y, 0.0001f)
        assertEquals(12f / (1f + 0.2f / 60f), fragment.angularVelocity, 0.0001f)
        assertEquals(3f + fragment.linearVelocity.x / 60f, fragment.x, 0.0001f)
        assertEquals(-2f + fragment.linearVelocity.y / 60f, fragment.y, 0.0001f)
        assertEquals(0.5f + fragment.angularVelocity / 60f, fragment.angle, 0.0001f)
        assertEquals(listOf(FragmentSpawned(1L, "fragment")), world.drainEvents())
    }

    @Test
    fun `duplicate lifecycle commands are deterministic and emit only the first result`() {
        val world = PhysicsWorld()
        world.addBody(BodyDef("source", Circle(1f)))
        val existing = world.addBody(BodyDef("existing", Circle(1f), transform = Transform(10f, 0f)))

        world.destroyBody("source")
        world.destroyBody("source")
        world.spawnFragment(fragmentDef("fragment", Circle(1f)), Vec2(1f, 0f), 2f)
        world.spawnFragment(fragmentDef("fragment", Circle(9f)), Vec2(99f, 0f), 20f)
        world.spawnFragment(fragmentDef("existing"), Vec2(5f, 0f), 0f)
        world.step()

        val fragment = assertNotNull(world.body("fragment"))
        assertEquals(Circle(1f), fragment.shape)
        assertSame(existing, world.body("existing"))
        assertEquals(Vec2(1f, 0f), fragment.linearVelocity)
        assertEquals(
            listOf(BodyDestroyed(1L, "source"), FragmentSpawned(1L, "fragment")),
            world.drainEvents(),
        )

        world.destroyBody("source")
        world.spawnFragment(fragmentDef("fragment"), Vec2(50f, 0f), 0f)
        world.step()
        assertTrue(world.drainEvents().isEmpty())
        assertSame(fragment, world.body("fragment"))
    }

    @Test
    fun `lifecycle events use canonical ID order independent of request order`() {
        val forward = lifecycleSimulation(
            destructionIds = listOf("a-source", "z-source"),
            fragmentIds = listOf("a-fragment", "z-fragment"),
        )
        val reversed = lifecycleSimulation(
            destructionIds = listOf("z-source", "a-source"),
            fragmentIds = listOf("z-fragment", "a-fragment"),
        )

        assertEquals(forward, reversed)
        assertEquals(
            listOf(
                BodyDestroyed(1L, "a-source"),
                BodyDestroyed(1L, "z-source"),
                FragmentSpawned(1L, "a-fragment"),
                FragmentSpawned(1L, "z-fragment"),
            ),
            forward,
        )
    }

    @Test
    fun `spawned fragment participates as an ordinary dynamic body in its activation step`() {
        val world = PhysicsWorld()
        world.addBody(
            BodyDef(
                "b-static",
                Circle(0.5f),
                type = BodyType.STATIC,
                transform = Transform(0.5f, 0f),
                material = PhysicsMaterial(friction = 0f, restitution = 1f),
            ),
        )
        world.spawnFragment(
            BodyDef(
                "a-fragment",
                Circle(0.5f),
                transform = Transform(-0.5f, 0f),
                material = PhysicsMaterial(friction = 0f, restitution = 1f),
            ),
            Vec2(6f, 0f),
            0f,
        )

        world.step()

        val fragment = assertNotNull(world.body("a-fragment"))
        assertEquals(-6f, fragment.linearVelocity.x, 0.001f)
        val events = world.drainEvents()
        assertEquals(FragmentSpawned(1L, "a-fragment"), events.first())
        val impact = events.filterIsInstance<Impact>().single()
        assertEquals("a-fragment", impact.firstEntityId)
        assertEquals("b-static", impact.secondEntityId)
        assertTrue(impact.normalImpulse > 0f)
    }

    @Test
    fun `fragment definitions must be dynamic and have finite angular velocity`() {
        val world = PhysicsWorld()

        assertFailsWith<IllegalArgumentException> {
            world.spawnFragment(fragmentDef("static").copy(type = BodyType.STATIC), Vec2(0f, 0f), 0f)
        }
        assertFailsWith<IllegalArgumentException> {
            world.spawnFragment(fragmentDef("infinite"), Vec2(0f, 0f), Float.POSITIVE_INFINITY)
        }

        assertTrue(world.bodies.isEmpty())
        world.step()
        assertTrue(world.drainEvents().isEmpty())
    }

    private fun lifecycleSimulation(
        destructionIds: List<String>,
        fragmentIds: List<String>,
    ): List<PhysicsEvent> {
        val world = PhysicsWorld()
        world.addBody(BodyDef("a-source", Circle(1f)))
        world.addBody(BodyDef("z-source", Circle(1f), transform = Transform(10f, 0f)))
        for (id in fragmentIds) {
            val x = if (id.startsWith("a")) 0f else 10f
            world.spawnFragment(fragmentDef(id, transform = Transform(x, 20f)), Vec2(0f, 0f), 0f)
        }
        for (id in destructionIds) {
            world.destroyBody(id)
        }
        world.step()
        return world.drainEvents()
    }

    private fun fragmentDef(
        entityId: String,
        shape: PhysicsShape = Circle(0.25f),
        transform: Transform = Transform(0f, 20f),
    ) = BodyDef(entityId = entityId, shape = shape, transform = transform)
}
