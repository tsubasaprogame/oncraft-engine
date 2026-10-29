package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Параметры оружия. Опциональное поле внутри ModuleBlueprint
 * для модулей типа WEAPON.
 *
 * Все значения — из TD-20 (combat design). Формат утвердится в TD-20.0,
 * здесь — только модель.
 *
 * @param damage базовый урон за выстрел
 * @param range дальность стрельбы в юнитах
 * @param fireRate количество выстрелов за такт боя (1 = одно)
 * @param projectileSpeed скорость снаряда; 0 = мгновенное попадание (MVP)
 * @param initiative порядок выстрела в такте; больше = раньше
 * @param critSystemBias смещение вероятности попадания в модуль (TD-20.4)
 * @param autoRetarget автоперенаведение при смерти цели (per-weapon flag)
 * @param overdriveEffect id эффекта при перекорме энергией (TD-20.3)
 */
data class WeaponSpec @JsonCreator constructor(
    @JsonProperty("damage") val damage: Int,
    @JsonProperty("range") val range: Int,
    @JsonProperty("fireRate") val fireRate: Int = 1,
    @JsonProperty("projectileSpeed") val projectileSpeed: Int = 0,
    @JsonProperty("initiative") val initiative: Int = 0,
    @JsonProperty("critSystemBias") val critSystemBias: Double = 0.0,
    @JsonProperty("autoRetarget") val autoRetarget: Boolean = false,
    @JsonProperty("overdriveEffect") val overdriveEffect: String? = null,
    /**
     * Тип урона (решение 2026-10-24): корпус сопротивляется по-разному.
     * Default UNKNOWN — старые данные читаются без миграции.
     */
    @JsonProperty("damageType") val damageType: DamageType = DamageType.UNKNOWN,
    /**
     * Эффект при попадании (TD-108b): «горит», «кровоточит».
     * null — оружие не накладывает эффектов (большинство оружия).
     */
    @JsonProperty("applyEffect") val applyEffect: ApplyEffect? = null,
    /**
     * Шанс попадания в процентах, `1..100`.
     *
     * Default `100` — оружие всегда попадает: старый контент и все
     * существующие тесты читаются без миграции и без изменения
     * баланса. Промах появляется только там, где автор его задал явно.
     */
    @JsonProperty("accuracy") val accuracy: Int = 100,
) {
    init {
        require(damage >= 0) { "WeaponSpec damage must be >= 0, got $damage" }
        require(range >= 0) { "WeaponSpec range must be >= 0, got $range" }
        require(fireRate >= 1) { "WeaponSpec fireRate must be >= 1, got $fireRate" }
        require(accuracy in 1..100) { "WeaponSpec accuracy must be in 1..100, got $accuracy" }
        require(projectileSpeed >= 0) { "WeaponSpec projectileSpeed must be >= 0, got $projectileSpeed" }
        require(critSystemBias in 0.0..1.0) { "WeaponSpec critSystemBias must be in [0.0, 1.0], got $critSystemBias" }
    }
}
