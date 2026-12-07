package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.SlotType
import org.oncraft.stat.model.StatModifier

/**
 * Модуль корабля: оружие, щит, двигатель, реактор, карго, специальный.
 *
 * Тип модуля (type) должен совпадать с SlotType слота, куда модуль ставится.
 * Установка модуля в слот — в ShipLoadout (TD-8.4).
 *
 * tier — уровень технологии (1 = базовый).
 * hp — здоровье модуля (TD-20.4, повреждения в бою).
 * energyCost — потребление энергии (TD-20.3, per-weapon).
 * stats — параметры, зависящие от типа модуля. Формат утвердится в TD-19.
 * modifiers — те же параметры, но с явным типом модификатора (ADD/PERCENT/OVERRIDE).
 *   INVENTORY-ROADMAP шаг 1: `stats` читается как ADD (обратная совместимость с 33 JSON),
 *   `modifiers` добавляются поверх и могут нести PERCENT/OVERRIDE.
 * image — asset с fallback-цепочкой (TD-8.1).
 */
data class ModuleBlueprint @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("type") val type: SlotType,
    @JsonProperty("tier") val tier: Int = 1,
    @JsonProperty("hp") val hp: Int = 10,
    @JsonProperty("energyCost") val energyCost: Int = 0,
    @JsonProperty("stats") val stats: Map<String, Int> = emptyMap(),
    @JsonProperty("image") val image: AssetRef? = null,
    @JsonProperty("mass") val mass: Int = 0,
    @JsonProperty("basePrice") val basePrice: Long = 0L,
    @JsonProperty("weaponSpec") val weaponSpec: WeaponSpec? = null,
    @JsonProperty("modifiers") val modifiers: List<StatModifier> = emptyList(),
    /**
     * Скорость износа при форсаже (решение 2026-10-21).
     *
     * Износ идёт только когда `energyAllocation > 100`.
     * `wearRate` — сколько прочности теряется за такт при двойном форсаже (200%);
     * при 150% — вдвое меньше. `0` — модуль не изнашивается.
     */
    @JsonProperty("wearRate") val wearRate: Int = DEFAULT_WEAR_RATE
) {
    /** Максимальная прочность: `hp` модуля — это его потолок. */
    @get:JsonIgnore
    val maxDurability: Int get() = hp
    init {
        require(id.isNotBlank()) { "ModuleBlueprint id must not be blank" }
        require(tier >= 1) { "ModuleBlueprint tier must be >= 1, got $tier" }
        require(hp >= 0) { "ModuleBlueprint hp must be >= 0, got $hp" }
        require(energyCost >= 0) { "ModuleBlueprint energyCost must be >= 0, got $energyCost" }
        require(type != SlotType.WEAPON || weaponSpec != null) {
            "WEAPON module '${id}' must have weaponSpec"
        }
        require(type == SlotType.WEAPON || weaponSpec == null) {
            "Non-WEAPON module '${id}' must not have weaponSpec"
        }
        require(wearRate >= 0) { "ModuleBlueprint wearRate must be >= 0, got $wearRate" }
    }

    @get:JsonIgnore
    val isWeapon: Boolean get() = type == SlotType.WEAPON

    @get:JsonIgnore
    val isShield: Boolean get() = type == SlotType.SHIELD

    companion object {
        /**
         * Износ по умолчанию: 1 единица прочности за такт при двойном форсаже.
         * Модуль с `hp = 20` проживёт 20 тактов на 200% — заметно, но не мгновенно.
         */
        const val DEFAULT_WEAR_RATE: Int = 1
    }
}
