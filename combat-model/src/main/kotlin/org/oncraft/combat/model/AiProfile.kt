package org.oncraft.combat.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * AI-профиль живого противника для тактического боя.
 *
 * Определяет стратегию ИИ: выбор целей, агрессивность, поведение
 * при низком HP, реакцию на угрозы.
 *
 * Data-driven: добавление нового профиля = новый JSON, ноль кода.
 */
data class AiProfile @JsonCreator constructor(
    /** Уникальный ID профиля. */
    @JsonProperty("id") val id: String,
    /** Отображаемое имя. */
    @JsonProperty("name") val name: String,
    /** Описание профиля. */
    @JsonProperty("description") val description: String = "",
    /** Уровень агрессивности (0 = пассивный, 1 = максимальная агрессия). */
    @JsonProperty("aggression") val aggression: Double = 0.5,
    /** Стратегия выбора целей. */
    @JsonProperty("targetStrategy") val targetStrategy: TargetStrategy = TargetStrategy.WEAKEST,
    /** Поведение при низком HP (0%–30% hull). */
    @JsonProperty("lowHpBehavior") val lowHpBehavior: LowHpBehavior = LowHpBehavior.HOLD_POSITION,
    /** Вес уклонения от угроз (0 = не уклоняется, 1 = макс. уклонение). */
    @JsonProperty("evasionWeight") val evasionWeight: Double = 0.3,
    /** Вес концентрации огня (0 = по одной цели, 1 = фокус на одной). */
    @JsonProperty("focusFireWeight") val focusFireWeight: Double = 0.5,
    /** Вес дистанции (0 = подойти ближе, 1 = держать дистанцию). */
    @JsonProperty("distanceWeight") val distanceWeight: Double = 0.5,
    /** Минимальное HP для отступления (0.0–1.0). */
    @JsonProperty("retreatHpThreshold") val retreatHpThreshold: Double = 0.15,
    /** Имена модулей, которые ИИ приоритетно бьёт. */
    @JsonProperty("priorityModules") val priorityModules: List<String> = emptyList(),
    /** Имена модулей, которые ИИ приоритетно защищает. */
    @JsonProperty("protectModules") val protectModules: List<String> = emptyList()
) {
    init {
        require(id.isNotBlank()) { "AiProfile.id must not be blank" }
        require(name.isNotBlank()) { "AiProfile.name must not be blank" }
        require(aggression in 0.0..1.0) {
            "AiProfile.aggression must be in [0.0, 1.0], got $aggression"
        }
        require(evasionWeight in 0.0..1.0) {
            "AiProfile.evasionWeight must be in [0.0, 1.0], got $evasionWeight"
        }
        require(focusFireWeight in 0.0..1.0) {
            "AiProfile.focusFireWeight must be in [0.0, 1.0], got $focusFireWeight"
        }
        require(distanceWeight in 0.0..1.0) {
            "AiProfile.distanceWeight must be in [0.0, 1.0], got $distanceWeight"
        }
        require(retreatHpThreshold in 0.0..1.0) {
            "AiProfile.retreatHpThreshold must be in [0.0, 1.0], got $retreatHpThreshold"
        }
        require(retreatHpThreshold < 0.5) {
            "AiProfile.retreatHpThreshold must be < 0.5, got $retreatHpThreshold"
        }
    }

    @get:JsonIgnore
    val isAggressive: Boolean get() = aggression > 0.7

    @get:JsonIgnore
    val isPassive: Boolean get() = aggression < 0.3

    @get:JsonIgnore
    val isBalanced: Boolean get() = !isAggressive && !isPassive

    /**
     * Скопировать профиль с обновлённой агрессивностью.
     */
    fun withAggression(value: Double): AiProfile =
        copy(aggression = value)

    /**
     * Скопировать профиль с обновлённой стратегией выбора целей.
     */
    fun withTargetStrategy(value: TargetStrategy): AiProfile =
        copy(targetStrategy = value)

    /**
     * Скопировать профиль с обновлённым поведением при низком HP.
     */
    fun withLowHpBehavior(value: LowHpBehavior): AiProfile =
        copy(lowHpBehavior = value)

    /**
     * Скопировать профиль с обновлённым весом уклонения.
     */
    fun withEvasionWeight(value: Double): AiProfile =
        copy(evasionWeight = value)

    /**
     * Скопировать профиль с обновлённым весом фокус-огня.
     */
    fun withFocusFireWeight(value: Double): AiProfile =
        copy(focusFireWeight = value)

    /**
     * Скопировать профиль с обновлённым весом дистанции.
     */
    fun withDistanceWeight(value: Double): AiProfile =
        copy(distanceWeight = value)

    /**
     * Скопировать профиль с обновлённым порогом отступления.
     */
    fun withRetreatHpThreshold(value: Double): AiProfile =
        copy(retreatHpThreshold = value)

    /**
     * Скопировать профиль с добавленным приоритетным модулем.
     */
    fun withPriorityModule(module: String): AiProfile =
        copy(priorityModules = priorityModules + module)

    /**
     * Скопировать профиль с добавленным защищаемым модулем.
     */
    fun withProtectModule(module: String): AiProfile =
        copy(protectModules = protectModules + module)
}

/**
 * Стратегия выбора целей ИИ.
 */
sealed interface TargetStrategy {
    /** Бить самую слабую цель (минимальный HP). */
    data object WEAKEST : TargetStrategy

    /** Бить ближайшую цель. */
    data object CLOSEST : TargetStrategy

    /** Бить самую далёкую цель. */
    data object FARTHEST : TargetStrategy

    /** Бить цель с наибольшим HP (танк). */
    data object STRONGEST : TargetStrategy

    /** Бить случайную цель. */
    data object RANDOM : TargetStrategy

    /** Бить цель, наносящую больше всего урона. */
    data object HIGHEST_DPS : TargetStrategy
}

/**
 * Поведение ИИ при низком HP (≤30% hull).
 */
sealed interface LowHpBehavior {
    /** Стоять и драться до конца. */
    data object HOLD_POSITION : LowHpBehavior

    /** Пытаться отступить. */
    data object RETREAT : LowHpBehavior

    /** Пытаться скрыться (если есть модуль stealth). */
    data object SURRENDER : LowHpBehavior
}
