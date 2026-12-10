package org.oncraft.destruction

internal fun part(
    name: String,
    parent: String? = null,
    maxHealth: Float = 100f,
    armor: Float = 0f,
    criticality: PartCriticality = PartCriticality.NORMAL,
    cosmetic: Boolean = false,
    deformationLimit: Float = 0f,
    mass: Float? = null,
    kind: PartKind = PartKind.STRUCTURE,
    position: Vector3 = Vector3.ZERO,
): PartDefinition = PartDefinition(
    id = PartId(name),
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

internal fun assembly(
    vararg parts: PartDefinition,
    id: String = "assembly",
): AssemblyDefinition = AssemblyDefinition(AssemblyId(id), parts.toList())

/** root -> a -> (a1, a2), root -> b. */
internal fun sampleAssembly(): AssemblyDefinition = assembly(
    part("root", maxHealth = 1_000f),
    part("a", parent = "root", maxHealth = 1_000f),
    part("a1", parent = "a", maxHealth = 1_000f),
    part("a2", parent = "a", maxHealth = 1_000f),
    part("b", parent = "root", maxHealth = 1_000f),
)

internal fun singlePartAssembly(
    maxHealth: Float = 100f,
    armor: Float = 0f,
    deformationLimit: Float = 0f,
): AssemblyDefinition = assembly(
    part("only", maxHealth = maxHealth, armor = armor, deformationLimit = deformationLimit),
)

internal fun assertVectorEquals(expected: Vector3, actual: Vector3, tolerance: Float = 1e-5f) {
    kotlin.test.assertEquals(expected.x, actual.x, tolerance, "x")
    kotlin.test.assertEquals(expected.y, actual.y, tolerance, "y")
    kotlin.test.assertEquals(expected.z, actual.z, tolerance, "z")
}
