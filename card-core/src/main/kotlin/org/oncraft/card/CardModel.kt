package org.oncraft.card

import java.util.LinkedHashMap

/**
 * Rules-agnostic card definition.
 *
 * The module stores [tags] and [metadata] but never interprets them. They are useful for deck
 * builders, filters and UI layers, while rules such as costs, effects and targets belong to a
 * higher-level game module.
 *
 * [tags] are a set and [metadata] is a string map; both are normalised into sorted order by
 * [normalized] before the engine stores them, so iteration and diagnostics never depend on hash
 * order.
 */
data class CardDefinition(
    val definitionId: CardDefinitionId,
    val name: String,
    val tags: Set<String> = emptySet(),
    val metadata: Map<String, String> = emptyMap(),
) {

    init {
        require(name.isNotBlank()) { "Card name must not be blank" }
        require(tags.none { it.isBlank() }) { "Card tags must not contain blank values" }
        require(metadata.keys.none { it.isBlank() }) { "Card metadata keys must not be blank" }
    }

    /** Returns a copy with sorted, detached tag and metadata collections. */
    fun normalized(): CardDefinition = copy(
        tags = tags.toSortedSet(),
        metadata = metadata.toSortedMap(),
    )
}

/**
 * One card instance in a deck or table.
 *
 * [owner] is the current owner; it is `null` only while a deck is detached from a table. A table
 * always assigns an owner when a card is placed into a per-player zone. [faceDown] is a
 * presentation and visibility hint: a face-down card is hidden from every viewer except its owner
 * and full-debug snapshots.
 */
data class CardInstance(
    val instanceId: CardInstanceId,
    val definitionId: CardDefinitionId,
    val owner: String? = null,
    val faceDown: Boolean = false,
) {

    init {
        require(owner == null || owner.isNotBlank()) { "Card owner must be null or non-blank" }
    }
}

/**
 * Duplicate policy for deck construction.
 *
 * Duplicate **instance** ids are always rejected; this policy only controls repeated definition
 * ids in the input list.
 */
enum class DuplicatePolicy {
    /** Repeated definitions create separate copies with distinct instance ids. */
    ALLOW_COPIES,

    /** Repeated definition ids fail with [CardErrorCode.DUPLICATE_DEFINITION]. */
    REJECT_COPIES,
}

/**
 * Deterministic deck value.
 *
 * A deck owns a definition lookup and an ordered list of card instances. It is plain data: it has
 * no table state, no zones and no serialization framework dependency. Instance ids are allocated
 * sequentially from `firstInstanceId` in input order, so the same input always produces the same
 * ids.
 */
