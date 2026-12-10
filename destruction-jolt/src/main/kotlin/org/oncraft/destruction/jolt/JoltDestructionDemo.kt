package org.oncraft.destruction.jolt

import org.oncraft.destruction.AssemblyDefinition
import org.oncraft.destruction.AssemblyId
import org.oncraft.destruction.PartCriticality
import org.oncraft.destruction.PartDefinition
import org.oncraft.destruction.PartId
import org.oncraft.destruction.PartKind
import org.oncraft.destruction.Vector3
import org.oncraft.physics.jolt.JoltPhysicsWorld
import org.oncraft.physics.jolt.JoltShape
import org.oncraft.physics.jolt.Vec3

/**
 * Ready-made breakable "car" used by the vertical slice and its tests.
 *
 * It is deliberately a box assembly, not a production vehicle model: one chassis, engine, hood,
 * two doors, two front wheels, glass, and front/rear bumpers. No renderer assets are involved.
 */
object JoltDestructionDemo {

    val assemblyId: AssemblyId = AssemblyId("demo-car")

    fun assembly(): AssemblyDefinition = AssemblyDefinition(
        id = assemblyId,
        parts = listOf(
            part(
                id = "chassis",
                maxHealth = 500f,
                armor = 6f,
                criticality = PartCriticality.CRITICAL,
                deformationLimit = 0.20f,
                mass = 700f,
                kind = PartKind.STRUCTURE,
            ),
            part(
                id = "engine",
                parent = "chassis",
                maxHealth = 140f,
                armor = 5f,
                criticality = PartCriticality.CRITICAL,
                deformationLimit = 0.10f,
                mass = 140f,
                kind = PartKind.MECHANICAL,
                position = Vector3(0f, 0.65f, 1.0f),
            ),
            part(
                id = "hood",
                parent = "chassis",
                maxHealth = 70f,
                cosmetic = true,
                deformationLimit = 0.15f,
                mass = 30f,
                kind = PartKind.PANEL,
                position = Vector3(0f, 0.45f, 1.4f),
            ),
            part(
                id = "bumper-front",
                parent = "chassis",
                maxHealth = 55f,
                cosmetic = true,
                deformationLimit = 0.18f,
                mass = 22f,
                kind = PartKind.PANEL,
                position = Vector3(0f, 0.05f, 2.02f),
            ),
            part(
                id = "bumper-rear",
                parent = "chassis",
                maxHealth = 50f,
                cosmetic = true,
                deformationLimit = 0.18f,
                mass = 20f,
                kind = PartKind.PANEL,
                position = Vector3(0f, 0.05f, -2.02f),
            ),
            part(
                id = "door-left",
                parent = "chassis",
                maxHealth = 85f,
                armor = 2f,
                deformationLimit = 0.12f,
                mass = 35f,
                kind = PartKind.PANEL,
                position = Vector3(-0.98f, 0.05f, 0.1f),
            ),
            part(
                id = "door-right",
                parent = "chassis",
                maxHealth = 85f,
                armor = 2f,
                deformationLimit = 0.12f,
                mass = 35f,
                kind = PartKind.PANEL,
                position = Vector3(0.98f, 0.05f, 0.1f),
            ),
            part(
                id = "wheel-front-left",
                parent = "chassis",
                maxHealth = 60f,
                deformationLimit = 0.06f,
                mass = 25f,
                kind = PartKind.PROPULSION,
                position = Vector3(-1.08f, -0.16f, 1.15f),
            ),
            part(
                id = "wheel-front-right",
                parent = "chassis",
                maxHealth = 60f,
                deformationLimit = 0.06f,
                mass = 25f,
                kind = PartKind.PROPULSION,
                position = Vector3(1.08f, -0.16f, 1.15f),
            ),
            part(
                id = "glass",
                parent = "chassis",
                maxHealth = 30f,
                cosmetic = true,
                deformationLimit = 0.10f,
                mass = 12f,
                kind = PartKind.GLASS,
                position = Vector3(0f, 0.62f, -0.25f),
            ),
        ),
    )

    fun spec(origin: Vec3 = Vec3.ZERO): BreakableAssemblySpec = BreakableAssemblySpec(
        assembly = assembly(),
        parts = mapOf(
            PartId("chassis") to BreakablePartSpec(JoltShape.Box(Vec3(0.9f, 0.3f, 1.8f))),
            PartId("engine") to BreakablePartSpec(JoltShape.Box(Vec3(0.38f, 0.25f, 0.45f))),
            PartId("hood") to BreakablePartSpec(JoltShape.Box(Vec3(0.65f, 0.07f, 0.42f))),
            PartId("bumper-front") to
                BreakablePartSpec(JoltShape.Box(Vec3(0.85f, 0.10f, 0.14f))),
            PartId("bumper-rear") to
                BreakablePartSpec(JoltShape.Box(Vec3(0.85f, 0.10f, 0.14f))),
            PartId("door-left") to BreakablePartSpec(JoltShape.Box(Vec3(0.06f, 0.26f, 0.55f))),
            PartId("door-right") to BreakablePartSpec(JoltShape.Box(Vec3(0.06f, 0.26f, 0.55f))),
            PartId("wheel-front-left") to
                BreakablePartSpec(JoltShape.Box(Vec3(0.16f, 0.28f, 0.28f))),
            PartId("wheel-front-right") to
                BreakablePartSpec(JoltShape.Box(Vec3(0.16f, 0.28f, 0.28f))),
            PartId("glass") to BreakablePartSpec(JoltShape.Box(Vec3(0.50f, 0.22f, 0.04f))),
        ),
        origin = origin,
    )

    fun create(world: JoltPhysicsWorld, origin: Vec3 = Vec3.ZERO): BreakableAssembly =
        BreakableAssembly(world, spec(origin))

    private fun part(
        id: String,
        parent: String? = null,
        maxHealth: Float,
        armor: Float = 0f,
        criticality: PartCriticality = PartCriticality.NORMAL,
        cosmetic: Boolean = false,
        deformationLimit: Float = 0f,
        mass: Float? = null,
        kind: PartKind = PartKind.STRUCTURE,
        position: Vector3 = Vector3.ZERO,
    ): PartDefinition = PartDefinition(
        id = PartId(id),
        parentId = parent?.let(::PartId),
        maxHealth = maxHealth,
        armor = armor,
        criticality = criticality,
        cosmetic = cosmetic,
        deformationLimit = deformationLimit,
        mass = mass,
        kind = kind,
        position = position,
    )
}
