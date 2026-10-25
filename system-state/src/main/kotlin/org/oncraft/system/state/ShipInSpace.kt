package org.oncraft.system.state

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance

/**
 * Корабль в пространстве системы.
 * Ссылается на ShipInstance (hp, shield, fuel) + добавляет позицию и движение.
 */
data class ShipInSpace(
    @JsonProperty("shipId") val shipId: String,
    @JsonProperty("ship") val ship: ShipInstance,
    @JsonProperty("coordinates") val coordinates: Coordinates,
    @JsonProperty("velocity") val velocity: Velocity = Velocity.ZERO,
    @JsonProperty("heading") val heading: Double = 0.0,
    @JsonProperty("controller") val controller: ControllerType = ControllerType.PLAYER_MANUAL,
    @JsonProperty("faction") val faction: String? = null,
    @JsonProperty("blueprintId") val blueprintId: String? = null,
    @JsonProperty("targetCoordinates") val targetCoordinates: Coordinates? = null,
    @JsonProperty("targetShipId") val targetShipId: String? = null,
    @JsonProperty("targetObjectId") val targetObjectId: String? = null,
    @JsonProperty("fractionalAccum") val fractionalAccum: Velocity = Velocity.ZERO,
    @JsonProperty("targetFloatX") val targetFloatX: Float? = null,
    @JsonProperty("targetFloatY") val targetFloatY: Float? = null,
    @JsonProperty("pullingTowards") val pullingTowards: String? = null,
    /**
     * Длительные эффекты урона (TD-108b).
     *
     * Живут на корабле в пространстве, а не на `ShipInstance`: привязаны
     * к ходам текущего боя. Пустой список = эффектов нет.
     * Порядок стабилен (список, не Map) — детерминизм применения.
     */
    @JsonProperty("effects") val effects: List<DamageOverTime> = emptyList()
) {
    /**
     * Float-позиция корабля: coordinates + fractionalAccum.
     * Точная sub-pixel позиция между тиками.
     */
    @get:JsonIgnore
    val positionFloat: Pair<Float, Float>
        get() = Pair(
            (coordinates.x + fractionalAccum.vx).toFloat(),
            (coordinates.y + fractionalAccum.vy).toFloat()
        )

    @get:JsonIgnore
    val isMoving: Boolean get() = !velocity.isStationary()

    @get:JsonIgnore
    val speed: Double get() = velocity.magnitude

    @get:JsonIgnore
    val isAlive: Boolean get() = ship.isAlive

    fun withPosition(newCoords: Coordinates): ShipInSpace =
        copy(coordinates = newCoords)

    fun withVelocity(newVelocity: Velocity): ShipInSpace =
        copy(velocity = newVelocity)

    fun withHeading(newHeading: Double): ShipInSpace =
        copy(heading = newHeading)

    fun withTarget(coords: Coordinates?): ShipInSpace =
        copy(
            targetCoordinates = coords,
            targetObjectId = null,
            targetFloatX = coords?.x?.toFloat(),
            targetFloatY = coords?.y?.toFloat()
        )

    fun withTargetObject(coords: Coordinates?, objectId: String?): ShipInSpace =
        copy(targetCoordinates = coords, targetObjectId = objectId)

    fun withShip(newShip: ShipInstance): ShipInSpace =
        copy(ship = newShip)

    /** Заменить список эффектов (уже отсортированный вызывающей стороной). */
    fun withEffects(newEffects: List<DamageOverTime>): ShipInSpace =
        copy(effects = newEffects)
}
