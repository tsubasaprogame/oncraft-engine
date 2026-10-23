package org.oncraft.core.settings

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * c.8.1: пользовательские настройки.
 * Хранятся в saves/settings.json отдельно от player save.
 */
data class AppSettings @JsonCreator constructor(
    @JsonProperty("masterVolume") val masterVolume: Float = 0.7f,
    @JsonProperty("musicSpaceVolume") val musicSpaceVolume: Float = 0.6f,
    @JsonProperty("musicPlanetVolume") val musicPlanetVolume: Float = 0.6f,
    @JsonProperty("uiVolume") val uiVolume: Float = 0.8f,
    @JsonProperty("combatVolume") val combatVolume: Float = 0.8f,
    @JsonProperty("language") val language: String = "en",
    @JsonProperty("overloadMode") val overloadMode: String = "hull",
    @JsonProperty("debugMode") val debugMode: Boolean = false,
    @JsonProperty("botMessageDelayMs") val botMessageDelayMs: Long = 1500
) {
    init {
        require(masterVolume in 0f..1f) { "masterVolume must be in [0,1]" }
        require(musicSpaceVolume in 0f..1f) { "musicSpaceVolume must be in [0,1]" }
        require(musicPlanetVolume in 0f..1f) { "musicPlanetVolume must be in [0,1]" }
        require(uiVolume in 0f..1f) { "uiVolume must be in [0,1]" }
        require(combatVolume in 0f..1f) { "combatVolume must be in [0,1]" }
        require(language in setOf("en", "ru")) { "language must be en|ru" }
        require(overloadMode in setOf("strict", "hull", "free")) {
            "overloadMode must be strict|hull|free, got: $overloadMode"
        }
        require(botMessageDelayMs in 0L..3000L) {
            "botMessageDelayMs must be in [0,3000], got: $botMessageDelayMs"
        }
    }
}
