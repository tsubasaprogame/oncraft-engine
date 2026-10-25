package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

/**
 * Точка/зона гиперпрыжка в системе.
 *
 * ## Где стоит
 *
 * Зона лежит на границе карты системы в направлении целевой системы
 * (см. [JumpZoneGeometry]). Координаты в JSON — **override**: если автор
 * контента расставил их вручную, вычисление их не трогает.
 *
 * ## Почему флаг `coordinatesExplicit`
 *
 * `coordinates` имеет дефолт `(0,0)`, поэтому «не задано» и «задано в ноль»
 * неразличимы. Флаг помечает, пришло ли значение из JSON. Без него
 * вычисленная зона всегда перетирала бы ручную раскладку.
 *
 * @param coordinatesExplicit true — координаты пришли из JSON; false —
 *   посчитаны геометрией по направлению на целевую систему
 */
data class JumpPoint(
    @JsonProperty("id") val id: String,
    @JsonProperty("targetSystemId") val targetSystemId: String,
    /**
     * Координаты зоны.
     *
     * Дефолт `(0,0)` обязателен: контент может не задавать их вовсе — тогда
     * зона вычисляется в [JumpZoneGeometry.zoneCenter]. Без дефолта
     * Jackson падал на `MissingKotlinParameterException`, вся система
     * молча заменялась stub-версией без jump points, и прыжок не работал.
     */
    @JsonProperty("coordinates") val coordinates: Coordinates = Coordinates(0, 0),
    @JsonProperty("radius") val radius: Int = 20,
    @JsonIgnore val coordinatesExplicit: Boolean = true,
) {
    /**
     * Копия с вычисленными координатами зоны.
     *
     * Используется загрузчиком: если в JSON координат нет — подставляется
     * точка на границе в направлении цели, и флаг сбрасывается.
     */
    fun withComputedCoordinates(zone: Coordinates): JumpPoint =
        copy(coordinates = zone, coordinatesExplicit = false)
}
