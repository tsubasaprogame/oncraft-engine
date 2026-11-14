package org.oncraft.render.bridge

import org.oncraft.entity.model.Coordinates
import org.oncraft.session.api.FlightSession

/**
 * Opt-in manual-render convenience; normal starts and saved games are unaffected.
 *
 * Телепорт ставит корабль в центр планеты (в 2D это ленд-зона), но в 3D
 * центр сферы — это внутренность планеты: корабль оказывался за текстурой
 * и не был виден. Сдвигаем его на радиус видимой сферы плюс зазор, сохраняя
 * ту же карту и возможность запросить посадку автопилотом.
 */
internal fun startNearLandingTarget(session: FlightSession, targetId: String?) {
    if (targetId == null) return
    session.teleportPlayerTo(targetId).getOrThrow()
    val ship = session.playerShip() ?: return
    val radius = targetRadius(session, targetId) ?: return
    val offset = radius + SURFACE_CLEARANCE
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

/** Зазор над видимой сферой, в единицах карты. */
private const val SURFACE_CLEARANCE = 8
