package org.oncraft.card

/**
 * One entry of the deterministic card event log.
 *
 * Sequences are allocated by a single table counter and strictly increase for the lifetime of the
 * table, including across [CardTable.drainEvents] calls. Events describe state changes only; they
 * are server/referee data and are not viewer-filtered.
 */
sealed interface CardEvent {
    val sequence: Long
    val player: String

    /** The library was shuffled. */
    data class LibraryShuffled(
        override val sequence: Long,
        override val player: String,
        val count: Int,
        val zone: ZoneId = ZoneId.LIBRARY,
    ) : CardEvent

    /** A card moved from the library to the hand by a draw. */
    data class CardDrawn(
        override val sequence: Long,
        override val player: String,
        val instanceId: CardInstanceId,
        val fromZone: ZoneId,
        val toZone: ZoneId,
    ) : CardEvent

    /** A card moved between zones or between players. */
    data class CardMoved(
        override val sequence: Long,
        override val player: String,
        val instanceId: CardInstanceId,
        val fromPlayer: String,
        val fromZone: ZoneId,
        val toPlayer: String,
        val toZone: ZoneId,
    ) : CardEvent

    /** A card was discarded from its current zone. */
    data class CardDiscarded(
        override val sequence: Long,
        override val player: String,
        val instanceId: CardInstanceId,
        val fromZone: ZoneId,
        val toZone: ZoneId,
    ) : CardEvent

    /** A card was milled from the top of the library into the discard pile. */
    data class CardMilled(
        override val sequence: Long,
        override val player: String,
        val instanceId: CardInstanceId,
        val fromZone: ZoneId,
        val toZone: ZoneId,
    ) : CardEvent

    /** The discard pile was moved into the library and the library was shuffled. */
    data class LibraryReshuffled(
        override val sequence: Long,
        override val player: String,
        val count: Int,
        val fromZone: ZoneId,
        val toZone: ZoneId,
    ) : CardEvent

    /** A draw stopped because the hand-limit (HAND `maxSize`) was reached. */
    data class HandLimitExceeded(
        override val sequence: Long,
        override val player: String,
        val limit: Int,
        val requested: Int,
        val drawn: Int,
    ) : CardEvent

    /** A card was explicitly revealed to every viewer. */
    data class CardRevealed(
        override val sequence: Long,
        override val player: String,
        val instanceId: CardInstanceId,
        val zone: ZoneId,
    ) : CardEvent
}
