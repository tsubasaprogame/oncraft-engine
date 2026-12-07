package org.oncraft.space.model

/**
 * c.2.7: резолв позиции движущегося объекта по id.
 * Используется и в SystemSession (свободный полёт), и в CombatEngine (бой).
 */
fun StarSystem.resolveObjectFloat(objectId: String, tick: Long): Pair<Float, Float>? {
    findPlanet(objectId)?.let { return it.positionAtFloat(tick) }
    planets.forEach { p ->
        p.findMoon(objectId)?.let { return p.positionOfMoonFloat(it, tick) }
    }
    findStation(objectId)?.let { return it.positionAtFloat(tick) }
    jumpPoints.find { it.targetSystemId == objectId || it.id == objectId }
        ?.let { return Pair(it.coordinates.x.toFloat(), it.coordinates.y.toFloat()) }
    return null
}

/**
 * c.2.7: упреждение траектории. Итеративно: если цель движется, к моменту
 * прибытия она будет в другой точке. dist / speed = время (тики).
 */
fun StarSystem.leadPositionFloat(
    shipF: Pair<Float, Float>,
    shipSpeed: Double,
    targetId: String,
    tick: Long
): Pair<Float, Float>? {
    var targetPos = resolveObjectFloat(targetId, tick) ?: return null
    val speed = shipSpeed.coerceAtLeast(0.5)
    repeat(4) {
        val dx = (targetPos.first - shipF.first).toDouble()
        val dy = (targetPos.second - shipF.second).toDouble()
        val dist = kotlin.math.sqrt(dx * dx + dy * dy)
        val ticksToHit = (dist / speed).toLong()
        val next = resolveObjectFloat(targetId, tick + ticksToHit) ?: return targetPos
        targetPos = next
    }
    return targetPos
}
