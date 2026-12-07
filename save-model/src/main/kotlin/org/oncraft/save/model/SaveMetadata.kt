package org.oncraft.save.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Метаданные сохранения. Читаются быстро (без sections).
 * Используются для отображения списка слотов.
 */
data class SaveMetadata(
    val playerName: String = "",
    val gameVersion: String = "0.5.0",
    val playtimeSeconds: Long = 0,
    val questTitle: String? = null,
    val location: String? = null,
    val fileSizeBytes: Long = 0
) {
    companion object {
        val EMPTY = SaveMetadata()
    }
}
