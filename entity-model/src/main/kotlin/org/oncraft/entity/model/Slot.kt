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
    @JsonProperty("moduleInstanceId") val moduleInstanceId: String? = null
) {
    @get:JsonIgnore
    val isEmpty: Boolean
        get() = moduleId.isNullOrBlank() && moduleInstanceId.isNullOrBlank()
    @get:JsonIgnore val isUsable: Boolean get() = !locked

    /** Legacy install by templateId (без inventory). */
    fun withModule(moduleId: String): Slot {
        require(moduleId.isNotBlank()) { "moduleId must not be blank" }
        require(!locked) { "Cannot install module into locked slot" }
        return copy(moduleId = moduleId, moduleInstanceId = null)
    }

    /** TD-52 Ф2c: install by inventory reference. */
    fun withModuleInstance(instanceId: String): Slot {
        require(instanceId.isNotBlank()) { "instanceId must not be blank" }
        require(!locked) { "Cannot install module into locked slot" }
        return copy(moduleInstanceId = instanceId, moduleId = null)
    }

    /** Полная очистка (uninstall). Item уже в inventory. */
    fun cleared(): Slot = copy(moduleId = null, moduleInstanceId = null)
}
