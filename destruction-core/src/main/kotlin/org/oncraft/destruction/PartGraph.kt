package org.oncraft.destruction

/**
 * Deterministic, immutable navigation view of an [AssemblyDefinition].
 *
 * [orderedParts] is a pre-order walk from the single root. Siblings are visited in ascending
 * [PartId] order, so the result depends only on ids and parent links, never on the input list
 * order or on hash iteration. [childrenOf] and [descendantsOf] are sorted the same way.
 */
class PartGraph internal constructor(
    val assemblyId: AssemblyId,
    parts: List<PartDefinition>,
) {
    val partsById: Map<PartId, PartDefinition>
    val orderedParts: List<PartDefinition>
    val root: PartDefinition
    val indexById: Map<PartId, Int>

    private val parentById: Map<PartId, PartId?>
    private val childrenById: Map<PartId, List<PartId>>
    private val descendantsById: Map<PartId, List<PartId>>

    init {
        partsById = parts.sortedBy { it.id.name }.associateBy { it.id }
        root = parts.first { it.parentId == null }

        val children = LinkedHashMap<PartId, MutableList<PartId>>()
        val parents = LinkedHashMap<PartId, PartId?>()
        for (part in parts) {
            parents[part.id] = part.parentId
            children.getOrPut(part.id) { ArrayList() }
            part.parentId?.let { parent -> children.getOrPut(parent) { ArrayList() }.add(part.id) }
        }
        childrenById = children.mapValues { (_, value) -> value.sorted() }
        parentById = parents

        val preOrder = ArrayList<PartDefinition>(parts.size)
        val stack = ArrayDeque<PartDefinition>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val part = stack.removeLast()
            preOrder += part
            val orderedChildren = childrenById[part.id].orEmpty()
            for (index in orderedChildren.indices.reversed()) {
                stack.addLast(partsById.getValue(orderedChildren[index]))
            }
        }
        orderedParts = preOrder
        check(orderedParts.size == parts.size) {
            "Part tree is not fully reachable from the root"
        }
        indexById = orderedParts.withIndex().associate { (index, part) -> part.id to index }

        val descendants = LinkedHashMap<PartId, List<PartId>>()
        for (part in orderedParts) {
            val found = ArrayList<PartId>()
            for (candidate in orderedParts) {
                if (candidate.id == part.id) continue
                if (isDescendant(candidate.id, part.id, parentById)) {
                    found += candidate.id
                }
            }
            descendants[part.id] = found
        }
        descendantsById = descendants
    }

    fun part(id: PartId): PartDefinition =
        partsById[id] ?: throw IllegalArgumentException("Unknown part id: ${id.name}")

    fun indexOf(id: PartId): Int =
        indexById[id] ?: throw IllegalArgumentException("Unknown part id: ${id.name}")

    fun contains(id: PartId): Boolean = partsById.containsKey(id)

    fun parentOf(id: PartId): PartId? {
        require(contains(id)) { "Unknown part id: ${id.name}" }
        return parentById[id]
    }

    fun childrenOf(id: PartId): List<PartId> {
        require(contains(id)) { "Unknown part id: ${id.name}" }
        return childrenById[id].orEmpty()
    }

    /** All descendants of [id] in deterministic pre-order, excluding [id] itself. */
    fun descendantsOf(id: PartId): List<PartId> {
        require(contains(id)) { "Unknown part id: ${id.name}" }
        return descendantsById[id].orEmpty()
    }

    private fun isDescendant(
        candidate: PartId,
        ancestor: PartId,
        parents: Map<PartId, PartId?>,
    ): Boolean {
        var current = parents[candidate]
        while (current != null) {
            if (current == ancestor) return true
            current = parents[current]
        }
        return false
    }

    companion object {
        fun of(assembly: AssemblyDefinition): PartGraph = assembly.graph()
    }
}
