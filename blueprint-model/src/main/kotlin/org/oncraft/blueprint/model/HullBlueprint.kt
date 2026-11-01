package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.core.asset.AssetRef
import org.oncraft.entity.model.SlotDef

/**
 * TD-22-hull-slots: blueprint корпуса корабля.
 *
 * Hull — носитель слотов (SR2-модель) и **единственный источник истины**
 * для базовых статов корабля. Определяет:
 *  - какие слоты есть у корабля (providesSlots) — гексы вокруг корпуса;
 *  - базовый HP корпуса (baseHullHp);
 *  - базовый щит (baseShieldHp) — переехал сюда из `ShipTemplate`;
 *  - базовую и максимальную массу (baseMass / maxMass);
 *  - разрешён ли перегруз (allowOverload);
 *  - визуал (image).
 *
 * Hull — не модуль: не ставится в слот, места не занимает.
 * `ShipInstance.hullId` ссылается напрямую и может быть `null`.
 *
 * **Без корпуса** корабль существует, но не летает: статы нулевые, слотов нет
 * (см. `ShipStatsCalculator`, ветка no-hull). Это нужно для маяка погибшего
 * игрока и для NPC, живущих вне корабля.
 */
data class HullBlueprint @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("tier") val tier: Int = 1,
    @JsonProperty("baseHullHp") val baseHullHp: Int = 100,
    @JsonProperty("baseShieldHp") val baseShieldHp: Int = 0,
    /**
     * Плоская броня корпуса — редукция урона **числом** (решение 2026-10-24).
     * Действует после процентного щита: 100 урона, щит 10%, броня 2 → 88.
     */
    @JsonProperty("baseArmor") val baseArmor: Int = 0,
    /**
     * Процент сопротивления урону по типам (решение 2026-10-24, модель КР2).
     *
     * Действует **до** брони и модулей, после щита:
     * 100 урона, щит 10% → 90, корпус держит 20% от кинетики → 72,
     * броня −2 → 70, в корпус 70.
     *
     * Ключ — имя `DamageType`; отсутствующий тип = 0% сопротивления.
     */
    @JsonProperty("damageResistance") val damageResistance: Map<String, Int> = emptyMap(),
    @JsonProperty("baseMass") val baseMass: Int = 40,
    @JsonProperty("maxMass") val maxMass: Int = 100,
    @JsonProperty("allowOverload") val allowOverload: Boolean = false,
    @JsonProperty("basePrice") val basePrice: Int = 0,
    @JsonProperty("providesSlots") val providesSlots: List<SlotDef> = emptyList(),
    @JsonProperty("image") val image: AssetRef? = null,
)
