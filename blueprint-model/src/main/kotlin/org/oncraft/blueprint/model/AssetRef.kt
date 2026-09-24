package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Ссылка на ассет (спрайт, звук, шейдер).
 *
 * Fallback chain: custom -> standard -> default[type] -> crash.
 * Резолв выполняется через AssetRegistry (:blueprint-engine).
 *
 * Blank-строки трактуются как null (см. hasCustom / hasStandard).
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