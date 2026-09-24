package org.oncraft.combat.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

/**
 * План одного игрока на текущий такт боя.
 *
 * MVP: один waypoint (движение по прямой).
 * Post-MVP: правая кнопка добавляет флажки траектории, корабль летит по списку.
 *
 * ready = игрок нажал «Готов».
 */
data class CombatPlan @JsonCreator constructor(
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("waypoints") val waypoints: List<Coordinates> = emptyList(),
    @JsonProperty("ready") val ready: Boolean = false
) {
    @get:JsonIgnore
    val hasWaypoints: Boolean get() = waypoints.isNotEmpty()

    @get:JsonIgnore
    val firstWaypoint: Coordinates? get() = waypoints.firstOrNull()

    fun withWaypoint(coords: Coordinates): CombatPlan =
        copy(waypoints = listOf(coords))

    fun withReady(value: Boolean): CombatPlan =
        copy(ready = value)

    fun cleared(): CombatPlan =
        copy(waypoints = emptyList(), ready = false)
}