package org.oncraft.template.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Ссылка на шаблон. Используется в других шаблонах (например, в character
 * может быть список equippedItems — ссылок на item-шаблоны).
 */
data class TemplateRef @JsonCreator constructor(
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("count") val count: Int = 1
)
