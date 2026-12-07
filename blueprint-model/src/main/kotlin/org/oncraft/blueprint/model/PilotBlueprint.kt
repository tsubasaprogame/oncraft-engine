package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Настройки пилота внутри blueprint.
 * templateId ссылается на CharacterTemplate в :template-model.
 */
data class PilotBlueprint(
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("customName") val customName: String? = null,
    @JsonProperty("skills") val skills: Map<String, Int> = emptyMap()
)
