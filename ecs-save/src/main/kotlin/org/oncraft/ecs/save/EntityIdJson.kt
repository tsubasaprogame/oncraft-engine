package org.oncraft.ecs.save

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.ecs.ComponentKey
import org.oncraft.ecs.EntityId

/**
 * Canonical JSON helper for entity references stored inside component values.
 *
 * The representation is `{"index": <non-negative int>, "generation": <non-negative int>}`.
 *
 * ## Identity policy
 *
 * Snapshot entities are restored with their exact index and generation, so an
 * entity reference is written and read literally. It is **not** remapped by
 * ordinal or by a lookup table. A reference to an entity that is not part of the
 * snapshot is not rejected by [EcsSnapshotCodec] (the target may live in another
 * world or be intentionally dangling); the owning game code must validate its
 * own reference graph.
 */
object EntityIdJson {
    /** Encodes an entity id with fixed field order. */
    fun encode(entity: EntityId): ObjectNode {
        val node = EcsSnapshotJson.mapper.createObjectNode()
        node.put("index", entity.index)
        node.put("generation", entity.generation)
        return node
    }

    /**
     * Decodes an entity id.
     *
     * @throws EcsSnapshotException [EcsSnapshotErrorCode.INVALID_ENTITY] when
     *   the node is not an object or either coordinate is missing, non-integral
     *   or negative.
     */
    fun decode(node: JsonNode): EntityId {
        val objectNode = node as? ObjectNode
            ?: throw EcsSnapshotException(
                EcsSnapshotErrorCode.INVALID_ENTITY,
                "Entity reference must be an object",
            )
        val index = objectNode.requiredCoordinate("index")
        val generation = objectNode.requiredCoordinate("generation")
        return EntityId(index, generation)
    }

    private fun ObjectNode.requiredCoordinate(field: String): Int {
        val value = get(field)
            ?: throw EcsSnapshotException(
                EcsSnapshotErrorCode.INVALID_ENTITY,
                "Entity reference is missing '$field'",
            )
        if (!value.isIntegralNumber || !value.canConvertToInt()) {
            throw EcsSnapshotException(
                EcsSnapshotErrorCode.INVALID_ENTITY,
                "Entity reference '$field' must be a 32-bit integer",
            )
        }
        val coordinate = value.intValue()
        if (coordinate < 0) {
            throw EcsSnapshotException(
                EcsSnapshotErrorCode.INVALID_ENTITY,
                "Entity reference '$field' must be non-negative, got $coordinate",
            )
        }
        return coordinate
    }
}

/**
 * [ComponentCodec] for a component whose value is itself an [EntityId].
 *
 * Use it for a relation such as `ComponentKey.of<EntityId>()`; references are
 * literal and are not auto-remapped. See [EntityIdJson] for the policy and for
 * embedding entity references inside larger data classes.
 */
class EntityIdComponentCodec(
    override val key: ComponentKey<EntityId>,
) : ComponentCodec<EntityId> {
    override fun encode(value: EntityId): JsonNode = EntityIdJson.encode(value)

    override fun decode(node: JsonNode): EntityId = EntityIdJson.decode(node)
}
