package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Ссылка на предмет в инвентаре blueprint.
 * templateId ссылается на ItemTemplate.
 */
data class ItemRef(
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("count") val count: Int = 1,
    @JsonProperty("equipped") val equipped: Boolean = false
)
