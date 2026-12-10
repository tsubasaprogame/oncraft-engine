package org.oncraft.card

/** Visibility of a zone for viewer snapshots. */
enum class ZoneVisibility {
    /** Every viewer sees the zone and its cards. */
    PUBLIC,

    /** Only the zone's owner sees the cards; other viewers see only the count. */
    OWNER_ONLY,

    /** No viewer sees the cards; every viewer sees only the count. */
    HIDDEN,
}

/**
 * Configuration of one zone in a table.
 *
 * @property maxSize hard capacity, or `null` for unlimited. For [ZoneId.HAND] this is the hand
 *   limit used by [CardTable.drawToHand].
 * @property visibility default visibility rule for viewer snapshots.
 */
data class ZoneConfig(
    val zone: ZoneId,
    val visibility: ZoneVisibility = ZoneVisibility.PUBLIC,
    val maxSize: Int? = null,
) {

    init {
        require(maxSize == null || maxSize >= 0) {
            "Zone maxSize must be null or non-negative, got $maxSize"
        }
    }
}

/**
 * Insertion position in a zone.
 *
 * Index `0` is the top of the zone and `size - 1` is the bottom. [At] is an index in the
 * destination list **after** the card has been removed from its source zone, so moving within one
 * zone can be used for reordering.
 */
sealed interface CardPosition {
    /** Insert at index `0`. */
    data object Top : CardPosition

    /** Append after the current last card. */
    data object Bottom : CardPosition

    /** Insert at a zero-based index. Bounds are validated by the table. */
    data class At(val index: Int) : CardPosition

    companion object {
        val TOP: CardPosition get() = Top
        val BOTTOM: CardPosition get() = Bottom

        fun at(index: Int): CardPosition = At(index)
    }
}

/** Behaviour when a draw needs a card but the library is empty. */
enum class EmptyLibraryBehavior {
    /** Stop drawing and return the cards drawn so far. */
    DRAW_NOTHING,

    /** Move the discard pile into the library, shuffle it with the supplied RNG and continue. */
    RESHUFFLE_DISCARD,
}

/**
 * Table configuration.
 *
 * [zones] is also the stable zone display order. Standard zone defaults are produced by
 * [defaultZoneConfigs]; custom zones are appended by the caller.
 */
data class CardTableConfig(
    val zones: List<ZoneConfig> = defaultZoneConfigs(),
    val emptyLibraryBehavior: EmptyLibraryBehavior = EmptyLibraryBehavior.DRAW_NOTHING,
    val firstInstanceId: Long = 1L,
) {

    init {
        require(firstInstanceId >= 0L) {
            "firstInstanceId must be non-negative, got $firstInstanceId"
        }
    }
}

/** Standard zone configuration with standard visibility defaults. */
fun defaultZoneConfigs(): List<ZoneConfig> = listOf(
    ZoneConfig(ZoneId.LIBRARY, ZoneVisibility.HIDDEN),
    ZoneConfig(ZoneId.HAND, ZoneVisibility.OWNER_ONLY),
    ZoneConfig(ZoneId.DISCARD, ZoneVisibility.PUBLIC),
    ZoneConfig(ZoneId.EXILE, ZoneVisibility.PUBLIC),
    ZoneConfig(ZoneId.PLAY, ZoneVisibility.PUBLIC),
)
