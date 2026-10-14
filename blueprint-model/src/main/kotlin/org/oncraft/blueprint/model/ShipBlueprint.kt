package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Slot

/**
 * Настройки корабля внутри blueprint.
 *
 * templateId ссылается на ShipTemplate в :template-model.
 * stats — override поверх template.stats.
 *
 * maxSlots — сколько всего слотов показывать в UI.
 * slots — конкретные слоты (тип, позиция). Если slots пуст, но maxSlots > 0,
 *         UI показывает maxSlots пустых слотов без типа.
 * baseMass — базовая масса корпуса (TD-20.1).
 * holdCapacity — объём трюма (отличается от cargoCapacity шаблона).
 * image — asset с fallback-цепочкой (TD-8.1).
 *
 * Все поля с defaults: старые ship-JSON (без slots/maxSlots/image) парсятся
 * без изменений (FAIL_ON_UNKNOWN_PROPERTIES=false уже включён в источнике).
 */
data class ShipBlueprint @JsonCreator constructor(
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("hullId") val hullId: String? = null,
    @JsonProperty("modules") val modules: List<String> = emptyList(),
    @JsonProperty("customName") val customName: String? = null,
    @JsonProperty("stats") val stats: Map<String, Int> = emptyMap(),
    @JsonProperty("maxSlots") val maxSlots: Int = 0,
    @JsonProperty("slots") val slots: List<Slot> = emptyList(),
    @JsonProperty("baseMass") val baseMass: Int = 0,
    @JsonProperty("holdCapacity") val holdCapacity: Int = 0,
    @JsonProperty("image") val image: AssetRef? = null
)
