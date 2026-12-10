package org.oncraft.destruction

/**
 * Rules-agnostic category of a part. The damage model never branches on [PartKind]; the value is
 * metadata for gameplay, tooling and future mass/armor derivation.
 */
enum class PartKind {
    STRUCTURE,
    PANEL,
    MECHANICAL,
    GLASS,
    ACCESSORY,
    PROPULSION,
}

/**
 * Authoring hint for how much a part matters to the assembly. Critical parts receive the
 * configured damage multiplier below 1; [PartDefinition.cosmetic] parts receive a multiplier
 * above 1. The damage model does not attach gameplay consequences to either hint.
 */
enum class PartCriticality {
    CRITICAL,
    NORMAL,
}

/**
 * One part of a breakable assembly.
 *
 * [parentId] points at another part; exactly one part in an [AssemblyDefinition] has no parent
 * and acts as the root. [maxHealth] is the initial and maximum health. [armor] is a flat
 * reduction applied to each incoming damage share and never turns damage into healing.
 * [deformationLimit] is the maximum length of the accumulated deformation proxy in metres;
 * zero disables deformation for this part.
 *
 * [position] is a reference point in assembly-local space. It is used to resolve an impact
 * point to the nearest part and as the direction anchor for the deformation proxy. It is not a
 * collision shape and is not used to compute damage.
 */
data class PartDefinition(
    val id: PartId,
    val parentId: PartId? = null,
    val maxHealth: Float,
    val armor: Float = 0f,
    val criticality: PartCriticality = PartCriticality.NORMAL,
    val cosmetic: Boolean = false,
    val deformationLimit: Float = 0f,
    val mass: Float? = null,
    val kind: PartKind = PartKind.STRUCTURE,
    val position: Vector3 = Vector3.ZERO,
) {
    init {
        require(maxHealth.isFinite() && maxHealth > 0f) {
            "Part ${id.name}: maxHealth must be finite and positive"
        }
        require(armor.isFinite() && armor >= 0f) {
            "Part ${id.name}: armor must be finite and non-negative"
        }
        require(deformationLimit.isFinite() && deformationLimit >= 0f) {
            "Part ${id.name}: deformationLimit must be finite and non-negative"
        }
        require(mass == null || (mass.isFinite() && mass > 0f)) {
            "Part ${id.name}: mass must be finite and positive when specified"
        }
    }
}

/**
 * Immutable authoring description of one assembly. Construction validates the part tree:
 * non-empty, unique ids, exactly one root, every parent exists and no cycles.
 */
data class AssemblyDefinition(
    val id: AssemblyId,
    val parts: List<PartDefinition>,
) {
    init {
        validatePartTree(parts)
    }

    /** Builds the deterministic navigation structure. Validation already happened above. */
    fun graph(): PartGraph = PartGraph(id, parts)
}

private fun validatePartTree(parts: List<PartDefinition>) {
    require(parts.isNotEmpty()) { "An assembly needs at least one part" }

    val byId = LinkedHashMap<PartId, PartDefinition>()
    for (part in parts) {
        require(byId.put(part.id, part) == null) {
            "Duplicate part id: ${part.id.name}"
        }
    }

    val roots = parts.filter { it.parentId == null }
    require(roots.size == 1) {
        "An assembly needs exactly one root part, found ${roots.size}"
    }

    for (part in parts) {
        val parentId = part.parentId ?: continue
        require(parentId != part.id) { "Part ${part.id.name} cannot be its own parent" }
        require(byId.containsKey(parentId)) {
            "Part ${part.id.name} references missing parent ${parentId.name}"
        }
    }

    // Every parent chain must terminate at the single root. A visited set per part detects
    // cycles, including cycles in a component disconnected from the root.
    for (part in parts) {
        val seen = HashSet<PartId>()
        var current = part
        while (true) {
            require(seen.add(current.id)) {
                "Cycle in part tree at ${current.id.name}"
            }
            val parentId = current.parentId ?: break
            current = byId[parentId]!!
        }
    }
}
