package org.oncraft.stat.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Правила броска. Content-agnostic.
 *
 * Может отличаться между квестами (d20, d10, d100).
 * Значения по умолчанию — типичные для corelib.
 *
 * Семантика:
 *   raw = 1..dieSize
 *   raw <= failMax       → FAIL, total = raw + failPenalty
 *   raw >= critMin       → CRIT, total = raw + critBonus
 *   иначе                → SUCCESS, total = raw + [minBonus..maxBonus]
 */
data class StatRollSpec(
    @JsonProperty("dieSize") val dieSize: Int = 20,
    @JsonProperty("minBonus") val minBonus: Int = 8,
    @JsonProperty("maxBonus") val maxBonus: Int = 18,
    @JsonProperty("critMin") val critMin: Int = 19,
    @JsonProperty("critBonus") val critBonus: Int = 25,
    @JsonProperty("failMax") val failMax: Int = 2,
    @JsonProperty("failPenalty") val failPenalty: Int = -5
)
