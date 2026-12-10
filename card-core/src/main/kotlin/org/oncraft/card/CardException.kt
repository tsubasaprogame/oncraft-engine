package org.oncraft.card

/**
 * Stable classification of a [CardException].
 *
 * Codes are part of the public contract: callers and tests should branch on them instead of
 * parsing localized message text.
 */
enum class CardErrorCode {
    /** A card or definition id is malformed or the id space is exhausted. */
    INVALID_ID,

    /** A player id is blank or otherwise malformed. */
    INVALID_PLAYER,

    /** The same player id was supplied more than once. */
    DUPLICATE_PLAYER,

    /** The requested player is not part of the table. */
    UNKNOWN_PLAYER,

    /** A zone id is not registered in the table configuration. */
    INVALID_ZONE,

    /** The same zone id was configured more than once. */
    DUPLICATE_ZONE,

    /** A zone reached its configured maximum size. */
    ZONE_FULL,

    /** A card position is malformed (for example a negative index). */
    INVALID_POSITION,

    /** A card position index is outside the destination zone. */
    POSITION_OUT_OF_BOUNDS,

    /** Two copies of the same definition id have different bodies. */
    INCONSISTENT_DEFINITION,

    /** A definition id appears twice while the duplicate policy rejects copies. */
    DUPLICATE_DEFINITION,

    /** A card instance id appears twice. */
    DUPLICATE_CARD,

    /** A card instance id is not present in the table. */
    CARD_NOT_FOUND,

    /** A card definition id is not registered in the table or deck. */
    DEFINITION_NOT_FOUND,

    /** A card is already in the requested zone. */
    CARD_ALREADY_IN_ZONE,

    /** A card belongs to a different player than the operation target. */
    NOT_OWNER,

    /** A deck instance names a different owner than the target player. */
    OWNER_MISMATCH,

    /** A count argument is negative. */
    INVALID_COUNT,

    /** Reshuffling was requested without the explicit [org.oncraft.procgen.SeededRandom]. */
    RNG_REQUIRED,

    /** An internal one-zone-per-card invariant was violated. */
    INVARIANT_VIOLATION,
}

/**
 * Failure raised by the card foundation.
 *
 * Messages are deterministic. Callers should branch on [code], not on message text.
 */
class CardException(
    val code: CardErrorCode,
    message: String,
) : RuntimeException(message) {
    override fun toString(): String = "CardException($code): ${message.orEmpty()}"
}
