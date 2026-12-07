package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhysicsWorldDynamicsTest {

    @Test
    fun `force and off centre impulse produce dynamic linear and angular response`() {
        val forceWorld = PhysicsWorld()
        val forced = forceWorld.addBody(BodyDef("forced", Box(1f, 1f)))

        forceWorld.applyForce("forced", Vec2(8f, 0f))
        forceWorld.step()

        assertVector(8f / forced.mass / 60f, 0f, forced.linearVelocity)
        assertEquals(forced.linearVelocity.x / 60f, forced.x, EPSILON)

        val impulseWorld = PhysicsWorld()
        val impulsed = impulseWorld.addBody(BodyDef("impulsed", Box(1f, 1f)))
        impulseWorld.applyImpulse("impulsed", Vec2(1f, 0f), Vec2(0f, 1f))

        assertVector(0.25f, 0f, impulsed.linearVelocity)
        assertEquals(-0.375f, impulsed.angularVelocity, EPSILON)
        impulseWorld.step()
        assertEquals(0.25f / 60f, impulsed.x, EPSILON)
        assertEquals(-0.375f / 60f, impulsed.angle, EPSILON)
    }

    @Test
    fun `static and kinematic bodies ignore forces and impulses`() {
        val world = PhysicsWorld()
        val static = world.addBody(BodyDef("static", Box(1f, 1f), type = BodyType.STATIC))
        val kinematic = world.addBody(BodyDef("kinematic", Box(1f, 1f), type = BodyType.KINEMATIC))

        for (id in listOf("static", "kinematic")) {
            world.applyForce(id, Vec2(10f, 5f), Vec2(0f, 1f))
            world.applyImpulse(id, Vec2(10f, 5f), Vec2(0f, 1f))
        }
        world.step()

        for (body in listOf(static, kinematic)) {
            assertEquals(Transform(), body.transform)
            assertEquals(Vec2(0f, 0f), body.linearVelocity)
            assertEquals(0f, body.angularVelocity)
        }
    }

    @Test
    fun `restitution reverses incoming dynamic velocity without moving static body`() {
        val world = PhysicsWorld()
        val material = PhysicsMaterial(restitution = 1f, friction = 0f)
        val dynamic = world.addBody(
            BodyDef("a-dynamic", Circle(0.5f), transform = Transform(-0.5f, 0f), material = material),
        )
        val static = world.addBody(
            BodyDef("b-static", Circle(0.5f), type = BodyType.STATIC, transform = Transform(0.5f, 0f), material = material),
        )
        world.applyImpulse(dynamic.entityId, Vec2(dynamic.mass * 6f, 0f))

        world.step()

        assertEquals(-6f, dynamic.linearVelocity.x, 0.001f)
        assertEquals(0f, dynamic.linearVelocity.y, EPSILON)
        assertEquals(Transform(0.5f, 0f), static.transform)
        val impact = world.drainEvents().filterIsInstance<Impact>().single()
        assertTrue(impact.normalImpulse > 0f)
        assertEquals("a-dynamic", impact.firstEntityId)
        assertEquals("b-static", impact.secondEntityId)
    }

    @Test
    fun `tangent friction reduces sliding using the normal impulse`() {
        val world = PhysicsWorld()
        val material = PhysicsMaterial(friction = 1f)
        world.addBody(
            BodyDef("ground", Box(10f, 0.5f), type = BodyType.STATIC, transform = Transform(0f, -0.5f), material = material),
        )
        val sliding = world.addBody(
            BodyDef("sliding", Circle(0.5f), transform = Transform(0f, 0.45f), material = material),
        )
        world.applyImpulse("sliding", Vec2(sliding.mass * 4f, -sliding.mass * 2f))

        world.step()

        assertTrue(sliding.linearVelocity.x > 0f)
        assertTrue(sliding.linearVelocity.x < 4f)
        assertEquals(0f, sliding.linearVelocity.y, 0.001f)
        assertTrue(world.drainEvents().filterIsInstance<Impact>().single().tangentImpulse != 0f)
    }

    @Test
    fun `linear and angular damping use the configured fixed dt`() {
        val world = PhysicsWorld()
        val body = world.addBody(
            BodyDef("body", Circle(1f), linearDamping = 2f, angularDamping = 3f),
        )
        world.applyImpulse("body", Vec2(body.mass * 3f, 0f), Vec2(0f, 1f))

        world.step()

        val dt = world.config.fixedDt
        assertEquals(3f / (1f + 2f * dt), body.linearVelocity.x, EPSILON)
        assertEquals(-6f / (1f + 3f * dt), body.angularVelocity, EPSILON)
    }

    @Test
    fun `moving kinematic body pushes dynamic body without receiving solver impulse`() {
        val world = PhysicsWorld()
        val kinematic = world.addBody(
            BodyDef("a-pusher", Box(0.5f, 0.5f), type = BodyType.KINEMATIC, transform = Transform(-1.25f, 0f)),
        )
        val dynamic = world.addBody(BodyDef("b-crate", Box(0.5f, 0.5f), material = PhysicsMaterial(friction = 0f)))
        world.setKinematicPose(kinematic.entityId, Transform(-0.9f, 0f))
        val kinematicVelocity = kinematic.linearVelocity

        world.step()

        assertEquals(21f, kinematicVelocity.x, EPSILON)
        assertEquals(kinematicVelocity, kinematic.linearVelocity)
        assertEquals(Transform(-0.9f, 0f), kinematic.transform)
        assertTrue(dynamic.linearVelocity.x > 0f)
        assertTrue(dynamic.x > 0f)
    }

    @Test
    fun `penetration correction separates dynamic body from static body`() {
        val world = PhysicsWorld()
        val dynamic = world.addBody(BodyDef("a-dynamic", Box(1f, 1f)))
        world.addBody(
            BodyDef("b-static", Box(1f, 1f), type = BodyType.STATIC, transform = Transform(1.5f, 0f)),
        )

        world.step()

        assertTrue(dynamic.x < -0.3f)
        assertEquals(0f, dynamic.linearVelocity.x)
    }

    @Test
    fun `impacts are ordered and emitted once per contact pair each step`() {
        val world = PhysicsWorld()
        for ((index, pair) in listOf("a" to "b", "c" to "d").withIndex()) {
            val origin = index * 10f
            world.addBody(BodyDef(pair.first, Circle(1f), transform = Transform(origin, 0f)))
            world.addBody(
                BodyDef(pair.second, Circle(1f), type = BodyType.STATIC, transform = Transform(origin + 1.9f, 0f)),
            )
        }

        repeat(2) { iteration ->
            world.step()
            val events = world.drainEvents().filterIsInstance<Impact>()
            assertEquals(listOf("a" to "b", "c" to "d"), events.map { it.firstEntityId to it.secondEntityId })
            assertEquals(iteration + 1L, events.first().stepIndex)
            assertTrue(events.all { it.normalImpulse.isFinite() && it.tangentImpulse.isFinite() })
            assertTrue(world.drainEvents().filterIsInstance<Impact>().isEmpty())
        }
    }

    @Test
    fun `shuffled insertion produces identical ordered states and impacts`() {
        val definitions = listOf(
            BodyDef("a", Circle(0.75f), transform = Transform(-1f, 0f), linearDamping = 0.1f),
            BodyDef("b", Circle(0.75f), transform = Transform(0f, 0.2f), material = PhysicsMaterial(restitution = 0.4f)),
            BodyDef("c", Box(0.75f, 0.75f), transform = Transform(1f, 0f), angularDamping = 0.2f),
            BodyDef("d", Circle(0.75f), transform = Transform(0f, 1.2f)),
        )
        val forward = simulate(definitions)
        val reversed = simulate(definitions.reversed())
        val shuffled = simulate(listOf(definitions[2], definitions[0], definitions[3], definitions[1]))

        assertEquals(forward, reversed)
        assertEquals(forward, shuffled)
        assertTrue(forward.events.isNotEmpty())
    }

    private fun simulate(definitions: List<BodyDef>): SimulationResult {
        val world = PhysicsWorld()
        definitions.forEach(world::addBody)
        for (id in definitions.map { it.entityId }.sorted()) {
            world.applyImpulse(id, Vec2(0.25f, -0.1f), Vec2(0f, 0.25f))
        }
        val events = mutableListOf<Impact>()
        repeat(20) {
            world.step()
            events += world.drainEvents().filterIsInstance<Impact>()
        }
        return SimulationResult(
            world.bodies.map {
                BodySnapshot(it.entityId, it.transform, it.linearVelocity, it.angularVelocity)
            },
            events,
        )
    }

    private data class SimulationResult(val bodies: List<BodySnapshot>, val events: List<Impact>)

    private data class BodySnapshot(
        val id: String,
        val transform: Transform,
        val velocity: Vec2,
        val angularVelocity: Float,
    )
}
