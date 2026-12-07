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
    @JsonProperty("ready") val ready: Boolean = false,
    @JsonProperty("target") val target: String? = null,
    @JsonProperty("weaponTargets") val weaponTargets: Map<Int, String> = emptyMap(),
    @JsonProperty("waypointObjectId") val waypointObjectId: String? = null
) {
    @get:JsonIgnore
    val hasWaypoints: Boolean get() = waypoints.isNotEmpty()

    @get:JsonIgnore
    val firstWaypoint: Coordinates? get() = waypoints.firstOrNull()

    fun withWaypoint(coords: Coordinates): CombatPlan =
        copy(waypoints = listOf(coords), waypointObjectId = null)

    /** c.2.7: waypoint на движущийся объект (планета/луна/станция) — с упреждением. */
    fun withWaypointObject(objectId: String, coords: Coordinates): CombatPlan =
        copy(waypoints = listOf(coords), waypointObjectId = objectId)

    fun withReady(value: Boolean): CombatPlan =
        copy(ready = value)

    /** TD-20.1 MVP: один target на корабль. */
    fun withTarget(shipId: String?): CombatPlan =
        copy(target = shipId)

    /** TD-20.1 post-MVP: per-weapon target. Заглушка — пока не используется. */
    fun withWeaponTarget(slotIndex: Int, shipId: String?): CombatPlan =
        copy(weaponTargets = if (shipId == null) weaponTargets - slotIndex
                             else weaponTargets + (slotIndex to shipId))

    /**
     * Очистка плана после такта.
     * TD-20.1: target и weaponTargets сохраняются — цель держится между ходами,
     * пока жива (сбрасывается вручную или при смерти). Waypoints и ready чистятся.
     */
    fun cleared(): CombatPlan =
        copy(
            waypoints = emptyList(),
            ready = false
            // c.2.7: waypointObjectId и target сохраняются между ходами.
        )
}