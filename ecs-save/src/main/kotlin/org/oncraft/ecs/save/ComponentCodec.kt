package org.oncraft.ecs.save

import com.fasterxml.jackson.databind.JsonNode
import org.oncraft.ecs.ComponentKey

/**
 * Typed JSON codec for one ECS component key.
 *
 * A codec owns validation of its value. The snapshot layer checks the document
 * shape and entity references, but does not inspect numbers, strings or nested
 * objects inside [value]. If a value is invalid (including `NaN`/`Infinity`
 * for a domain that forbids non-finite numbers), [encode] or [decode] should
 * throw; the snapshot layer maps that to [EcsSnapshotErrorCode.CODEC_FAILED].
 *
 * Implementations must be deterministic: encoding the same value twice must
 * produce structurally identical nodes, and decoding then re-encoding must not
 * reorder or drop fields. A codec must not read wall clock, RNG or identity
 * hashes.
 */
interface ComponentCodec<T : Any> {
    /** The component slot this codec reads and writes. */
    val key: ComponentKey<T>

    /** Encodes one component value; required fields are owned by the codec. */
    fun encode(value: T): JsonNode

    /** Decodes one component value; throws on malformed or unsupported data. */
    fun decode(node: JsonNode): T
}

/**
 * How a snapshot reader treats a component key that is absent from the codec
 * registry.
 */
enum class UnknownComponentPolicy {
    /** Reject the snapshot with [EcsSnapshotErrorCode.UNKNOWN_COMPONENT]. */
    FAIL,

    /**
     * Skip the whole component section and report its key in
     * [EcsSnapshotLoadResult.skippedComponentKeys]. During save, a world
     * component with no codec is likewise omitted from the document.
     *
     * Skipping is explicit and lossy: the restored world has no values for that
     * key. Re-saving that world omits the key. Use it only for forward-compatible
     * tooling, never for a normal game load or save.
     */
    SKIP,
}

/**
 * Immutable lookup of component codecs by stable [ComponentKey.name].
 *
 * Construction rejects two codecs for the same key, independent of hash order.
 */
class EcsCodecRegistry(codecs: Iterable<ComponentCodec<*>>) {
    private val byName: Map<String, ComponentCodec<*>>

    init {
        val ordered = LinkedHashMap<String, ComponentCodec<*>>()
        for (codec in codecs) {
            val name = codec.key.name
            if (ordered.put(name, codec) != null) {
                throw EcsSnapshotException(
                    EcsSnapshotErrorCode.DUPLICATE_COMPONENT,
                    "Duplicate codec registration for component key '$name'",
                )
            }
        }
        byName = ordered
    }

    /** Returns the codec for a stable key name, or `null` when unregistered. */
    fun codecFor(keyName: String): ComponentCodec<*>? = byName[keyName]

    /** Registered key names, sorted for diagnostics and snapshots. */
    fun keys(): List<String> = byName.keys.sorted()

    companion object {
        /** Registry construction from explicit codecs. */
        @JvmStatic
        fun of(vararg codecs: ComponentCodec<*>): EcsCodecRegistry = EcsCodecRegistry(codecs.asList())
    }
}
