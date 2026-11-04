package org.oncraft.physics

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class PhysicsWorldTest {

    @Test
    fun `add body preserves generic body definition contracts`() {
        val world = PhysicsWorld()
        val material = PhysicsMaterial(density = 2f, friction = 0.4f, restitution = 0.25f)
        val filter = CollisionFilter(categoryBits = 0x2, maskBits = 0x4)

        val body = world.addBody(
            BodyDef(
                entityId = "body",
                shape = Box(2f, 1f),
                type = BodyType.KINEMATIC,
                transform = Transform(3f, -2f, 0.5f),
                material = material,
                filter = filter,
                motionMode = MotionMode.CONTINUOUS,
                linearDamping = 0.1f,
                angularDamping = 0.2f,
            ),
        )

        assertSame(body, world.body("body"))
        assertEquals(BodyType.KINEMATIC, body.type)
        assertEquals(Transform(3f, -2f, 0.5f), body.transform)
        assertEquals(material, body.material)
        assertEquals(filter, body.filter)
        assertEquals(MotionMode.CONTINUOUS, body.motionMode)
        assertEquals(0.1f, body.linearDamping)
        assertEquals(0.2f, body.angularDamping)
    }

    @Test
    fun `duplicate IDs are rejected without replacing the original body`() {
        val world = PhysicsWorld()
        val original = world.addBody(bodyDef("same", Circle(1f)))

        assertFailsWith<IllegalArgumentException> {
            world.addBody(bodyDef("same", Circle(9f)))
        }

        assertSame(original, world.body("same"))
        assertEquals(Circle(1f), original.shape)
    }

    @Test
    fun `body order is canonical for forward and reversed insertion`() {
        val ids = listOf("delta", "alpha", "charlie", "bravo")
        val forward = worldWith(ids)
        val reversed = worldWith(ids.reversed())

        val expected = listOf("alpha", "bravo", "charlie", "delta")
        assertEquals(expected, forward.bodies.map { it.entityId })
        assertEquals(expected, reversed.bodies.map { it.entityId })
    }

    @Test
    fun `remove body returns the removed instance and preserves canonical order`() {
        val world = worldWith(listOf("charlie", "alpha", "bravo"))
        val removed = world.body("bravo")

        assertSame(removed, world.removeBody("bravo"))
        assertNull(world.body("bravo"))
        assertNull(world.removeBody("missing"))
        assertEquals(listOf("alpha", "charlie"), world.bodies.map { it.entityId })
    }

    @Test
    fun `kinematic pose is authoritative and updates cached bounds`() {
        val world = PhysicsWorld()
        val body = world.addBody(
            bodyDef("kinematic", Box(2f, 1f), type = BodyType.KINEMATIC),
        )

        world.setKinematicPose("kinematic", Transform(4f, 5f, 0f))

        assertEquals(Transform(4f, 5f, 0f), body.transform)
        assertEquals(Aabb(2f, 4f, 6f, 6f), body.aabb)
    }

    @Test
    fun `kinematic pose rejects missing and non-kinematic bodies`() {
        val world = PhysicsWorld()
        world.addBody(bodyDef("static", Circle(1f), type = BodyType.STATIC))
        world.addBody(bodyDef("dynamic", Circle(1f), type = BodyType.DYNAMIC))

        for (entityId in listOf("missing", "static", "dynamic")) {
            assertFailsWith<IllegalArgumentException> {
                world.setKinematicPose(entityId, Transform())
            }
        }
    }

    @Test
    fun `step advances exactly one configured fixed step`() {
        val config = PhysicsConfig(fixedDt = 1f / 60f)
        val world = PhysicsWorld(config)

        assertEquals(0L, world.stepIndex)
        world.step()
        assertEquals(1L, world.stepIndex)
        world.step()
        assertEquals(2L, world.stepIndex)
        assertSame(config, world.config)
    }

    @Test
    fun `kinematic only steps skip unused collision work`() {
        val world = PhysicsWorld()
        repeat(12) { index ->
            world.addBody(
                bodyDef(
                    entityId = "kinematic-$index",
                    shape = Circle(50f),
                    type = BodyType.KINEMATIC,
                ).copy(transform = Transform(index * 1_000f, 0f)),
            )
        }

        assertTimeoutPreemptively(Duration.ofSeconds(1)) {
            repeat(80) { world.step() }
        }
        assertEquals(80L, world.stepIndex)
    }

    private fun worldWith(ids: List<String>): PhysicsWorld {
        val world = PhysicsWorld()
        for (id in ids) {
            world.addBody(bodyDef(id, Circle(1f)))
        }
        return world
    }

    private fun bodyDef(
        entityId: String,
        shape: PhysicsShape,
        type: BodyType = BodyType.DYNAMIC,
    ) = BodyDef(entityId = entityId, shape = shape, type = type)
}
