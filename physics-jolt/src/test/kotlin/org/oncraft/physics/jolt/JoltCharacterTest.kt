package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JoltCharacterTest {
    private fun worldWithGround(): JoltPhysicsWorld {
        val world = JoltPhysicsWorld()
        world.createBody(
            JoltBodyDef(
                shape = JoltShape.Box(Vec3(20f, 0.5f, 20f)),
                type = JoltBodyType.STATIC,
                transform = PhysicsTransform3(Vec3(0f, -0.5f, 0f)),
            ),
        )
        return world
    }

    private fun characterDef(x: Float = 0f, z: Float = 0f): JoltCharacterDef = JoltCharacterDef(
        shape = JoltShape.Capsule(radius = 0.35f, halfHeight = 0.55f),
        transform = PhysicsTransform3(Vec3(x, 0.9f, z)),
    )

    private fun JoltPhysicsWorld.settle(character: CharacterId, steps: Int = 180) {
        repeat(steps) {
            setCharacterLinearVelocity(character, Vec3.ZERO)
            moveCharacter(character, 1f / 60f)
        }
    }

    @Test
    fun `character settles on the ground`() {
        assumeJoltAvailable()

        worldWithGround().use { world ->
            val id = world.createCharacter(characterDef())
            val character = world.character(id)
            world.settle(id)

            val state = character.state
            assertEquals(0.9f, state.transform.position.y, 0.08f)
            assertTrue(state.supported, "character should be supported after settling")
            assertNotNull(state.groundNormal)
            assertTrue(state.groundNormal!!.y > 0.9f)
        }
    }

    @Test
    fun `character walks forward`() {
        assumeJoltAvailable()

        worldWithGround().use { world ->
            val id = world.createCharacter(characterDef())
            world.settle(id)
            val start = world.characterState(id).transform.position

            repeat(60) {
                world.setCharacterLinearVelocity(id, Vec3(2f, 0f, 0f))
                world.moveCharacter(id, 1f / 60f)
            }

            val end = world.characterState(id).transform.position
            assertTrue(end.x > start.x + 1.0f, "character should move forward, got $end")
            assertTrue(end.z < 0.2f, "character should not drift sideways, got $end")
            assertTrue(end.y > 0.7f && end.y < 1.1f, "character should stay on the floor, got $end")
        }
    }

    @Test
    fun `wall stops the character`() {
        assumeJoltAvailable()

        worldWithGround().use { world ->
            world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(0.5f, 2f, 5f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(2f, 2f, 0f)),
                ),
            )
            val id = world.createCharacter(characterDef())
            world.settle(id)

            repeat(180) {
                world.setCharacterLinearVelocity(id, Vec3(4f, 0f, 0f))
                world.moveCharacter(id, 1f / 60f)
            }

            val position = world.characterState(id).transform.position
            assertTrue(position.x < 1.6f, "character must not pass through the wall, got $position")
        }
    }

    @Test
    fun `jump leaves the ground and lands again`() {
        assumeJoltAvailable()

        worldWithGround().use { world ->
            val id = world.createCharacter(characterDef())
            world.settle(id)
            val grounded = world.characterState(id).transform.position.y

            world.setCharacterLinearVelocity(id, Vec3(0f, 5f, 0f))
            world.moveCharacter(id, 1f / 60f)
            val airborne = world.characterState(id)
            assertTrue(airborne.transform.position.y > grounded + 0.02f)
            assertFalse(airborne.supported, "an upward jump is not supported ground contact")

            repeat(120) {
                world.applyCharacterGravity(id, 1f / 60f)
                world.moveCharacter(id, 1f / 60f)
            }
            val landed = world.characterState(id)
            assertTrue(landed.supported, "expected to land, got $landed")
            assertEquals(grounded, landed.transform.position.y, 0.08f)
        }
    }

    @Test
    fun `teleport and destroy invalidate the handle`() {
        assumeJoltAvailable()

        worldWithGround().use { world ->
            val id = world.createCharacter(characterDef())
            world.teleportCharacter(id, PhysicsTransform3(Vec3(10f, 5f, -10f)))
            val teleported = world.characterState(id).transform.position
            assertEquals(10f, teleported.x, 1e-4f)
            assertEquals(5f, teleported.y, 1e-4f)

            world.destroyCharacter(id)
            assertFalse(world.isCharacterAlive(id))
            assertFailsWith<IllegalStateException> { world.characterState(id) }
        }
    }

    @Test
    fun `character simulation is deterministic`() {
        assumeJoltAvailable()

        fun run(): Vec3 {
            worldWithGround().use { world ->
                val id = world.createCharacter(characterDef())
                world.settle(id, steps = 60)
                repeat(120) {
                    world.setCharacterLinearVelocity(id, Vec3(1.5f, 0f, -0.75f))
                    world.moveCharacter(id, 1f / 60f)
                }
                return world.characterState(id).transform.position
            }
        }

        val first = run()
        val second = run()
        assertEquals(first.x, second.x, 1e-4f)
        assertEquals(first.y, second.y, 1e-4f)
        assertEquals(first.z, second.z, 1e-4f)
    }
}
