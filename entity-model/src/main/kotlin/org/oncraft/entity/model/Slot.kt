package org.oncraft.entity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Универсальный слот. Используется в корабле, инвентаре, станции, планете.
 *
 * В blueprint слот идёт с moduleId = null (пустой).
 * В save слот идёт с moduleId != null (заполнен).
 * Один тип — минимум маппинга при serialize/deserialize.
 *
 * @param type тип слота (WEAPON, SHIELD, ENGINE, REACTOR, CARGO, SPECIAL)
 * @param index позиция в сетке слотов
 * @param x координата для UI
 * @param y координата для UI
 * @param locked true = слот заблокирован (открывается на станции за кредиты)
 * @param unlockCost цена разблокировки, null если locked = false
 * @param moduleId id установленного модуля, null если слот пуст
 * @param enabled включён ли модуль. Выключенный модуль не тратит энергию,
 *   но и не работает (оружие не стреляет, щит не держит).
 * @param energyAllocation выделенная энергия в процентах от нормы:
 *   - `0` — модуль обесточен;
 *   - `100` — норма (значение по умолчанию);
 *   - `<100` — недокорм: эффективность падает, износа нет;
 *   - `>100` — форсаж: мощнее, но изнашивается быстрее.
 *   Сумма по всем включённым модулям не может превысить `energyCapacity` реактора.
 */
data class Slot @JsonCreator constructor(
    @JsonProperty("type") val type: SlotType,
    @JsonProperty("index") val index: Int,
    @JsonProperty("x") val x: Int = 0,
    @JsonProperty("y") val y: Int = 0,
    // TD-52: множитель размера гекса (0.7..2.0). 1.0 — стандартный.
    @JsonProperty("size") val size: Float = 1.0f,
    @JsonProperty("locked") val locked: Boolean = false,
    @JsonProperty("unlockCost") val unlockCost: Long? = null,
    // Legacy: templateId напрямую (старые сейвы, стартовый корабль).
    @JsonProperty("moduleId") val moduleId: String? = null,
    // TD-52 Ф2c: ссылка на ItemInstance.id в inventory.
    // Item остаётся в inventory, слот только указывает.
    @JsonProperty("moduleInstanceId") val moduleInstanceId: String? = null,
    // Решение 2026-10-21: управление энергией модуля.
    @JsonProperty("enabled") val enabled: Boolean = true,
    @JsonProperty("energyAllocation") val energyAllocation: Int = DEFAULT_ALLOCATION
) {
    @get:JsonIgnore
    val isEmpty: Boolean
        get() = moduleId.isNullOrBlank() && moduleInstanceId.isNullOrBlank()
    @get:JsonIgnore val isUsable: Boolean get() = !locked

    /** Модуль стоит и включён и ему выделена хоть какая-то энергия. */
    @get:JsonIgnore
    val isOperating: Boolean
        get() = !isEmpty && enabled && energyAllocation > 0

    /** Недокорм: включён, но энергии меньше нормы — работает слабее. */
    @get:JsonIgnore
    val isUnderpowered: Boolean
        get() = isOperating && energyAllocation < DEFAULT_ALLOCATION

    /** Форсаж: энергии больше нормы — мощнее, но изнашивается быстрее. */
    @get:JsonIgnore
    val isOverdriven: Boolean
        get() = enabled && energyAllocation > DEFAULT_ALLOCATION

    /** Множитель эффективности: 1.0 — норма, 0.5 — половинная мощность. */
    @get:JsonIgnore
    val efficiency: Float
        get() = energyAllocation.coerceIn(0, MAX_ALLOCATION) / DEFAULT_ALLOCATION.toFloat()

    /** Включить или выключить модуль. Выключенный не тратит энергию. */
    fun withEnabled(value: Boolean): Slot = copy(enabled = value)

    /**
     * Изменить выделенную энергию.
     *
     * Значение зажимается в `[0, MAX_ALLOCATION]`: нижняя граница — обесточен,
     * верхняя — двойной форсаж. Проверка бюджета реактора — в `LoadoutRules`.
     */
    fun withAllocation(percent: Int): Slot =
        copy(energyAllocation = percent.coerceIn(0, MAX_ALLOCATION))

    /** Legacy install by templateId (без inventory). */
    fun withModule(moduleId: String): Slot {
        require(moduleId.isNotBlank()) { "moduleId must not be blank" }
        require(!locked) { "Cannot install module into locked slot" }
        return copy(moduleId = moduleId, moduleInstanceId = null)
    }

    /** Install by inventory reference, retaining the template cache for stats and UI. */
    fun withModuleInstance(instanceId: String, templateId: String? = null): Slot {
        require(instanceId.isNotBlank()) { "instanceId must not be blank" }
        require(!locked) { "Cannot install module into locked slot" }
        return copy(moduleInstanceId = instanceId, moduleId = templateId ?: moduleId)
    }

    /** Полная очистка (uninstall). Item уже в inventory. */
    fun cleared(): Slot = copy(
        moduleId = null,
        moduleInstanceId = null,
        enabled = true,
        energyAllocation = DEFAULT_ALLOCATION,
    )

    companion object {
        /** Норма энергии (100%). */
        const val DEFAULT_ALLOCATION: Int = 100

        /** Верхняя граница форсажа (200%). */
        const val MAX_ALLOCATION: Int = 200

        /** Шаг изменения энергии: 10%.
         *
         * Энергия хранится в процентах, но бюджет считается с дробной частью:
         * снятие 10% с модуля cost 1 даёт расход 0.9, а не 0.9 → 8.9.
         * Дробность даёт `LoadoutRules.demandOf` через масштаб ×10.
         */
        const val ALLOCATION_STEP: Int = 10

        /** Масштаб бюджета: спрос считается в десятых долях энергии. */
        const val ENERGY_SCALE: Int = 10
    }
}
