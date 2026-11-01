package org.oncraft.entity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-22-hull-slots: описание слота в hull-сетке.
 *
 * Отличается от [Slot] тем, что это ТОЛЬКО определение (шаблон),
 * без состояния (moduleId, locked). Hull предоставляет список SlotDef,
 * ShipInstance генерирует из них реальные Slot.
 *
 * @param type тип слота (WEAPON, SHIELD, ENGINE, REACTOR, ...)
 * @param index позиция для стабильного обращения (совпадает с порядком в providesSlots)
 * @param x координата в hex-сетке (axial)
 * @param y координата в hex-сетке (axial)
 */
data class SlotDef @JsonCreator constructor(
    @JsonProperty("type") val type: SlotType,
    @JsonProperty("index") val index: Int,
    @JsonProperty("x") val x: Int = 0,
    @JsonProperty("y") val y: Int = 0,
)
