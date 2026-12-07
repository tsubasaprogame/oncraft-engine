package org.oncraft.save.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Information about a save slot for UI display.
 * Read WITHOUT loading sections (only metadata).
 */
data class SaveSlotInfo @JsonCreator constructor(
    @JsonProperty("slot") val slot: String,
    @JsonProperty("metadata") val metadata: SaveMetadata,
    @JsonProperty("savedAt") val savedAt: String,
    @JsonProperty("formatVersion") val formatVersion: Int
) {
    /**
     * Empty slot if metadata.playerName is blank.
     * Not serialized (no @JsonProperty).
     */
    val isEmpty: Boolean
        get() = metadata.playerName.isEmpty()
}
