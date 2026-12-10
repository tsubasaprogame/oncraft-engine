package org.oncraft.ecs.save

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.oncraft.ecs.ComponentKey

/**
 * Generic [ComponentCodec] backed by Jackson data binding.
 *
 * Use it for immutable data classes (`Position`, `Health`, `Inventory`, ...).
 * The component's own validation in its constructor or properties still applies
 * during [decode]; any Jackson or constructor failure is surfaced by the
 * snapshot layer as [EcsSnapshotErrorCode.CODEC_FAILED].
 *
 * For values with custom rules (ranges, non-finite rejection, entity-reference
 * semantics) prefer a hand-written [ComponentCodec] so validation is explicit.
 */
class JacksonComponentCodec<T : Any>(
    override val key: ComponentKey<T>,
    private val type: Class<T>,
    private val mapper: ObjectMapper = EcsSnapshotJson.mapper,
) : ComponentCodec<T> {

    override fun encode(value: T): JsonNode = mapper.valueToTree(value)

    override fun decode(node: JsonNode): T = mapper.treeToValue(node, type)

    companion object {
        /** Reified factory: `JacksonComponentCodec.of(positionKey)`. */
        inline fun <reified T : Any> of(
            key: ComponentKey<T>,
            mapper: ObjectMapper = EcsSnapshotJson.mapper,
        ): JacksonComponentCodec<T> = JacksonComponentCodec(key, T::class.java, mapper)
    }
}
