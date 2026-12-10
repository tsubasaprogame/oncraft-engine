package org.oncraft.destruction.demo

import org.junit.jupiter.api.Test
import org.oncraft.destruction.PartId
import org.oncraft.destruction.Vector3
import org.oncraft.destruction.jolt.AssemblyVisualSnapshot
import org.oncraft.destruction.jolt.JoltDestructionDemo
import org.oncraft.destruction.jolt.PartVisualSnapshot
import org.oncraft.physics.jolt.BodyId
import org.oncraft.physics.jolt.Quat
import org.oncraft.physics.jolt.Vec3
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderMeshKind
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DestructionDemoSceneTest {

    @Test
    fun `scene maps every part to a stable box entity with a distinct palette colour`() {
        val spec = JoltDestructionDemo.spec()
        val scene = DestructionDemoScene(spec)
        val assembly = syntheticSnapshot()

        val snapshot = scene.snapshot(sequence = 7L, tick = 0L, assembly = assembly)

        assertEquals(DestructionDemoScene.SYSTEM_ID, snapshot.systemId)
        assertEquals(7L, snapshot.sequence)
        assertEquals(0L, snapshot.tick)
        assertEquals(EXPECTED_IDS, snapshot.entities.map { it.id })
        assertEquals(EXPECTED_IDS.size, assembly.parts.size + 1)

        val camera = requireNotNull(snapshot.camera)
        assertEquals(RenderCameraMode.CHASE, camera.mode)
        assertEquals(DestructionDemoScene.CHASSIS_ENTITY_ID, camera.targetId)
        assertEquals(9.0, camera.distance)
        assertEquals(4.5, camera.height)

        val base = snapshot.entities.first()
        assertEquals(DestructionDemoScene.BASE_ID, base.id)
        assertEquals(RenderMeshKind.BOX, base.mesh)

        val partEntities = snapshot.entities.drop(1)
        assertTrue(partEntities.all { it.mesh == RenderMeshKind.BOX })
        assertTrue(partEntities.all { it.layer == DestructionDemoScene.PART_LAYER })
        assertEquals(
            partEntities.size,
            partEntities.map { "${it.baseColor.r},${it.baseColor.g},${it.baseColor.b}" }.toSet().size,
            "every demo part should have its own colour",
        )

        for (part in assembly.parts) {
            val entity = snapshot.entities.single { it.id == DestructionDemoScene.entityId(part.partId) }
            assertEquals(scene.colorFor(part.partId), entity.baseColor)
            assertTrue(entity.position.x.isFinite() && entity.position.y.isFinite() && entity.position.z.isFinite())
            assertTrue(entity.rotation.x.isFinite() && entity.rotation.y.isFinite() && entity.rotation.z.isFinite())
            assertTrue(entity.scale.x > 0.0 && entity.scale.y > 0.0 && entity.scale.z > 0.0)
        }
    }

    @Test
    fun `proxy scale and deformation offset reach the render entity`() {
        val spec = JoltDestructionDemo.spec()
        val scene = DestructionDemoScene(spec)
        val base = syntheticSnapshot()
        val chassis = base.parts.single { it.partId == PartId("chassis") }
        val deformed = base.copy(
            parts = base.parts.map { part ->
                if (part.partId == chassis.partId) {
                    part.copy(
                        proxyScale = Vec3(0.5f, 0.75f, 1.25f),
                        proxyOffset = Vec3(0.1f, 0.2f, 0.3f),
                    )
                } else {
                    part
                }
            },
        )

        val entity = scene.snapshot(1L, 1L, deformed)
            .entities
            .single { it.id == DestructionDemoScene.CHASSIS_ENTITY_ID }

        // Authored chassis shape is a 1.8 x 0.6 x 3.6 m box.
        assertEquals(1.8 * 0.5, entity.scale.x, 1e-6)
        assertEquals(0.6 * 0.75, entity.scale.y, 1e-6)
        assertEquals(3.6 * 1.25, entity.scale.z, 1e-6)
        assertEquals(chassis.position.x + 0.1, entity.position.x, 1e-5)
        assertEquals(chassis.position.y + 0.2, entity.position.y, 1e-5)
        assertEquals(chassis.position.z + 0.3, entity.position.z, 1e-5)
    }

    private fun syntheticSnapshot(): AssemblyVisualSnapshot {
        val spec = JoltDestructionDemo.spec()
        var bodyIndex = 1
        val parts = spec.assembly.parts.map { part ->
            PartVisualSnapshot(
                partId = part.id,
                body = BodyId(bodyIndex++, 0),
                position = Vec3(part.position.x, part.position.y, part.position.z),
                rotation = Quat.IDENTITY,
                health = part.maxHealth,
                maxHealth = part.maxHealth,
                detached = false,
                deformation = Vector3.ZERO,
                proxyScale = Vec3(1f, 1f, 1f),
                proxyOffset = Vec3.ZERO,
            )
        }
        return AssemblyVisualSnapshot(
            assemblyId = JoltDestructionDemo.assemblyId,
            destroyed = false,
            constraintCount = spec.assembly.parts.count { it.parentId != null },
            parts = parts,
        )
    }

    private companion object {
        val EXPECTED_IDS = listOf(
            "base",
            "part-bumper-front",
            "part-bumper-rear",
            "part-chassis",
            "part-door-left",
            "part-door-right",
            "part-engine",
            "part-glass",
            "part-hood",
            "part-wheel-front-left",
            "part-wheel-front-right",
        )
    }
}
