package org.oncraft.card

import java.util.LinkedHashMap
import org.oncraft.procgen.ProcgenCollections
import org.oncraft.procgen.SeededRandom

/**
 * One zone of one player.
 *
 * [cards] are ordered top-first: index `0` is the top. Mutation is deliberately limited to the
 * table so the one-zone-per-card invariant has a single owner.
 */
class CardZoneState internal constructor(
    val playerId: String,
    val config: ZoneConfig,
) {
    private val cardIds = ArrayList<CardInstanceId>()

    val zone: ZoneId get() = config.zone
    val visibility: ZoneVisibility get() = config.visibility
    val maxSize: Int? get() = config.maxSize
    val size: Int get() = cardIds.size

    /** Detached, top-first list of card ids. */
    fun cards(): List<CardInstanceId> = cardIds.toList()

    internal fun mutableCards(): MutableList<CardInstanceId> = cardIds

    internal fun firstCard(): CardInstanceId = cardIds.first()

    internal fun replaceAll(newCards: List<CardInstanceId>) {
        cardIds.clear()
        cardIds.addAll(newCards)
    }
}

/** Read-only per-player view of the configured zones. */
class CardPlayerState internal constructor(
    val playerId: String,
    zoneConfigs: List<ZoneConfig>,
) {
    private val byZone = LinkedHashMap<ZoneId, CardZoneState>()

    init {
        zoneConfigs.forEach { byZone[it.zone] = CardZoneState(playerId, it) }
    }

    /** Zones in table configuration order. */
    val zones: List<CardZoneState> = byZone.values.toList()

    fun zone(zone: ZoneId): CardZoneState = byZone[zone] ?: throw CardException(
        CardErrorCode.INVALID_ZONE,
        "Player '$playerId' has no zone '$zone'",
    )

    fun zoneOrNull(zone: ZoneId): CardZoneState? = byZone[zone]

    fun count(zone: ZoneId): Int = zone(zone).size
}

/** Current location of a card. */
data class CardPlacement(
    val player: String,
    val zone: ZoneId,
    val index: Int,
)

/**
 * Deterministic card table: typed cards, per-player zones, seeded library operations, an event log
 * and viewer-filtered snapshots.
 *
 * ## Invariants
 *
 * Every card registered in the table exists in exactly one player zone, its `owner` matches that
 * zone's player, and its placement entry points at that zone. [checkInvariants] verifies this
 * explicitly; every mutating operation preserves it.
 *
 * ## Determinism
 *
 * The table never reads a clock, a platform random source or a hash-ordered collection. Randomness
 * exists only in the explicit [SeededRandom] arguments of [shuffleLibrary], [reshuffleDiscard] and
 * [drawToHand]. Player order, zone order, card order, event order and snapshot order are all
 * insertion/configuration order.
 */
