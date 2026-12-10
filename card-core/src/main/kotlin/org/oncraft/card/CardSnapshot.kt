package org.oncraft.card

/**
 * Deterministic, viewer-filtered table snapshot.
 *
 * Hidden cards are absent from [CardZoneSnapshot.cards]; only [CardZoneSnapshot.hiddenCount] and
 * the zone's total [CardZoneSnapshot.count] remain. This means a hidden zone can never leak a card
 * id, definition id, name, tag or metadata value through [toText].
 */
data class CardTableSnapshot(
    val viewer: String?,
    val debug: Boolean,
    val players: List<CardPlayerSnapshot>,
) {

    fun playerSnapshot(player: String): CardPlayerSnapshot? =
        players.firstOrNull { it.player == player }

    fun zoneSnapshot(player: String, zone: ZoneId): CardZoneSnapshot? =
        playerSnapshot(player)?.zones?.firstOrNull { it.zone == zone }

    /** Stable multi-line diagnostic used by tests and referee tooling. */
    fun toText(): String {
        val out = StringBuilder()
        out.append("CardTableSnapshot(viewer=")
        out.append(viewer ?: "spectator")
        out.append(", debug=")
        out.append(debug)
        out.append(")\n")
        players.forEach { player ->
            out.append("  ").append(player.player).append('\n')
            player.zones.forEach { zone ->
                out.append("    ").append(zone.zone.value)
                out.append('[').append(zone.count).append(']')
                out.append(" visibility=").append(zone.visibility)
                out.append(" maxSize=").append(zone.maxSize?.toString() ?: "none")
                if (zone.hiddenCount > 0) {
                    out.append(" hidden=").append(zone.hiddenCount)
                }
                if (zone.cards.isEmpty()) {
                    out.append(" cards: none")
                } else {
                    out.append(" cards: ")
                    out.append(zone.cards.joinToString("; ") { it.toText() })
                }
                out.append('\n')
            }
        }
        return out.toString()
    }
}

/** One player's zones in table order. */
data class CardPlayerSnapshot(
    val player: String,
    val zones: List<CardZoneSnapshot>,
)

/**
 * One zone in a snapshot.
 *
 * [count] is always the full zone size. [hiddenCount] is the number of cards hidden from the
 * viewer; [cards] contains only visible cards in top-first order.
 */
data class CardZoneSnapshot(
    val zone: ZoneId,
    val visibility: ZoneVisibility,
    val count: Int,
    val maxSize: Int?,
    val cards: List<CardSnapshotCard>,
    val hiddenCount: Int,
)

/** A card that is visible to the snapshot's viewer. */
data class CardSnapshotCard(
    val instanceId: CardInstanceId,
    val definitionId: CardDefinitionId,
    val name: String,
    val tags: List<String>,
    val metadata: List<CardMetadataEntry>,
    val faceDown: Boolean,
    val revealed: Boolean,
    val owner: String?,
) {

    /** Stable one-line diagnostic for this visible card. */
    fun toText(): String {
        val out = StringBuilder()
        out.append(instanceId)
        out.append(" \"").append(name).append('"')
        out.append(" tags=").append(tags.joinToString(prefix = "[", postfix = "]", separator = ","))
        if (metadata.isNotEmpty()) {
            out.append(" meta=")
            out.append(
                metadata.joinToString(prefix = "{", postfix = "}", separator = ",") {
                    "${it.key}=${it.value}"
                },
            )
        }
        out.append(" faceDown=").append(faceDown)
        out.append(" revealed=").append(revealed)
        return out.toString()
    }
}

/** Sorted metadata entry used by snapshots. */
data class CardMetadataEntry(
    val key: String,
    val value: String,
)
