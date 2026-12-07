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
    /**
     * TD-109c: позиция в очереди залпа, 0 = первым.
     *
     * Заполняется в `resolveFire` после сортировки по `initiative`.
     * Визуал воспроизводит выстрелы по этому индексу, а не все сразу.
     */
    @JsonProperty("volleyIndex") val volleyIndex: Int = 0,
    /**
     * TD-109c: задержка воспроизведения от старта хода, в тиках.
     *
     * Считается как `volleyIndex * (resolutionTicksTotal / shots.size)`,
     * то есть весь залп укладывается ровно в окно разрешения хода.
     * В тиках, а не в миллисекундах: частота симуляции — параметр
     * (`TickConfig.LOGIC_HZ`), и хардкод мс разошёлся бы с ней при смене.
     */
    @JsonProperty("delayTicks") val delayTicks: Int = 0,
    /**
     * TD-108b: эффект, который этот выстрел накладывает при попадании.
     *
     * Строки, а не объект `ApplyEffect`: `:combat-model` не зависит
     * от `:blueprint-model`, а тащить его ради одного поля — лишняя
     * связность. Формат: `"BURN:2:3"` (тип : урон : тики), null — нет эффекта.
     */
    @JsonProperty("applyEffect") val applyEffect: String? = null,
    /**
     * Автоперенаведение при смерти цели (TD-20.4).
     *
     * Default `false`: старое поведение — выстрел пропадает.
     */
    @JsonProperty("autoRetarget") val autoRetarget: Boolean = false,

    /**
     * Дальность оружия — нужна для автоперенаведения.
     *
     * Default `0`: без явного значения перенаведение не находит целей,
     * то есть старое поведение сохраняется.
     */
    @JsonProperty("range") val rangeForRetarget: Int = 0,
    @JsonProperty("knockback") val knockback: Float = 0f,
) {
    init {
        require(damage >= 0) { "Shot.damage must be >= 0, got $damage" }
        require(knockback.isFinite() && knockback >= 0f) {
            "Shot.knockback must be finite and non-negative"
        }
    }
}
