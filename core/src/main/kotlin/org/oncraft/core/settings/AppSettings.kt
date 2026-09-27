package org.oncraft.core.settings

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * c.8.1: пользовательские настройки.
 * Хранятся в saves/settings.json отдельно от player save.
 */
data class AppSettings @JsonCreator constructor(
    @JsonProperty("masterVolume") val masterVolume: Float = 0.7f,
    @JsonProperty("musicVolume") val musicVolume: Float = 0.6f,
    @JsonProperty("sfxVolume") val sfxVolume: Float = 0.8f,
    @JsonProperty("language") val language: String = "en"
) {
    init {
        require(masterVolume in 0f..1f) { "masterVolume must be in [0,1]" }
        require(musicVolume in 0f..1f) { "musicVolume must be in [0,1]" }
        require(sfxVolume in 0f..1f) { "sfxVolume must be in [0,1]" }
        require(language in setOf("en", "ru")) { "language must be en|ru" }
    }
}