class CardTable private constructor(
    val players: List<String>,
    val zones: List<ZoneConfig>,
    val emptyLibraryBehavior: EmptyLibraryBehavior,
    private var nextInstanceId: Long,
) {
    private val playerStates: Map<String, CardPlayerState> =
        LinkedHashMap<String, CardPlayerState>().apply {
            players.forEach { put(it, CardPlayerState(it, zones)) }
        }

    private val definitions = LinkedHashMap<CardDefinitionId, CardDefinition>()
    private val cards = LinkedHashMap<CardInstanceId, CardInstance>()
    private val placements = LinkedHashMap<CardInstanceId, Placement>()
    private val revealedCards = mutableSetOf<CardInstanceId>()
    private val pendingEvents = ArrayList<CardEvent>()
    private var sequence = 0L

    /** Number of cards currently registered in the table. */
    val cardCount: Int get() = cards.size

    /** Sequence of the most recently emitted event, or `0` if none has been emitted. */
    val lastEventSequence: Long get() = sequence

    // --- lookup ---------------------------------------------------------------

    fun playerState(player: String): CardPlayerState = playerStates[player] ?: throw CardException(
        CardErrorCode.UNKNOWN_PLAYER,
        "Unknown player '$player'",
    )

    fun card(instanceId: CardInstanceId): CardInstance = cards[instanceId] ?: throw CardException(
        CardErrorCode.CARD_NOT_FOUND,
        "Unknown card $instanceId",
    )

    fun definition(definitionId: CardDefinitionId): CardDefinition =
        definitions[definitionId] ?: throw CardException(
            CardErrorCode.DEFINITION_NOT_FOUND,
            "Unknown card definition '$definitionId'",
        )

    fun definitionOf(instanceId: CardInstanceId): CardDefinition =
        definition(card(instanceId).definitionId)

    fun placementOf(instanceId: CardInstanceId): CardPlacement {
        val placement = requirePlacement(instanceId)
        val zoneState = playerState(placement.player).zone(placement.zone)
        val index = zoneState.cards().indexOf(instanceId)
        if (index < 0) {
            throw CardException(
                CardErrorCode.INVARIANT_VIOLATION,
                "Card $instanceId is missing from ${placement.player}/${placement.zone}",
            )
        }
        return CardPlacement(placement.player, placement.zone, index)
    }

    /** Cards in [player]'s [zone], top-first. */
    fun cardsIn(player: String, zone: ZoneId): List<CardInstance> =
        playerState(player).zone(zone).cards().map { card(it) }

    /** True when [instanceId] has been explicitly revealed. */
    fun isRevealed(instanceId: CardInstanceId): Boolean = revealedCards.contains(instanceId)

    /** Non-draining view of pending events. */
    fun peekEvents(): List<CardEvent> = pendingEvents.toList()

    /** Returns and clears pending events. Event sequences keep increasing afterwards. */
    fun drainEvents(): List<CardEvent> {
        val events = pendingEvents.toList()
        pendingEvents.clear()
        return events
    }

    // --- deck construction ----------------------------------------------------

    /**
     * Builds a deck with table-allocated instance ids and adds it to [player]'s [zone].
     *
     * Instance ids continue from the table's next id, so adding several decks to one table can
     * never collide.
     */
    fun addDeck(
        player: String,
        definitions: List<CardDefinition>,
        policy: DuplicatePolicy = DuplicatePolicy.ALLOW_COPIES,
        zone: ZoneId = ZoneId.LIBRARY,
        position: CardPosition = CardPosition.BOTTOM,
    ): List<CardInstanceId> {
        val deck = CardDeck.of(
            definitions = definitions,
            policy = policy,
            owner = player,
            firstInstanceId = nextInstanceId,
        )
        return addDeck(player, deck, zone, position)
    }

    /** Adds one card in [zone] using a table-allocated id. */
    fun addCard(
        player: String,
        definition: CardDefinition,
        zone: ZoneId = ZoneId.LIBRARY,
        position: CardPosition = CardPosition.BOTTOM,
    ): CardInstanceId =
        addDeck(player, listOf(definition), DuplicatePolicy.ALLOW_COPIES, zone, position).single()

    /**
     * Adds a detached [deck] to [player]'s [zone].
     *
     * Deck instances must be unowned or owned by [player]. Instance ids must not already exist in
     * this table. Definitions are registered by id; a conflicting body fails with
     * [CardErrorCode.INCONSISTENT_DEFINITION].
     */
    fun addDeck(
        player: String,
        deck: CardDeck,
        zone: ZoneId = ZoneId.LIBRARY,
        position: CardPosition = CardPosition.BOTTOM,
    ): List<CardInstanceId> {
        val targetState = playerState(player)
        val targetZone = targetState.zone(zone)

        deck.instances.forEach { instance ->
            if (instance.owner != null && instance.owner != player) {
                throw CardException(
                    CardErrorCode.OWNER_MISMATCH,
                    "Card ${instance.instanceId} belongs to '${instance.owner}', not '$player'",
                )
            }
            if (cards.containsKey(instance.instanceId)) {
                throw CardException(
                    CardErrorCode.DUPLICATE_CARD,
                    "Card ${instance.instanceId} already exists",
                )
            }
        }

        val resolvedDefinitions = LinkedHashMap<CardDefinitionId, CardDefinition>()
        deck.definitions.values.forEach { definition ->
            val normalized = definition.normalized()
            val existing = definitions[normalized.definitionId]
                ?: resolvedDefinitions[normalized.definitionId]
            if (existing != null && existing != normalized) {
                throw CardException(
                    CardErrorCode.INCONSISTENT_DEFINITION,
                    "Definition '${normalized.definitionId}' conflicts with an existing definition",
                )
            }
            resolvedDefinitions[normalized.definitionId] = existing ?: normalized
        }
        deck.instances.forEach { instance ->
            if (!resolvedDefinitions.containsKey(instance.definitionId)) {
                throw CardException(
                    CardErrorCode.DEFINITION_NOT_FOUND,
                    "Card ${instance.instanceId} references unknown definition " +
                        "'${instance.definitionId}'",
                )
            }
        }

        val maxSize = targetZone.maxSize
        if (maxSize != null && targetZone.size + deck.size > maxSize) {
            throw CardException(
                CardErrorCode.ZONE_FULL,
                "Zone '$zone' holds ${targetZone.size} cards, cannot add ${deck.size} " +
                    "(max $maxSize)",
            )
        }
        val insertIndex = insertIndex(targetZone.size, position)

        resolvedDefinitions.forEach { (definitionId, definition) ->
            if (!definitions.containsKey(definitionId)) definitions[definitionId] = definition
        }
        val stored = deck.instances.map { it.copy(owner = player) }
        stored.forEach { cards[it.instanceId] = it }
        targetZone.mutableCards().addAll(insertIndex, stored.map { it.instanceId })
        stored.forEach { placements[it.instanceId] = Placement(player, zone) }
        advanceNextInstanceId(stored)
        return stored.map { it.instanceId }
    }

    // --- library operations ---------------------------------------------------

    /**
     * Shuffles [player]'s library in place using [rng]. Only the library order changes.
     *
     * The shuffle is [ProcgenCollections.shuffle], so the exact result is part of the
     * determinism contract. Returns the library size.
     */
    fun shuffleLibrary(player: String, rng: SeededRandom): Int {
        val library = playerState(player).zone(ZoneId.LIBRARY)
        val shuffled = ProcgenCollections.shuffle(library.cards(), rng)
        library.replaceAll(shuffled)
        emit { seq ->
            CardEvent.LibraryShuffled(
                sequence = seq,
                player = player,
                count = shuffled.size,
                zone = ZoneId.LIBRARY,
            )
        }
        return shuffled.size
    }

    /**
     * Moves the discard pile into the library and shuffles the whole library with [rng].
     *
     * Returns the number of cards moved from the discard pile. An empty discard pile is a no-op
     * and emits no event.
     */
    fun reshuffleDiscard(player: String, rng: SeededRandom): Int {
        val state = playerState(player)
        val discard = state.zone(ZoneId.DISCARD)
        val library = state.zone(ZoneId.LIBRARY)
        if (discard.size == 0) return 0

        val maxSize = library.maxSize
        if (maxSize != null && library.size + discard.size > maxSize) {
            throw CardException(
                CardErrorCode.ZONE_FULL,
                "Library would exceed maxSize $maxSize when reshuffling ${discard.size} cards",
            )
        }

        val moved = discard.cards()
        discard.replaceAll(emptyList())
        library.mutableCards().addAll(moved)
        moved.forEach { placements[it] = Placement(player, ZoneId.LIBRARY) }
        val shuffled = ProcgenCollections.shuffle(library.cards(), rng)
        library.replaceAll(shuffled)

        emit { seq ->
            CardEvent.LibraryReshuffled(
                sequence = seq,
                player = player,
                count = moved.size,
                fromZone = ZoneId.DISCARD,
                toZone = ZoneId.LIBRARY,
            )
        }
        return moved.size
    }

    /**
     * Draws up to [count] cards from the top of the library into the hand.
     *
     * The HAND zone's `maxSize` is the hand limit. Before drawing, the operation checks whether a
     * reshuffle will be needed; [EmptyLibraryBehavior.RESHUFFLE_DISCARD] therefore requires [rng]
     * as soon as the requested draws exceed the current library and the discard pile is not empty.
     * If the hand limit is reached first, no reshuffle is needed.
     *
     * On a hand limit the draw stops, any cards already drawn stay in hand, and exactly one
     * [CardEvent.HandLimitExceeded] is emitted. With [EmptyLibraryBehavior.DRAW_NOTHING] an empty
     * library simply ends the draw. Drawn cards are appended to the bottom of the hand in draw
     * order.
     */
    fun drawToHand(
        player: String,
        count: Int,
        rng: SeededRandom? = null,
    ): List<CardInstanceId> {
        requireCount(count)
        val state = playerState(player)
        val library = state.zone(ZoneId.LIBRARY)
        val hand = state.zone(ZoneId.HAND)
        val discard = state.zone(ZoneId.DISCARD)

        val handCapacity = hand.maxSize?.let { maxOf(0, it - hand.size) } ?: Int.MAX_VALUE
        val possibleDraws = minOf(count, handCapacity)
        if (emptyLibraryBehavior == EmptyLibraryBehavior.RESHUFFLE_DISCARD &&
            possibleDraws > library.size &&
            discard.size > 0 &&
            rng == null
        ) {
            throw CardException(
                CardErrorCode.RNG_REQUIRED,
                "Drawing $count with RESHUFFLE_DISCARD requires a SeededRandom",
            )
        }

        val drawn = ArrayList<CardInstanceId>()
        while (drawn.size < count) {
            val limit = hand.maxSize
            if (limit != null && hand.size >= limit) {
                emit { seq ->
                    CardEvent.HandLimitExceeded(
                        sequence = seq,
                        player = player,
                        limit = limit,
                        requested = count,
                        drawn = drawn.size,
                    )
                }
                break
            }

            if (library.size == 0) {
                when (emptyLibraryBehavior) {
                    EmptyLibraryBehavior.DRAW_NOTHING -> break
                    EmptyLibraryBehavior.RESHUFFLE_DISCARD -> {
                        if (discard.size == 0) break
                        val activeRng = rng ?: throw CardException(
                            CardErrorCode.RNG_REQUIRED,
                            "Reshuffling a non-empty discard pile requires a SeededRandom",
                        )
                        reshuffleDiscard(player, activeRng)
                        if (library.size == 0) break
                    }
                }
            }

            val instanceId = library.firstCard()
            val moved = relocate(instanceId, player, ZoneId.HAND, CardPosition.BOTTOM)
            drawn += instanceId
            emit { seq ->
                CardEvent.CardDrawn(
                    sequence = seq,
                    player = player,
                    instanceId = instanceId,
                    fromZone = moved.fromZone,
                    toZone = ZoneId.HAND,
                )
            }
        }
        return drawn
    }

    /** Alias for [drawToHand]. */
    fun draw(
        player: String,
        count: Int,
        rng: SeededRandom? = null,
    ): List<CardInstanceId> = drawToHand(player, count, rng)

    /**
     * Mills up to [count] cards from the top of the library into the discard pile.
     *
     * Milling does not reshuffle and stops at the end of the library. Returns the milled cards in
     * order.
     */
    fun mill(player: String, count: Int): List<CardInstanceId> {
        requireCount(count)
        val state = playerState(player)
        val library = state.zone(ZoneId.LIBRARY)
        val discard = state.zone(ZoneId.DISCARD)
        val available = minOf(count, library.size)
        val maxSize = discard.maxSize
        if (maxSize != null && discard.size + available > maxSize) {
            throw CardException(
                CardErrorCode.ZONE_FULL,
                "Discard would exceed maxSize $maxSize when milling $available cards",
            )
        }

        val milled = ArrayList<CardInstanceId>(available)
        repeat(available) {
            val instanceId = library.firstCard()
            val moved = relocate(instanceId, player, ZoneId.DISCARD, CardPosition.BOTTOM)
            milled += instanceId
            emit { seq ->
                CardEvent.CardMilled(
                    sequence = seq,
                    player = player,
                    instanceId = instanceId,
                    fromZone = moved.fromZone,
                    toZone = ZoneId.DISCARD,
                )
            }
        }
        return milled
    }

    /** Discards [instanceId] from [player]'s zones into the bottom of their discard pile. */
    fun discard(player: String, instanceId: CardInstanceId): CardInstanceId {
        val placement = requirePlacement(instanceId)
        if (placement.player != player) {
            throw CardException(
                CardErrorCode.NOT_OWNER,
                "Card $instanceId belongs to '${placement.player}', not '$player'",
            )
        }
        if (placement.zone == ZoneId.DISCARD) {
            throw CardException(
                CardErrorCode.CARD_ALREADY_IN_ZONE,
                "Card $instanceId is already in the discard pile",
            )
        }
        val moved = relocate(instanceId, player, ZoneId.DISCARD, CardPosition.BOTTOM)
        emit { seq ->
            CardEvent.CardDiscarded(
                sequence = seq,
                player = player,
                instanceId = instanceId,
                fromZone = moved.fromZone,
                toZone = ZoneId.DISCARD,
            )
        }
        return instanceId
    }

    /** Discards [instanceId] from its current owner's zones. */
    fun discard(instanceId: CardInstanceId): CardInstanceId =
        discard(requirePlacement(instanceId).player, instanceId)

    // --- movement and reveal --------------------------------------------------

    /** Moves [instanceId] within its owner's zones. */
    fun moveCard(
        instanceId: CardInstanceId,
        toZone: ZoneId,
        position: CardPosition = CardPosition.BOTTOM,
    ): CardInstanceId {
        val placement = requirePlacement(instanceId)
        return moveCard(instanceId, placement.player, toZone, position)
    }

    /**
     * Moves [instanceId] to [toPlayer]'s [toZone]. A cross-player move updates [CardInstance.owner]
     * to the destination player.
     */
    fun moveCard(
        instanceId: CardInstanceId,
        toPlayer: String,
        toZone: ZoneId,
        position: CardPosition = CardPosition.BOTTOM,
    ): CardInstanceId {
        val placement = requirePlacement(instanceId)
        val moved = relocate(instanceId, toPlayer, toZone, position)
        emit { seq ->
            CardEvent.CardMoved(
                sequence = seq,
                player = placement.player,
                instanceId = instanceId,
                fromPlayer = moved.fromPlayer,
                fromZone = moved.fromZone,
                toPlayer = moved.toPlayer,
                toZone = moved.toZone,
            )
        }
        return instanceId
    }

    /**
     * Reveals [instanceId] to every viewer and clears its face-down flag.
     *
     * Returns `true` when the card changed, `false` when it was already public and revealed.
     */
    fun reveal(instanceId: CardInstanceId): Boolean {
        val instance = card(instanceId)
        if (revealedCards.contains(instanceId) && !instance.faceDown) return false

        revealedCards.add(instanceId)
        if (instance.faceDown) cards[instanceId] = instance.copy(faceDown = false)
        val placement = requirePlacement(instanceId)
        emit { seq ->
            CardEvent.CardRevealed(
                sequence = seq,
                player = placement.player,
                instanceId = instanceId,
                zone = placement.zone,
            )
        }
        return true
    }

    /**
     * Returns library cards whose definition matches [predicate], top-first. The table is not
     * mutated and no event is emitted.
     */
    fun searchLibrary(
        player: String,
        predicate: (CardDefinition) -> Boolean,
    ): List<CardInstanceId> =
        playerState(player).zone(ZoneId.LIBRARY).cards().filter { instanceId ->
            predicate(definitionOf(instanceId))
        }

    // --- invariants -----------------------------------------------------------

    /**
     * Verifies that every registered card is in exactly one zone, that ownership matches the zone
     * owner, and that placement entries are consistent. Throws
     * [CardErrorCode.INVARIANT_VIOLATION] with a deterministic error list on failure.
     */
    fun checkInvariants() {
        val errors = ArrayList<String>()
        val placed = mutableSetOf<CardInstanceId>()

        players.forEach { player ->
            val state = playerStates.getValue(player)
            state.zones.forEach { zoneState ->
                val maxSize = zoneState.maxSize
                if (maxSize != null && zoneState.size > maxSize) {
                    errors += "Zone $player/${zoneState.zone} size ${zoneState.size} " +
                        "exceeds $maxSize"
                }
                zoneState.cards().forEach { instanceId ->
                    if (!placed.add(instanceId)) {
                        errors += "Card $instanceId is placed in more than one zone"
                    }
                    val instance = cards[instanceId]
                    if (instance == null) {
                        errors += "Zone $player/${zoneState.zone} references unknown card " +
                            "$instanceId"
                    } else {
                        if (instance.owner != player) {
                            errors += "Card $instanceId owner '${instance.owner}' does not " +
                                "match zone owner '$player'"
                        }
                        val placement = placements[instanceId]
                        if (placement == null ||
                            placement.player != player ||
                            placement.zone != zoneState.zone
                        ) {
                            errors += "Placement of card $instanceId does not match " +
                                "$player/${zoneState.zone}"
                        }
                    }
                }
            }
        }

        if (placed.size != cards.size) {
            errors += "Placed card count ${placed.size} does not match registry size ${cards.size}"
        }
        if (placements.size != cards.size) {
            errors += "Placement count ${placements.size} does not match registry size ${cards.size}"
        }
        placements.forEach { (instanceId, placement) ->
            if (!placed.contains(instanceId)) {
                errors += "Card $instanceId has a placement but no zone entry"
            }
            val zoneState = playerStates[placement.player]?.zoneOrNull(placement.zone)
            if (zoneState == null || !zoneState.cards().contains(instanceId)) {
                errors += "Card $instanceId has a stale placement at " +
                    "${placement.player}/${placement.zone}"
            }
        }

        if (errors.isNotEmpty()) {
            throw CardException(
                CardErrorCode.INVARIANT_VIOLATION,
                errors.joinToString("; "),
            )
        }
    }

    /** True when [checkInvariants] does not throw. */
    fun invariantsHold(): Boolean = try {
        checkInvariants()
        true
    } catch (error: CardException) {
        false
    }

    // --- snapshots ------------------------------------------------------------

    /**
     * Viewer-filtered snapshot. `null` is a spectator (public zones only); a player id is a known
     * player (their own owner-only zones are visible). Unknown viewer ids are rejected.
     */
    fun snapshot(viewer: String?): CardTableSnapshot {
        if (viewer != null) playerState(viewer)
        return buildSnapshot(viewer, debug = false)
    }

    /** Full server/referee snapshot: every card is visible and no information is filtered. */
    fun debugSnapshot(): CardTableSnapshot = buildSnapshot(viewer = null, debug = true)

    private fun buildSnapshot(viewer: String?, debug: Boolean): CardTableSnapshot {
        val playerSnapshots = players.map { player ->
            val state = playerStates.getValue(player)
            val zoneSnapshots = state.zones.map { zoneState ->
                val visible = ArrayList<CardSnapshotCard>()
                var hiddenCount = 0
                zoneState.cards().forEach { instanceId ->
                    val instance = cards.getValue(instanceId)
                    if (isVisible(viewer, player, zoneState.visibility, instance, debug)) {
                        visible += snapshotCard(instance)
                    } else {
                        hiddenCount += 1
                    }
                }
                CardZoneSnapshot(
                    zone = zoneState.zone,
                    visibility = zoneState.visibility,
                    count = zoneState.size,
                    maxSize = zoneState.maxSize,
                    cards = visible,
                    hiddenCount = hiddenCount,
                )
            }
            CardPlayerSnapshot(player, zoneSnapshots)
        }
        return CardTableSnapshot(viewer, debug, playerSnapshots)
    }

    private fun isVisible(
        viewer: String?,
        zoneOwner: String,
        visibility: ZoneVisibility,
        instance: CardInstance,
        debug: Boolean,
    ): Boolean {
        if (debug) return true
        if (revealedCards.contains(instance.instanceId)) return true
        if (instance.faceDown && viewer != instance.owner) return false
        return when (visibility) {
            ZoneVisibility.PUBLIC -> true
            ZoneVisibility.OWNER_ONLY -> viewer != null && viewer == zoneOwner
            ZoneVisibility.HIDDEN -> false
        }
    }

    private fun snapshotCard(instance: CardInstance): CardSnapshotCard {
        val definition = definitions.getValue(instance.definitionId)
        return CardSnapshotCard(
            instanceId = instance.instanceId,
            definitionId = instance.definitionId,
            name = definition.name,
            tags = definition.tags.sorted(),
            metadata = definition.metadata.entries
                .sortedBy { it.key }
                .map { CardMetadataEntry(it.key, it.value) },
            faceDown = instance.faceDown,
            revealed = revealedCards.contains(instance.instanceId),
            owner = instance.owner,
        )
    }

    // --- internals ------------------------------------------------------------

    private data class Placement(val player: String, val zone: ZoneId)

    private data class MoveResult(
        val fromPlayer: String,
        val fromZone: ZoneId,
        val toPlayer: String,
        val toZone: ZoneId,
    )

    private fun requirePlacement(instanceId: CardInstanceId): Placement =
        placements[instanceId] ?: throw CardException(
            CardErrorCode.CARD_NOT_FOUND,
            "Card $instanceId is not in the table",
        )

    private fun relocate(
        instanceId: CardInstanceId,
        toPlayer: String,
        toZone: ZoneId,
        position: CardPosition,
    ): MoveResult {
        val from = requirePlacement(instanceId)
        val sourceZone = playerState(from.player).zone(from.zone)
        val targetZone = playerState(toPlayer).zone(toZone)
        val sameZone = from.player == toPlayer && from.zone == toZone
        val projectedSize = targetZone.size - if (sameZone) 1 else 0

        if (!sameZone) {
            val maxSize = targetZone.maxSize
            if (maxSize != null && targetZone.size + 1 > maxSize) {
                throw CardException(
                    CardErrorCode.ZONE_FULL,
                    "Zone '$toZone' is full (${targetZone.size}/$maxSize)",
                )
            }
        }

        val index = insertIndex(projectedSize, position)
        val sourceCards = sourceZone.mutableCards()
        val sourceIndex = sourceCards.indexOf(instanceId)
        if (sourceIndex < 0) {
            throw CardException(
                CardErrorCode.INVARIANT_VIOLATION,
                "Card $instanceId is missing from ${from.player}/${from.zone}",
            )
        }
        sourceCards.removeAt(sourceIndex)
        targetZone.mutableCards().add(index, instanceId)

        if (!sameZone) {
            placements[instanceId] = Placement(toPlayer, toZone)
            if (from.player != toPlayer) {
                cards[instanceId] = card(instanceId).copy(owner = toPlayer)
            }
        }
        return MoveResult(from.player, from.zone, toPlayer, toZone)
    }

    private fun insertIndex(size: Int, position: CardPosition): Int = when (position) {
        CardPosition.Top -> 0
        CardPosition.Bottom -> size
        is CardPosition.At -> {
            if (position.index < 0) {
                throw CardException(
                    CardErrorCode.INVALID_POSITION,
                    "Position index must be non-negative, got ${position.index}",
                )
            }
            if (position.index > size) {
                throw CardException(
                    CardErrorCode.POSITION_OUT_OF_BOUNDS,
                    "Position ${position.index} is out of bounds 0..$size",
                )
            }
            position.index
        }
    }

    private fun requireCount(count: Int) {
        if (count < 0) {
            throw CardException(
                CardErrorCode.INVALID_COUNT,
                "count must be non-negative, got $count",
            )
        }
    }

    private fun emit(event: (Long) -> CardEvent) {
        sequence += 1L
        pendingEvents += event(sequence)
    }

    private fun advanceNextInstanceId(added: List<CardInstance>) {
        if (added.isEmpty()) return
        val maxId = added.maxOf { it.instanceId.value }
        if (maxId >= nextInstanceId) {
            nextInstanceId = if (maxId == Long.MAX_VALUE) Long.MAX_VALUE else maxId + 1L
        }
    }

    companion object {

        /**
         * Creates a table with stable player order and zone configuration order.
         *
         * @throws CardException [CardErrorCode.INVALID_PLAYER] for a blank player or no players,
         *   [CardErrorCode.DUPLICATE_PLAYER] for repeated ids and
         *   [CardErrorCode.DUPLICATE_ZONE] for repeated zone configurations.
         */
        fun create(
            players: List<String>,
            config: CardTableConfig = CardTableConfig(),
        ): CardTable {
            if (players.isEmpty()) {
                throw CardException(
                    CardErrorCode.INVALID_PLAYER,
                    "At least one player is required",
                )
            }
            val uniquePlayers = mutableSetOf<String>()
            players.forEach { player ->
                if (player.isBlank()) {
                    throw CardException(
                        CardErrorCode.INVALID_PLAYER,
                        "Player id must not be blank",
                    )
                }
                if (!uniquePlayers.add(player)) {
                    throw CardException(
                        CardErrorCode.DUPLICATE_PLAYER,
                        "Duplicate player '$player'",
                    )
                }
            }
            val uniqueZones = mutableSetOf<ZoneId>()
            config.zones.forEach { zoneConfig ->
                if (!uniqueZones.add(zoneConfig.zone)) {
                    throw CardException(
                        CardErrorCode.DUPLICATE_ZONE,
                        "Duplicate zone config '${zoneConfig.zone}'",
                    )
                }
            }
            return CardTable(
                players = players.toList(),
                zones = config.zones.toList(),
                emptyLibraryBehavior = config.emptyLibraryBehavior,
                nextInstanceId = config.firstInstanceId,
            )
        }
    }
}
