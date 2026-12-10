package org.oncraft.ecs.save

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.ecs.ComponentKey
import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.EntityId

/**
 * Result of a snapshot read that may intentionally skip unknown components.
 *
 * [skippedComponentKeys] is sorted by component key name because the document
 * itself requires component keys in ascending order. It is empty under the
 * default [UnknownComponentPolicy.FAIL] and for every known snapshot.
 */
data class EcsSnapshotLoadResult(
    val world: EcsWorld,
    val skippedComponentKeys: List<String>,
)

/**
 * Reads and writes deterministic, versioned JSON snapshots of an [EcsWorld].
 *
 * ## Format (v1)
 *
 * ```json
 * {
 *   "format": "oncraft.ecs",
 *   "version": 1,
 *   "entities": [{"index": 0, "generation": 0}],
 *   "components": [
 *     {"key": "org.example.Position",
 *      "entries": [{"entityIndex": 0, "entityGeneration": 0, "value": {"x": 1}}]}
 *   ],
 *   "freeSlots": [{"index": 1, "generation": 2}]
 * }
 * ```
 *
 * - `entities` contains committed alive entities only, sorted by index.
 * - `components` is sorted by stable key name; entries are sorted by entity
 *   index. Empty storages are omitted.
 * - `freeSlots` is optional and appears only when destroyed slots wait for
 *   reuse. It preserves the exact free index/generation set, so [EcsWorld.create]
 *   after a load behaves like it would have before saving. Reserved slots from
 *   pending [org.oncraft.ecs.EcsCommands.spawn] calls are **not** saved: flush or
 *   clear command buffers before taking a snapshot.
 *
 * ## Failure model
 *
 * Save performs the codec lookup preflight first, so a world component without a
 * codec fails with [EcsSnapshotErrorCode.MISSING_CODEC] before any output is
 * produced. Load validates the whole document and builds a fresh world before
 * returning it; callers never observe a half-restored world. [loadInto] decodes
 * into a temporary world first and rejects a non-empty target before mutating it.
 *
 * @param registry typed codecs keyed by [ComponentKey.name]
 * @param unknownComponentPolicy behavior for snapshot keys without a codec
 * @param mapper canonical Jackson mapper; defaults to [EcsSnapshotJson.mapper]
 */
