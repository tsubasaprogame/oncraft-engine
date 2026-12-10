package org.oncraft.destruction.jolt

import org.junit.jupiter.api.Test
import org.oncraft.destruction.AssemblyDefinition
import org.oncraft.destruction.AssemblyId
import org.oncraft.destruction.DestructionEvent
import org.oncraft.destruction.Impact
import org.oncraft.destruction.PartDefinition
import org.oncraft.destruction.PartId
import org.oncraft.destruction.Vector3
import org.oncraft.physics.jolt.JoltShape
import org.oncraft.physics.jolt.Vec3
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BreakableAssemblyTest {

    @Test
    fun `assembly builds one body per part and one constraint per child`() {
        assumeJoltAvailable()

        zeroGravityWorld().use { world ->
            JoltDestructionDemo.create(world).use { assembly ->
                val definition = assembly.definition
                val expectedConstraints = definition.parts.count { it.parentId != null }

                assertEquals(definition.parts.size, assembly.bodyCount)
                assertEquals(expectedConstraints, assembly.constraintCount)
                assertEquals(definition.parts.size, world.bodyCount)

                val bodies = definition.parts.map { assembly.bodyOf(it.id) }
                assertEquals(bodies.size, bodies.toSet().size, "body mapping must be unique")

                for (part in definition.parts) {
                    val parentId = part.parentId ?: continue
                    val constraint = assembly.constraintOf(part.id)
                    assertNotNull(constraint)
                    assertEquals(
                        assembly.bodyOf(parentId) to assembly.bodyOf(part.id),
                        world.constraintBodies(constraint),
                    )
                }
            }
        }
    }

    @Test
    fun `explicit impulse detaches a part and removes its constraint`() {
        assumeJoltAvailable()

        zeroGravityWorld().use { world ->
            JoltDestructionDemo.create(world).use { assembly ->
                val hood = PartId("hood")
                val initialConstraints = assembly.constraintCount

                val result = assembly.applyImpulse(
                    hood,
                    Vec3(0f, 0f, 300f),
                    type = org.oncraft.destruction.DamageType.IMPACT,
                )

                assertTrue(result.detachedParts.contains(hood))
                assertTrue(assembly.state.isDetached(hood))
                assertNull(assembly.constraintOf(hood))
                assertEquals(initialConstraints - 1, assembly.constraintCount)
                assertEquals(initialConstraints - 1, world.constraintCount)
                assertFalse(assembly.state.isDestroyed)
                assertTrue(assembly.visualSnapshot().parts.first { it.partId == hood }.detached)
            }
        }
    }

    @Test
    fun `critical part survives longer than cosmetic part`() {
        assumeJoltAvailable()

        zeroGravityWorld().use { world ->
            JoltDestructionDemo.create(world).use { assembly ->
                val engine = PartId("engine")
                val hood = PartId("hood")
                val impact = Impact(100f, type = org.oncraft.destruction.DamageType.IMPACT)

                assembly.applyImpact(engine, impact)
                assembly.applyImpact(hood, impact)

                assertFalse(assembly.state.isDetached(engine))
                assertEquals(70f, assembly.state.healthOf(engine), 1e-4f)
                assertTrue(assembly.state.isDetached(hood))
                assertNull(assembly.constraintOf(hood))
            }
        }
    }

    @Test
    fun `reset restores health attachment positions and constraints`() {
        assumeJoltAvailable()

        zeroGravityWorld().use { world ->
            JoltDestructionDemo.create(world).use { assembly ->
                val hood = PartId("hood")
                val initialConstraints = assembly.constraintCount
                assembly.applyImpulse(hood, Vec3(0f, 0f, 300f))
                assertEquals(initialConstraints - 1, assembly.constraintCount)

                repeat(10) { world.stepFixed() }
                val moved = assembly.transformOf(hood)
                assertEquals(initialConstraints - 1, assembly.constraintCount)
                assertTrue(moved.position.length() > 0f)

                val snapshot = assembly.reset()

                assertEquals(initialConstraints, assembly.constraintCount)
                assertEquals(initialConstraints, world.constraintCount)
                assertEquals(assembly.definition.parts.size, world.bodyCount)
                assertFalse(assembly.state.isDetached(hood))
                assertEquals(70f, assembly.state.healthOf(hood), 1e-4f)
                assertNotNull(assembly.constraintOf(hood))
                assertEquals(Vector3.ZERO, assembly.state.deformationOf(hood))
                assertFalse(snapshot.destroyed)
                assertTrue(snapshot.parts.all { !it.detached })
                assertEquals(Vec3(0f, 0.45f, 1.4f), assembly.transformOf(hood).position)
            }
        }
    }

    @Test
    fun `contact events convert relative speed into damage`() {
        assumeJoltAvailable()

        val definition = AssemblyDefinition(
            id = AssemblyId("block"),
            parts = listOf(
                PartDefinition(
                    id = PartId("block"),
                    maxHealth = 50f,
                    mass = 20f,
                    deformationLimit = 0.1f,
                ),
            ),
        )
        val spec = BreakableAssemblySpec(
            assembly = definition,
            parts = mapOf(
                PartId("block") to BreakablePartSpec(JoltShape.Box(Vec3(0.5f, 0.5f, 0.5f))),
            ),
            minimumImpactEnergy = 1f,
        )

        gravityWorld().use { world ->
            world.createBody(
                org.oncraft.physics.jolt.JoltBodyDef(
                    shape = JoltShape.Box(Vec3(5f, 0.5f, 5f)),
                    type = org.oncraft.physics.jolt.JoltBodyType.STATIC,
                    transform = org.oncraft.physics.jolt.PhysicsTransform3(Vec3(0f, -0.5f, 0f)),
                ),
            )
            BreakableAssembly(world, spec.copy(origin = Vec3(0f, 2f, 0f))).use { assembly ->
                val results = ArrayList<org.oncraft.destruction.ImpactResult>()
                for (step in 0 until 180) {
                    world.stepFixed()
                    results += assembly.processContacts()
                }

                assertTrue(results.isNotEmpty(), "expected a contact impact")
                assertTrue(
                    results.sumOf { it.totalDamage.toDouble() } > 0.0,
                    "expected positive converted damage",
                )
                val block = PartId("block")
                assertTrue(assembly.state.isDetached(block))
                assertEquals(0f, assembly.state.healthOf(block))
            }
        }
    }

    @Test
    fun `repeated runs on the same native build are deterministic`() {
        assumeJoltAvailable()

        fun run(): Pair<String, List<DestructionEvent>> {
            zeroGravityWorld().use { world ->
                JoltDestructionDemo.create(world).use { assembly ->
                    assembly.applyImpulse(PartId("wheel-front-left"), Vec3(40f, 0f, 120f))
                    repeat(20) { world.stepFixed() }
                    assembly.applyImpact(
                        PartId("engine"),
                        Impact(120f, normal = Vector3(0f, 1f, 0f)),
                    )
                    repeat(20) { world.stepFixed() }
                    return assembly.visualSnapshot().toText() to assembly.state.drainEvents()
                }
            }
        }

        val first = run()
        val second = run()
        assertEquals(first.first, second.first)
        assertEquals(first.second, second.second)
    }

    @Test
    fun `close is idempotent and releases bodies and constraints`() {
        assumeJoltAvailable()

        zeroGravityWorld().use { world ->
            val assembly = JoltDestructionDemo.create(world)
            assertEquals(assembly.definition.parts.size, world.bodyCount)
            assertTrue(world.constraintCount > 0)

            assembly.close()
            assembly.close()

            assertTrue(assembly.isClosed)
            assertEquals(0, world.bodyCount)
            assertEquals(0, world.constraintCount)
            kotlin.test.assertFailsWith<IllegalStateException> {
                assembly.bodyOf(PartId("chassis"))
            }
        }
    }

    @Test
    fun `vehicle-free single part assembly works with no constraints`() {
        assumeJoltAvailable()

        val definition = AssemblyDefinition(
            id = AssemblyId("single"),
            parts = listOf(PartDefinition(id = PartId("only"), maxHealth = 10f)),
        )
        val spec = BreakableAssemblySpec(
            assembly = definition,
            parts = mapOf(
                PartId("only") to BreakablePartSpec(JoltShape.Sphere(0.2f)),
            ),
        )
        zeroGravityWorld().use { world ->
            BreakableAssembly(world, spec).use { assembly ->
                assertEquals(0, assembly.constraintCount)
                val result = assembly.applyImpact(PartId("only"), Impact(25f))
                assertTrue(assembly.state.isDestroyed)
                assertTrue(result.detachedParts.contains(PartId("only")))
                assertEquals(0, assembly.constraintCount)
                assertEquals(1, world.bodyCount)
            }
        }
    }

    @Test
    fun `explicit impulse on a detached part is a no-op for damage`() {
        assumeJoltAvailable()

        zeroGravityWorld().use { world ->
            JoltDestructionDemo.create(world).use { assembly ->
                val hood = PartId("hood")
                assembly.applyImpulse(hood, Vec3(0f, 0f, 300f))
                assertTrue(assembly.state.isDetached(hood))

                val result = assembly.applyImpact(hood, Impact(1_000f))
                assertEquals(0f, result.totalDamage)
                assertTrue(result.detachedParts.isEmpty())
            }
        }
    }
}