class CardDeck private constructor(
    val definitions: Map<CardDefinitionId, CardDefinition>,
    val instances: List<CardInstance>,
) {

    init {
        val seen = mutableSetOf<CardInstanceId>()
        instances.forEach { instance ->
            require(seen.add(instance.instanceId)) {
                "Duplicate card instance id ${instance.instanceId} in deck"
            }
            require(definitions.containsKey(instance.definitionId)) {
                "Card ${instance.instanceId} references missing definition ${instance.definitionId}"
            }
        }
    }

    /** Number of card instances in the deck. */
    val size: Int get() = instances.size

    /** Returns the definition of [instanceId] or fails with [CardErrorCode.CARD_NOT_FOUND]. */
    fun definitionOf(instanceId: CardInstanceId): CardDefinition {
        val instance = instanceOf(instanceId)
        return definitions[instance.definitionId]
            ?: throw CardException(
                CardErrorCode.DEFINITION_NOT_FOUND,
                "Unknown definition '${instance.definitionId}' for card $instanceId",
            )
    }

    /** Returns the instance [instanceId] or fails with [CardErrorCode.CARD_NOT_FOUND]. */
    fun instanceOf(instanceId: CardInstanceId): CardInstance =
        instances.firstOrNull { it.instanceId == instanceId }
            ?: throw CardException(CardErrorCode.CARD_NOT_FOUND, "Unknown card $instanceId")

    companion object {

        /**
         * Builds a deck from definitions. Every list entry becomes one instance.
         *
         * @param firstInstanceId first id in the generated sequence; later cards use consecutive
         *   values in input order.
         */
        fun of(
            definitions: List<CardDefinition>,
            policy: DuplicatePolicy = DuplicatePolicy.ALLOW_COPIES,
            owner: String? = null,
            firstInstanceId: Long = 1L,
        ): CardDeck {
            require(firstInstanceId >= 0L) {
                "firstInstanceId must be non-negative, got $firstInstanceId"
            }
            require(owner == null || owner.isNotBlank()) { "Deck owner must be null or non-blank" }

            val byId = LinkedHashMap<CardDefinitionId, CardDefinition>()
            val seenDefinitionIds = mutableSetOf<CardDefinitionId>()
            val result = ArrayList<CardInstance>(definitions.size)

            definitions.forEachIndexed { index, definition ->
                val normalized = definition.normalized()
                registerDefinition(byId, normalized)

                if (!seenDefinitionIds.add(normalized.definitionId) &&
                    policy == DuplicatePolicy.REJECT_COPIES
                ) {
                    throw CardException(
                        CardErrorCode.DUPLICATE_DEFINITION,
                        "Duplicate definition '${normalized.definitionId}' in deck",
                    )
                }

                result += CardInstance(
                    instanceId = nextInstanceId(firstInstanceId, index),
                    definitionId = normalized.definitionId,
                    owner = owner,
                    faceDown = false,
                )
            }

            return CardDeck(byId, result)
        }

        /**
         * Builds a deck from explicit instances. Every instance must reference one of
         * [definitions], and instance ids must be unique.
         */
        fun ofInstances(
            instances: List<CardInstance>,
            definitions: List<CardDefinition> = emptyList(),
            policy: DuplicatePolicy = DuplicatePolicy.ALLOW_COPIES,
        ): CardDeck {
            val byId = LinkedHashMap<CardDefinitionId, CardDefinition>()
            val seenDefinitionIds = mutableSetOf<CardDefinitionId>()

            definitions.forEach { definition ->
                val normalized = definition.normalized()
                registerDefinition(byId, normalized)
                if (!seenDefinitionIds.add(normalized.definitionId) &&
                    policy == DuplicatePolicy.REJECT_COPIES
                ) {
                    throw CardException(
                        CardErrorCode.DUPLICATE_DEFINITION,
                        "Duplicate definition '${normalized.definitionId}' in deck",
                    )
                }
            }

            val seenInstanceIds = mutableSetOf<CardInstanceId>()
            instances.forEach { instance ->
                if (!seenInstanceIds.add(instance.instanceId)) {
                    throw CardException(
                        CardErrorCode.DUPLICATE_CARD,
                        "Duplicate card instance id ${instance.instanceId}",
                    )
                }
                if (!byId.containsKey(instance.definitionId)) {
                    throw CardException(
                        CardErrorCode.DEFINITION_NOT_FOUND,
                        "Card ${instance.instanceId} references unknown definition " +
                            "'${instance.definitionId}'",
                    )
                }
            }

            return CardDeck(byId, instances.toList())
        }

        private fun registerDefinition(
            target: MutableMap<CardDefinitionId, CardDefinition>,
            definition: CardDefinition,
        ) {
            val existing = target[definition.definitionId]
            if (existing == null) {
                target[definition.definitionId] = definition
            } else if (existing != definition) {
                throw CardException(
                    CardErrorCode.INCONSISTENT_DEFINITION,
                    "Definition '${definition.definitionId}' has conflicting bodies",
                )
            }
        }

        private fun nextInstanceId(firstInstanceId: Long, index: Int): CardInstanceId {
            require(firstInstanceId <= Long.MAX_VALUE - index.toLong()) {
                "Card instance id range overflows at index $index from $firstInstanceId"
            }
            return CardInstanceId(firstInstanceId + index.toLong())
        }
    }
}
