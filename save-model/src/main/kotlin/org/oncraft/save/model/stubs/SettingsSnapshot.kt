package org.oncraft.save.model.stubs

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Настройки игры. Заглушка — язык, сложность, автосейв.
 */
data class SettingsSnapshot @JsonCreator constructor(
    @JsonProperty("language") val language: String = "en",
    @JsonProperty("difficulty") val difficulty: String = "normal",
    @JsonProperty("autoSave") val autoSave: Boolean = true,
    @JsonProperty("autosaveInterval") val autosaveInterval: Int = 300
)
