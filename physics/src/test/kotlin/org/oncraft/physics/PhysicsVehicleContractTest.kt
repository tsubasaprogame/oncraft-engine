package org.oncraft.physics

import org.junit.jupiter.api.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PhysicsVehicleContractTest {

    @Test
    fun `ground vehicle is only a damped dynamic box driven by force and material friction`() {
        val world = PhysicsWorld()
        world.addBody(
            BodyDef(
                entityId = "ground",
                shape = Box(100f, 0.5f),
                type = BodyType.STATIC,
                transform = Transform(0f, -0.5f),
                material = PhysicsMaterial(friction = 0.8f),
            ),
        )
        val vehicle = world.addBody(
            BodyDef(
                entityId = "vehicle",
                shape = Box(0.75f, 0.25f),
                transform = Transform(0f, 0.26f),
                material = PhysicsMaterial(density = 2f, friction = 0.8f),
                linearDamping = 0.2f,
                angularDamping = 0.4f,
            ),
        )

        repeat(120) {
            world.applyForce(
                entityId = "vehicle",
                force = Vec2(16f, -12f),
                worldPoint = Vec2(vehicle.x - 0.5f, vehicle.y),
            )
            world.step()
        }

        assertTrue(vehicle.x > 0.5f, "Vehicle state: ${vehicle.transform}, ${vehicle.linearVelocity}, ${vehicle.angularVelocity}")
        assertNotEquals(0f, vehicle.angle)
        assertTrue(vehicle.y.isFinite() && vehicle.angle.isFinite())
        assertTrue(vehicle.linearVelocity.x.isFinite() && vehicle.linearVelocity.y.isFinite())
        assertTrue(vehicle.angularVelocity.isFinite())
        assertTrue(world.drainEvents().filterIsInstance<Impact>().all { it.firstEntityId == "ground" || it.secondEntityId == "ground" })
    }
}
