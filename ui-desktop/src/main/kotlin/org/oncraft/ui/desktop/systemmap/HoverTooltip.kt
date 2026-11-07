package org.oncraft.ui.desktop.systemmap

import androidx.compose.ui.geometry.Offset
import org.oncraft.session.api.FlightSession
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.hit.CelestialScreenInfo
import org.oncraft.space.model.hit.resolveCelestialHit
import org.oncraft.ui.desktop.render.CameraState

/**
 * TD-74 Шов 2: hover-тултипы. Вынесено из SystemMapView.
 *
 * TD-65 §2.5: объект под курсором. Возвращает пару (id, текст) — id нужен
 * как ключ задержки, текст строится отдельно.
 * Приоритет: корабли > celestial (корабли меньше, точнее попасть).
 */
internal fun resolveHoverTarget(
    session: FlightSession,
    screenPos: Offset,
    celestials: List<CelestialScreenInfo>,
    cameraState: CameraState,
    widthPx: Float,
    heightPx: Float,
    systemMap: StarSystem,
    playerInterp: Pair<Float, Float>?,
    tick: Long,
): Pair<String, String>? {
    // 1. Корабли — hit-test в экранных координатах (как в Main.kt, радиус 25f).
    val playerShipId = session.playerShip()?.shipId
    var bestShip: Pair<String, org.oncraft.system.state.ShipInSpace>? = null
    var bestDist = Float.MAX_VALUE
    for (s in session.state.ships.values) {
        if (s.shipId == playerShipId) continue
        val sp = cameraState.worldToScreenFloat(
            s.positionFloat.first, s.positionFloat.second,
            widthPx, heightPx, systemMap.width, systemMap.height, playerInterp
        )
        val d = (sp - screenPos).getDistance()
        if (d <= 25f && d < bestDist) {
            bestDist = d
            bestShip = s.shipId to s
        }
    }
    bestShip?.let { (id, sh) ->
        return id to buildShipTooltip(id, sh, session)
    }

    // 2. Celestial — уже готовый screen-space hit-test.
    val cel = resolveCelestialHit(
        screenPos.x, screenPos.y, celestials
    ) ?: return null
    return when (cel) {
        is org.oncraft.space.model.hit.CelestialHit.Planet -> {
            val p = systemMap.findPlanet(cel.id) ?: return null
            cel.id to buildString {
                append("${p.name}\n")
                append("Type: ${p.type}\n")
                append("Population: ${p.population}")
            }
        }
        is org.oncraft.space.model.hit.CelestialHit.Moon -> {
            val parent = systemMap.findPlanet(cel.parentPlanetId)
            val m = parent?.moons?.find { it.id == cel.id } ?: return null
            cel.id to "${m.name}\nParent: ${parent.name}"
        }
        is org.oncraft.space.model.hit.CelestialHit.Station -> {
            // TD-67: у StationLocation нет name — показываем id.
            cel.id to "${cel.id}\nType: Station"
        }
    }
}

/** TD-65 §2.5: текст тултипа для корабля (NPC или враг). */
internal fun buildShipTooltip(
    id: String,
    sh: org.oncraft.system.state.ShipInSpace,
    session: FlightSession,
): String {
    val ship = sh.ship
    val playerShip = session.playerShip()
    val dist = if (playerShip != null) {
        val dx = (sh.positionFloat.first - playerShip.positionFloat.first).toDouble()
        val dy = (sh.positionFloat.second - playerShip.positionFloat.second).toDouble()
        kotlin.math.sqrt(dx * dx + dy * dy).toInt()
    } else 0
    return buildShipTooltipText(ship, sh.faction, dist)
}

internal fun buildShipTooltipText(
    ship: ShipInstance,
    faction: String?,
    dist: Int,
): String = buildString {
    append("${ship.name}\n")
    append("Hull: ${ship.hullHp}/${ship.maxHullHp}\n")
    append("Shield: ${ship.stats["shieldReduction"] ?: 0}%\n")
    append("Dist: $dist\n")
    append("Faction: $faction")
}
