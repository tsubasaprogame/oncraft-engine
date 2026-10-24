package org.oncraft.combat.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-20.1: один выстрел в такте.
 *
 * Transient — не сохраняется в save, пересчитывается на хосте.
 * fromX/fromY/toX/toY — для визуала (линия выстрела), не для логики.
 *
 * MVP: hit=true, crit=false, skippedOverkill=false — заглушки на post-MVP.
 *
 * `moduleId` / `slotIndex` — идентичность оружия, которым сделан выстрел.
 * Нужны для `WeaponFiredEvent`: событие публикуется в цикле применения
 * (до урона), где доступа к `ResolvedWeapon` уже нет (COMBAT-ROADMAP §5).
 */
data class Shot @JsonCreator constructor(
    @JsonProperty("shooterId") val shooterId: String,
    @JsonProperty("targetId") val targetId: String,
    @JsonProperty("damage") val damage: Int,
    @JsonProperty("fromX") val fromX: Float,
    @JsonProperty("fromY") val fromY: Float,
    @JsonProperty("toX") val toX: Float,
    @JsonProperty("toY") val toY: Float,
    @JsonProperty("initiative") val initiative: Int = 0,
    @JsonProperty("hit") val hit: Boolean = true,
    @JsonProperty("crit") val crit: Boolean = false,
    @JsonProperty("skippedOverkill") val skippedOverkill: Boolean = false,
    @JsonProperty("moduleId") val moduleId: String = "",
    @JsonProperty("slotIndex") val slotIndex: Int = 0,
    /** Тип урона оружия (решение 2026-10-24). UNKNOWN — сопротивления нет. */
    @JsonProperty("damageType") val damageType: String = "UNKNOWN",
) {
    init {
        require(damage >= 0) { "Shot.damage must be >= 0, got $damage" }
    }
}
