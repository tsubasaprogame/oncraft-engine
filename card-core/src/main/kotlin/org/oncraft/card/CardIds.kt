package org.oncraft.card

/**
 * Stable, typed identifier of a card definition (a rules-agnostic card template).
 *
 * The name is opaque to this module. It is used only as an identity and as a stable key; the card
 * engine never interprets it. Ordering is lexicographic by [name] so diagnostics are stable.
 */
data class CardDefinitionId(val name: String) : Comparable<CardDefinitionId> {

    init {
        require(name.isNotBlank()) { "Card definition id must not be blank" }
    }

    override fun compareTo(other: CardDefinitionId): Int = name.compareTo(other.name)

    override fun toString(): String = name
}

/**
 * Stable, typed identifier of one physical (or logical) card instance.
 *
 * Values are non-negative. The module allocates them sequentially in deck input order, so the same
 * deck construction sequence always produces the same ids.
 */
data class CardInstanceId(val value: Long) : Comparable<CardInstanceId> {

    init {
        require(value >= 0L) { "Card instance id must be non-negative, got $value" }
    }

    override fun compareTo(other: CardInstanceId): Int = value.compareTo(other.value)

    override fun toString(): String = "card#$value"
}

/**
 * Stable zone identifier.
 *
 * The five standard zones are exposed as [CardZone] and through the companion constants. Custom
 * zones are ordinary [ZoneId] values registered in a table's zone configuration.
 */
data class ZoneId(val value: String) : Comparable<ZoneId> {

    init {
        require(value.isNotBlank()) { "Zone id must not be blank" }
    }

    override fun compareTo(other: ZoneId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    companion object {
        val LIBRARY: ZoneId = ZoneId("LIBRARY")
        val HAND: ZoneId = ZoneId("HAND")
        val DISCARD: ZoneId = ZoneId("DISCARD")
        val EXILE: ZoneId = ZoneId("EXILE")
        val PLAY: ZoneId = ZoneId("PLAY")
    }
}

/** The standard card zones. Custom zones are created as [ZoneId] values. */
enum class CardZone(val id: ZoneId) {
    LIBRARY(ZoneId.LIBRARY),
    HAND(ZoneId.HAND),
    DISCARD(ZoneId.DISCARD),
    EXILE(ZoneId.EXILE),
    PLAY(ZoneId.PLAY),
    ;

    companion object {
        /** Returns the standard zone for [id], or `null` for a custom zone. */
        fun fromId(id: ZoneId): CardZone? = entries.firstOrNull { it.id == id }
    }
}
