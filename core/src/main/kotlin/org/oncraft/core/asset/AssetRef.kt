package org.oncraft.core.asset

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Ссылка на asset с fallback-цепочкой: custom -> standard -> default[type].
 * Универсальный тип: используется в space-model (Planet/Moon/StarSystem),
 * blueprint-model (ShipBlueprint/ModuleBlueprint) и других слоях.
 *
 * Резолвится через AssetRegistry (:blueprint-engine).
 */
data class AssetRef @JsonCreator constructor(
    @JsonProperty("custom") val custom: String? = null,
    @JsonProperty("standard") val standard: String? = null
) {
    @get:JsonIgnore
    val hasCustom: Boolean get() = !custom.isNullOrBlank()

    @get:JsonIgnore
    val hasStandard: Boolean get() = !standard.isNullOrBlank()
}
