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

        // Fill each ancestor's descendant list in a single pre-order pass. This keeps the same
        // ordering as a per-pair ancestor walk while avoiding O(n^2 * depth) construction.
        val descendants = LinkedHashMap<PartId, MutableList<PartId>>()
        for (part in orderedParts) descendants[part.id] = ArrayList()
        for (part in orderedParts) {
            var ancestor = parentById[part.id]
            while (ancestor != null) {
                descendants.getValue(ancestor).add(part.id)
                ancestor = parentById[ancestor]
            }
        }
        descendantsById = descendants.mapValues { (_, values) -> values.toList() }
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

    companion object {
        fun of(assembly: AssemblyDefinition): PartGraph = assembly.graph()
    }
}
