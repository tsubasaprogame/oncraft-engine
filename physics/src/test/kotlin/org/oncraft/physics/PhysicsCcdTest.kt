package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhysicsCcdTest {

    @Test
    fun `fast continuous circle cannot tunnel through a thin obstacle`() {
        assertFastBodyStopsAtThinObstacle(Circle(0.25f))
    }

    @Test
    fun `fast continuous box cannot tunnel through a thin obstacle`() {
        assertFastBodyStopsAtThinObstacle(Box(0.25f, 0.25f))
    }

    @Test
    fun `fast continuous polygon cannot tunnel through a thin obstacle`() {
        assertFastBodyStopsAtThinObstacle(
            Polygon(listOf(Vec2(-0.25f, -0.25f), Vec2(0.25f, 0f), Vec2(-0.25f, 0.25f))),
        )
    }

    @Test
    fun `moving kinematic obstacle cannot cross a continuous dynamic body`() {
        val world = PhysicsWorld()
        val kinematic = world.addBody(
            BodyDef(
                "wall",
                Box(0.05f, 2f),
                type = BodyType.KINEMATIC,
                transform = Transform(-5f, 0f),
            ),
        )
        val dynamic = world.addBody(
            BodyDef("dynamic", Circle(0.25f), motionMode = MotionMode.CONTINUOUS),
        )

        world.setKinematicPose(kinematic.entityId, Transform(5f, 0f))
        world.step()

        assertEquals(5f, kinematic.x)
        assertEquals(5.3f, dynamic.x, 0.001f)
        assertEquals(600f, dynamic.linearVelocity.x, 0.001f)
        assertTrue(world.drainEvents().filterIsInstance<Impact>().any { it.firstEntityId == "dynamic" && it.secondEntityId == "wall" })
    }

    @Test
    fun `free moveKinematic reaches the exact target and returns the authoritative pose`() {
        val world = PhysicsWorld()
        val body = world.addBody(
            BodyDef("kinematic", Circle(0.5f), type = BodyType.KINEMATIC, transform = Transform(1f, 2f, 0.25f)),
        )
        val target = Transform(4f, -3f, 0.75f)

        val actual = world.moveKinematic(body.entityId, target)

        assertEquals(target, actual)
        assertEquals(target, body.transform)
        assertEquals(180f, body.linearVelocity.x, 0.0001f)
        assertEquals(-300f, body.linearVelocity.y, 0.0001f)
        assertEquals(30f, body.angularVelocity, 0.0001f)
    }

    @Test
    fun `constrained moveKinematic stops at time of impact and returns the actual pose`() {
        val world = PhysicsWorld()
        world.addBody(BodyDef("obstacle", Box(0.05f, 2f), type = BodyType.STATIC))
        val body = world.addBody(
            BodyDef("kinematic", Circle(0.25f), type = BodyType.KINEMATIC, transform = Transform(-5f, 0f)),
        )

        val actual = world.moveKinematic(body.entityId, Transform(5f, 0f, 0.5f))

        assertEquals(actual, body.transform)
        assertEquals(-0.3f, actual.x, 0.001f)
        assertEquals(0f, actual.y)
        assertEquals(0.5f, actual.angle)
        assertEquals(282f, body.linearVelocity.x, 0.001f)
        assertEquals(30f, body.angularVelocity, 0.0001f)
    }

    @Test
    fun `equal time of impact contacts use canonical IDs independent of insertion order`() {
        val forward = equalToiSimulation(listOf("z-obstacle", "a-obstacle"))
        val reversed = equalToiSimulation(listOf("a-obstacle", "z-obstacle"))

        assertEquals(forward, reversed)
        assertEquals(
            listOf("a-obstacle" to "mover", "mover" to "z-obstacle"),
            forward.second.map { it.firstEntityId to it.secondEntityId },
        )
    }

    @Test
    fun `simultaneous impacts are capped without allowing tunneling`() {
        val world = PhysicsWorld()
        val obstacleCount = 80
        repeat(obstacleCount) { index ->
            world.addBody(
                BodyDef(
                    "obstacle-%03d".format(index),
                    Box(0.05f, 2f),
                    type = BodyType.STATIC,
                    transform = Transform(0f, index * 4f),
                ),
            )
        }
        val mover = world.addBody(
            BodyDef(
                "mover",
                Box(0.25f, 200f),
                transform = Transform(-5f, 158f),
                motionMode = MotionMode.CONTINUOUS,
            ),
        )
        world.applyImpulse(mover.entityId, Vec2(mover.mass * 1200f, 0f))

        world.step()

        assertEquals(-0.3f, mover.x, 0.001f)
        assertTrue(world.drainEvents().filterIsInstance<Impact>().size < obstacleCount)
    }

    @Test
    fun `removed kinematic body does not leave a pending sweep for its replacement`() {
        val world = PhysicsWorld()
        val dynamic = world.addBody(
            BodyDef("dynamic", Circle(0.25f), motionMode = MotionMode.CONTINUOUS),
        )
        world.addBody(
            BodyDef("wall", Box(0.05f, 2f), type = BodyType.KINEMATIC, transform = Transform(-5f, 0f)),
        )
        world.setKinematicPose("wall", Transform(5f, 0f))
        world.removeBody("wall")
        val replacement = world.addBody(
            BodyDef("wall", Box(0.05f, 2f), type = BodyType.KINEMATIC, transform = Transform(10f, 0f)),
        )

        world.step()

        assertEquals(Transform(10f, 0f), replacement.transform)
        assertEquals(Transform(), dynamic.transform)
        assertTrue(world.drainEvents().filterIsInstance<Impact>().isEmpty())
    }

    @Test
    fun `continuous translation leaves angular integration discrete`() {
        val world = PhysicsWorld()
        val body = world.addBody(BodyDef("body", Box(0.5f, 0.5f), motionMode = MotionMode.CONTINUOUS))
        world.applyImpulse(body.entityId, Vec2(body.mass * 120f, 0f), Vec2(0f, 0.5f))

        world.step()

        assertEquals(2f, body.x)
        assertEquals(-6f, body.angle, 0.0001f)
    }

    private fun assertFastBodyStopsAtThinObstacle(shape: PhysicsShape) {
        val world = PhysicsWorld()
        world.addBody(BodyDef("obstacle", Box(0.05f, 2f), type = BodyType.STATIC))
        val mover = world.addBody(
            BodyDef(
                "mover",
                shape,
                transform = Transform(-5f, 0f),
                material = PhysicsMaterial(friction = 0f),
                motionMode = MotionMode.CONTINUOUS,
            ),
        )
        world.applyImpulse(mover.entityId, Vec2(mover.mass * 1200f, 0f))

        world.step()

        assertEquals(-0.3f, mover.x, 0.002f)
        assertEquals(0f, mover.linearVelocity.x, 0.001f)
        assertEquals(1, world.drainEvents().filterIsInstance<Impact>().size)
    }

    private fun equalToiSimulation(obstacleIds: List<String>): Pair<Transform, List<Impact>> {
        val world = PhysicsWorld()
        obstacleIds.forEach { id ->
            world.addBody(
                BodyDef(
                    id,
                    Box(0.05f, 0.5f),
                    type = BodyType.STATIC,
                    transform = Transform(0f, if (id.startsWith("a")) -0.5f else 0.5f),
                ),
            )
        }
        val mover = world.addBody(
            BodyDef(
                "mover",
                Circle(0.25f),
                transform = Transform(-5f, 0f),
                motionMode = MotionMode.CONTINUOUS,
            ),
        )
        world.applyImpulse(mover.entityId, Vec2(mover.mass * 1200f, 0f))
        world.step()
        return mover.transform to world.drainEvents().filterIsInstance<Impact>()
    }
}
