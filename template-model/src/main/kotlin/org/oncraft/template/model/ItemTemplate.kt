package org.oncraft.template.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ItemTemplate @JsonCreator constructor(
    @JsonProperty("id") override val id: String,
    @JsonProperty("name") override val name: String,
    @JsonProperty("description") override val description: String = "",
    @JsonProperty("category") val category: String = "misc",
    @JsonProperty("weight") val weight: Double = 0.0,
    @JsonProperty("value") val value: Long = 0,
    @JsonProperty("stats") val stats: Map<String, Int> = emptyMap()
) : Template
