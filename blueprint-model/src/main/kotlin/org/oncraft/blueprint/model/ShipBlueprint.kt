package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Настройки корабля внутри blueprint.
 *
 * templateId ссылается на ShipTemplate в :template-model.
 * stats — override поверх template.stats.
 */
data class ShipBlueprint(
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("customName") val customName: String? = null,
    @JsonProperty("stats") val stats: Map<String, Int> = emptyMap()
)