class EcsSnapshotCodec(
    private val registry: EcsCodecRegistry,
    private val unknownComponentPolicy: UnknownComponentPolicy = UnknownComponentPolicy.FAIL,
    private val mapper: ObjectMapper = EcsSnapshotJson.mapper,
) {

    /**
     * Serializes [world] to a compact canonical JSON string.
     *
     * The same world produces the same bytes on every call and in every JVM:
     * entities, keys and entries are explicitly ordered, and no wall clock, RNG
     * or identity hash is consulted.
     */
    fun saveToString(world: EcsWorld): String = try {
        mapper.writeValueAsString(save(world))
    } catch (e: EcsSnapshotException) {
        throw e
    } catch (e: Exception) {
        throw error(
            EcsSnapshotErrorCode.CODEC_FAILED,
            "Failed to serialize ECS snapshot: ${e.message}",
            e,
        )
    }

    /**
     * Serializes [world] to a JSON tree.
     *
     * @throws EcsSnapshotException [EcsSnapshotErrorCode.MISSING_CODEC] when the
     *   world contains a non-empty component key absent from the registry and
     *   the policy is [UnknownComponentPolicy.FAIL].
     * @throws EcsSnapshotException [EcsSnapshotErrorCode.CODEC_FAILED] when a
     *   codec throws while encoding.
     */
    fun save(world: EcsWorld): JsonNode {
        val resolved = LinkedHashMap<ComponentKey<*>, ComponentCodec<*>>()
        for (key in world.componentKeys()) {
            if (world.componentCount(key) == 0) continue
            val codec = registry.codecFor(key.name)
            if (codec == null) {
                if (unknownComponentPolicy == UnknownComponentPolicy.SKIP) continue
                throw error(
                    EcsSnapshotErrorCode.MISSING_CODEC,
                    "No codec registered for world component '${key.name}'",
                )
            }
            resolved[key] = codec
        }

        val root = mapper.createObjectNode()
        root.put("format", EcsSnapshotFormat.FORMAT)
        root.put("version", EcsSnapshotFormat.CURRENT_VERSION)

        val entities = root.putArray("entities")
        for (entity in world.entities()) {
            val node = mapper.createObjectNode()
            node.put("index", entity.index)
            node.put("generation", entity.generation)
            entities.add(node)
        }

        val components = root.putArray("components")
        for ((key, codec) in resolved) {
            components.add(componentToNode(world, key, codec))
        }

        val freeSlots = world.freeSlots()
        if (freeSlots.isNotEmpty()) {
            val free = root.putArray("freeSlots")
            for (entity in freeSlots) {
                val node = mapper.createObjectNode()
                node.put("index", entity.index)
                node.put("generation", entity.generation)
                free.add(node)
            }
        }
        return root
    }

    /** Parses and restores a snapshot into a fresh world. */
    fun load(json: String): EcsWorld = loadWithDiagnostics(json).world

    /** Parses and restores a snapshot JSON tree into a fresh world. */
    fun load(node: JsonNode): EcsWorld = loadWithDiagnostics(node).world

    /** Parses a snapshot, returning skipped unknown component keys when enabled. */
    fun loadWithDiagnostics(json: String): EcsSnapshotLoadResult =
        loadWithDiagnostics(parseJson(json))

    /** Parses a snapshot tree, returning skipped unknown component keys when enabled. */
    fun loadWithDiagnostics(node: JsonNode): EcsSnapshotLoadResult {
        val parsed = parseSnapshot(node)
        return EcsSnapshotLoadResult(
            world = buildWorld(parsed),
            skippedComponentKeys = parsed.skippedComponentKeys,
        )
    }

    /**
     * Restores a snapshot into an empty [world] and returns that same instance.
     *
     * The target must never have allocated an entity slot. This strict rule
     * keeps restoration exact: leftover free slots or generations could not be
     * reconciled with the snapshot. A non-empty target fails with
     * [EcsSnapshotErrorCode.INVALID_ENTITY] before any mutation.
     */
    fun loadInto(world: EcsWorld, json: String): EcsWorld =
        loadInto(world, loadWithDiagnostics(json).world)

    /** JSON-tree variant of [loadInto]. */
    fun loadInto(world: EcsWorld, node: JsonNode): EcsWorld =
        loadInto(world, loadWithDiagnostics(node).world)

    // --- save helpers -------------------------------------------------------

    @Suppress("UNCHECKED_CAST")
    private fun componentToNode(
        world: EcsWorld,
        key: ComponentKey<*>,
        codec: ComponentCodec<*>,
    ): ObjectNode {
        val node = mapper.createObjectNode()
        node.put("key", key.name)
        val entries = node.putArray("entries")
        val typedKey = key as ComponentKey<Any>
        val typedCodec = codec as ComponentCodec<Any>
        world.forEachComponent(typedKey) { entity, value ->
            val entry = mapper.createObjectNode()
            entry.put("entityIndex", entity.index)
            entry.put("entityGeneration", entity.generation)
            entry.set<JsonNode>("value", encodeValue(typedCodec, value, key.name, entity))
            entries.add(entry)
        }
        return node
    }

    private fun <T : Any> encodeValue(
        codec: ComponentCodec<T>,
        value: T,
        keyName: String,
        entity: EntityId,
    ): JsonNode = try {
        codec.encode(value)
    } catch (e: EcsSnapshotException) {
        throw e
    } catch (e: Exception) {
        throw error(
            EcsSnapshotErrorCode.CODEC_FAILED,
            "Codec for '$keyName' failed to encode $entity: ${e.message}",
            e,
        )
    }

    // --- load helpers -------------------------------------------------------

    private fun parseJson(json: String): JsonNode {
        if (json.isBlank()) {
            throw error(EcsSnapshotErrorCode.INVALID_JSON, "ECS snapshot JSON is empty")
        }
        return try {
            mapper.readTree(json)
                ?: throw error(
                    EcsSnapshotErrorCode.INVALID_JSON,
                    "ECS snapshot JSON is empty",
                )
        } catch (e: EcsSnapshotException) {
            throw e
        } catch (e: JsonProcessingException) {
            throw error(
                EcsSnapshotErrorCode.INVALID_JSON,
                "ECS snapshot JSON is invalid: ${e.originalMessage}",
                e,
            )
        }
    }

    private fun parseSnapshot(node: JsonNode): ParsedSnapshot {
        val root = node as? ObjectNode
            ?: throw error(
                EcsSnapshotErrorCode.INVALID_JSON,
                "ECS snapshot root must be an object",
            )

        val format = root.requiredText("format")
        if (format != EcsSnapshotFormat.FORMAT) {
            throw error(
                EcsSnapshotErrorCode.INVALID_FORMAT,
                "Unsupported ECS snapshot format '$format' " +
                    "(expected '${EcsSnapshotFormat.FORMAT}')",
            )
        }

        val versionNode = root.get("version")
            ?: throw error(
                EcsSnapshotErrorCode.UNSUPPORTED_VERSION,
                "ECS snapshot is missing 'version'",
            )
        if (!versionNode.isIntegralNumber || !versionNode.canConvertToInt()) {
            throw error(
                EcsSnapshotErrorCode.UNSUPPORTED_VERSION,
                "ECS snapshot 'version' must be a 32-bit integer",
            )
        }
        val version = versionNode.intValue()
        if (version != EcsSnapshotFormat.CURRENT_VERSION) {
            throw error(
                EcsSnapshotErrorCode.UNSUPPORTED_VERSION,
                "Unsupported ECS snapshot version $version " +
                    "(supported: ${EcsSnapshotFormat.CURRENT_VERSION})",
            )
        }

        val entities = parseEntities(root.requiredArray("entities"))
        val entityByIndex = LinkedHashMap<Int, EntityId>()
        for (entity in entities) entityByIndex[entity.index] = entity
        val freeSlots = parseFreeSlots(root.get("freeSlots"), entityByIndex)
        val components = parseComponents(root.requiredArray("components"), entityByIndex)

        return ParsedSnapshot(
            entities = entities,
            freeSlots = freeSlots,
            components = components.components,
            skippedComponentKeys = components.skipped,
        )
    }

    private fun parseEntities(node: ArrayNode): List<EntityId> {
        val entities = ArrayList<EntityId>(node.size())
        val seenIndices = HashSet<Int>()
        var previous: EntityId? = null
        for ((position, element) in node.withIndex()) {
            val context = "entities[$position]"
            val objectNode = element.asObject(context)
            val entity = EntityId(
                index = objectNode.requiredNonNegativeInt("index", context),
                generation = objectNode.requiredNonNegativeInt("generation", context),
            )
            if (!seenIndices.add(entity.index)) {
                throw error(
                    EcsSnapshotErrorCode.DUPLICATE_ENTITY,
                    "Duplicate entity index ${entity.index} in $context",
                )
            }
            val prior = previous
            if (prior != null && entity <= prior) {
                throw error(
                    EcsSnapshotErrorCode.OUT_OF_ORDER,
                    "Entity $context ($entity) is not strictly after $prior",
                )
            }
            entities += entity
            previous = entity
        }
        return entities
    }

    private fun parseFreeSlots(
        node: JsonNode?,
        entityByIndex: Map<Int, EntityId>,
    ): List<EntityId> {
        if (node == null || node.isNull) return emptyList()
        val array = node as? ArrayNode
            ?: throw error(
                EcsSnapshotErrorCode.INVALID_FIELD,
                "ECS snapshot field 'freeSlots' must be an array",
            )
        val slots = ArrayList<EntityId>(array.size())
        val seenIndices = HashSet<Int>()
        var previousIndex = -1
        for ((position, element) in array.withIndex()) {
            val context = "freeSlots[$position]"
            val objectNode = element.asObject(context)
            val slot = EntityId(
                index = objectNode.requiredNonNegativeInt("index", context),
                generation = objectNode.requiredNonNegativeInt("generation", context),
            )
            if (slot.index in entityByIndex) {
                throw error(
                    EcsSnapshotErrorCode.DUPLICATE_ENTITY,
                    "Free slot index ${slot.index} is also an alive entity",
                )
            }
            if (!seenIndices.add(slot.index)) {
                throw error(
                    EcsSnapshotErrorCode.DUPLICATE_ENTITY,
                    "Duplicate free slot index ${slot.index} in $context",
                )
            }
            if (slot.index <= previousIndex) {
                throw error(
                    EcsSnapshotErrorCode.OUT_OF_ORDER,
                    "Free slot $context (${slot.index}) is not strictly increasing",
                )
            }
            if (slot.generation == Int.MAX_VALUE) {
                throw error(
                    EcsSnapshotErrorCode.INVALID_ENTITY,
                    "Free slot $context must not use the retired generation Int.MAX_VALUE",
                )
            }
            slots += slot
            previousIndex = slot.index
        }
        return slots
    }

    private fun parseComponents(
        node: ArrayNode,
        entityByIndex: Map<Int, EntityId>,
    ): ParsedComponents {
        val components = ArrayList<ParsedComponent>(node.size())
        val skipped = ArrayList<String>()
        val seenKeys = HashSet<String>()
        var previousKey: String? = null

        for ((position, element) in node.withIndex()) {
            val context = "components[$position]"
            val objectNode = element.asObject(context)
            val keyName = objectNode.requiredText("key")
            if (keyName.isBlank()) {
                throw error(
                    EcsSnapshotErrorCode.INVALID_FIELD,
                    "Component $context has a blank 'key'",
                )
            }
            if (!seenKeys.add(keyName)) {
                throw error(
                    EcsSnapshotErrorCode.DUPLICATE_COMPONENT,
                    "Duplicate component key '$keyName' in $context",
                )
            }
            val priorKey = previousKey
            if (priorKey != null && keyName < priorKey) {
                throw error(
                    EcsSnapshotErrorCode.OUT_OF_ORDER,
                    "Component $context ('$keyName') is not sorted after '$priorKey'",
                )
            }
            previousKey = keyName

            val codec = registry.codecFor(keyName)
            if (codec == null) {
                if (unknownComponentPolicy == UnknownComponentPolicy.SKIP) {
                    skipped += keyName
                    continue
                }
                throw error(
                    EcsSnapshotErrorCode.UNKNOWN_COMPONENT,
                    "No codec registered for snapshot component '$keyName'",
                )
            }

            components += ParsedComponent(
                keyName = keyName,
                codec = codec,
                entries = parseEntries(
                    codec = codec,
                    node = objectNode.requiredArray("entries"),
                    context = context,
                    keyName = keyName,
                    entityByIndex = entityByIndex,
                ),
            )
        }
        return ParsedComponents(components, skipped)
    }

    private fun parseEntries(
        codec: ComponentCodec<*>,
        node: ArrayNode,
        context: String,
        keyName: String,
        entityByIndex: Map<Int, EntityId>,
    ): List<ParsedEntry> {
        val entries = ArrayList<ParsedEntry>(node.size())
        val seenIndices = HashSet<Int>()
        var previousIndex = -1

        for ((position, element) in node.withIndex()) {
            val entryContext = "$context.entries[$position]"
            val objectNode = element.asObject(entryContext)
            val entity = EntityId(
                index = objectNode.requiredNonNegativeInt("entityIndex", entryContext),
                generation = objectNode.requiredNonNegativeInt("entityGeneration", entryContext),
            )
            if (!seenIndices.add(entity.index)) {
                throw error(
                    EcsSnapshotErrorCode.DUPLICATE_COMPONENT,
                    "Component '$keyName' has duplicate entry for entity index ${entity.index}",
                )
            }
            if (entity.index <= previousIndex) {
                throw error(
                    EcsSnapshotErrorCode.OUT_OF_ORDER,
                    "Component '$keyName' entry $entryContext is not sorted by entity index",
                )
            }
            val alive = entityByIndex[entity.index]
                ?: throw error(
                    EcsSnapshotErrorCode.INVALID_ENTITY,
                    "Component '$keyName' entry $entryContext references missing entity " +
                        "index ${entity.index}",
                )
            if (alive != entity) {
                throw error(
                    EcsSnapshotErrorCode.INVALID_ENTITY,
                    "Component '$keyName' entry $entryContext references $entity " +
                        "but the snapshot entity is $alive",
                )
            }

            val valueNode = objectNode.requiredNode("value")
            @Suppress("UNCHECKED_CAST")
            val typedCodec = codec as ComponentCodec<Any>
            val value = try {
                typedCodec.decode(valueNode)
            } catch (e: EcsSnapshotException) {
                throw error(
                    EcsSnapshotErrorCode.CODEC_FAILED,
                    "Codec for '$keyName' failed to decode $entity: ${e.message}",
                    e,
                )
            } catch (e: Exception) {
                throw error(
                    EcsSnapshotErrorCode.CODEC_FAILED,
                    "Codec for '$keyName' failed to decode $entity: ${e.message}",
                    e,
                )
            }
            entries += ParsedEntry(entity, value)
            previousIndex = entity.index
        }
        return entries
    }

    private fun buildWorld(parsed: ParsedSnapshot): EcsWorld {
        val world = EcsWorld()
        for (slot in parsed.freeSlots) {
            if (!world.restoreFreeSlot(slot)) {
                throw error(
                    EcsSnapshotErrorCode.INVALID_ENTITY,
                    "Could not restore free slot $slot",
                )
            }
        }
        for (entity in parsed.entities) {
            if (!world.restoreEntity(entity)) {
                throw error(
                    EcsSnapshotErrorCode.INVALID_ENTITY,
                    "Could not restore entity $entity",
                )
            }
        }
        for (component in parsed.components) {
            @Suppress("UNCHECKED_CAST")
            val codec = component.codec as ComponentCodec<Any>
            for (entry in component.entries) {
                try {
                    world.add(entry.entity, codec.key, entry.value)
                } catch (e: Exception) {
                    throw error(
                        EcsSnapshotErrorCode.CODEC_FAILED,
                        "Component '${component.keyName}' decoded an invalid value for " +
                            "${entry.entity}: ${e.message}",
                        e,
                    )
                }
            }
        }
        return world
    }

    private fun loadInto(world: EcsWorld, source: EcsWorld): EcsWorld {
        if (world.aliveCount != 0 || world.slotCount() != 0) {
            throw error(
                EcsSnapshotErrorCode.INVALID_ENTITY,
                "Target EcsWorld is not empty " +
                    "(alive=${world.aliveCount}, slots=${world.slotCount()})",
            )
        }
        for (slot in source.freeSlots()) {
            world.restoreFreeSlot(slot)
        }
        for (entity in source.entities()) {
            world.restoreEntity(entity)
        }
        for (key in source.componentKeys()) {
            @Suppress("UNCHECKED_CAST")
            val typedKey = key as ComponentKey<Any>
            source.forEachComponent(typedKey) { entity, value ->
                world.add(entity, typedKey, value)
            }
        }
        return world
    }

    private fun JsonNode.asObject(context: String): ObjectNode =
        this as? ObjectNode
            ?: throw error(
                EcsSnapshotErrorCode.INVALID_FIELD,
                "ECS snapshot $context must be an object",
            )

    private fun ObjectNode.requiredNode(field: String): JsonNode {
        val node = get(field)
        if (node == null || node.isNull) {
            throw error(
                EcsSnapshotErrorCode.INVALID_FIELD,
                "ECS snapshot field '$field' is required",
            )
        }
        return node
    }

    private fun ObjectNode.requiredArray(field: String): ArrayNode {
        val node = requiredNode(field)
        return node as? ArrayNode
            ?: throw error(
                EcsSnapshotErrorCode.INVALID_FIELD,
                "ECS snapshot field '$field' must be an array",
            )
    }

    private fun ObjectNode.requiredText(field: String): String {
        val node = requiredNode(field)
        if (!node.isTextual) {
            throw error(
                EcsSnapshotErrorCode.INVALID_FIELD,
                "ECS snapshot field '$field' must be a string",
            )
        }
        return node.textValue()
    }

    private fun ObjectNode.requiredNonNegativeInt(field: String, context: String): Int {
        val node = requiredNode(field)
        if (!node.isIntegralNumber || !node.canConvertToInt()) {
            throw error(
                EcsSnapshotErrorCode.INVALID_FIELD,
                "ECS snapshot $context field '$field' must be a 32-bit integer",
            )
        }
        val value = node.intValue()
        if (value < 0) {
            throw error(
                EcsSnapshotErrorCode.INVALID_FIELD,
                "ECS snapshot $context field '$field' must be non-negative, got $value",
            )
        }
        return value
    }

    private fun error(
        code: EcsSnapshotErrorCode,
        message: String,
        cause: Throwable? = null,
    ): EcsSnapshotException = EcsSnapshotException(code, message, cause)

    private data class ParsedSnapshot(
        val entities: List<EntityId>,
        val freeSlots: List<EntityId>,
        val components: List<ParsedComponent>,
        val skippedComponentKeys: List<String>,
    )

    private data class ParsedComponents(
        val components: List<ParsedComponent>,
        val skipped: List<String>,
    )

    private data class ParsedComponent(
        val keyName: String,
        val codec: ComponentCodec<*>,
        val entries: List<ParsedEntry>,
    )

    private data class ParsedEntry(
        val entity: EntityId,
        val value: Any,
    )
}
