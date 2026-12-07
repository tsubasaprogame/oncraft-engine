package org.oncraft.render.bridge

import org.oncraft.entity.model.Coordinates
import org.oncraft.session.api.FlightSession

/**
 * Opt-in manual-render convenience; normal starts and saved games are unaffected.
 *
 * [clearance] = 0 сохраняет эталонное поведение: телепорт в центр планеты,
 * то есть внутрь landing zone; на этом построен live-тест посадки.
 * Положительный clearance сдвигает корабль на радиус видимой сферы плюс
 * зазор — так 3D-клиент показывает корабль перед планетой, а не внутри неё.
 * Посадка из такой точки остаётся доступной через автопилот.
 */
internal fun startNearLandingTarget(
    session: FlightSession,
    targetId: String?,
    clearance: Int = 0,
) {
    if (targetId == null) return
    session.teleportPlayerTo(targetId).getOrThrow()
    if (clearance <= 0) return
    val ship = session.playerShip() ?: return
    val radius = targetRadius(session, targetId) ?: return
    val offset = radius + clearance
    session.replaceState(
        session.state.withShip(
            ship.copy(
                coordinates = Coordinates(ship.coordinates.x, ship.coordinates.y - offset),
                targetCoordinates = null,
                targetObjectId = null,
            ),
        ),
    )
}

private fun targetRadius(session: FlightSession, targetId: String): Int? =
    session.map.findPlanet(targetId)?.radius
        ?: session.map.planets.firstNotNullOfOrNull { planet ->
            planet.findMoon(targetId)?.radius
        }
