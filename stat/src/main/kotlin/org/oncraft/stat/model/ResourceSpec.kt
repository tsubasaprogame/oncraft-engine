package org.oncraft.stat.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Описание ресурса или модификатора.
 *
 * kind должен быть RESOURCE или MODIFIER. Если PARAMETER —
 * это конфиг-ошибка, фиксируется StatConfig.validate() как warning.
 * Конструктор не падает: конфиг может прийти из сети или мода.
 *
 * max = null означает отсутствие верхнего предела.
 */
data class ResourceSpec(
    @JsonProperty("id") val id: StatId,
    @JsonProperty("name") val name: String,
    @JsonProperty("icon") val icon: String,
    @JsonProperty("kind") val kind: StatKind,
    @JsonProperty("displayOrder") val displayOrder: Int,
    @JsonProperty("start") val start: Int,
    @JsonProperty("max") val max: Int? = null,
    @JsonProperty("min") val min: Int = 0,
    @JsonProperty("visibleFromDay") val visibleFromDay: Int = 1
)
