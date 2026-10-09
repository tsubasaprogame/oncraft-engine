package org.oncraft.ui.desktop.systemmap

import androidx.compose.ui.geometry.Offset
import org.oncraft.entity.model.Coordinates
import org.oncraft.session.api.FlightSession
import org.oncraft.space.model.hit.CelestialHit
import org.oncraft.space.model.hit.CelestialScreenInfo
import org.oncraft.space.model.hit.resolveCelestialHit
import org.oncraft.ui.desktop.render.CameraState

/**
 * TD-74 Шов 2: построение пунктов RMB-меню. Вынесено из SystemMapView.
 *
 * TD-65 §2: контекстные действия радиального RMB-меню.
 * Возвращает список пар (подпись, действие). Максимум 6 секторов — как требует спека.
 *
 * Реализованы наборы, не требующие проброса новых колбэков:
 * пустое / планета / луна / корабль. «Сесть» доступно через onLandRequest.
 */
internal fun buildRmbMenuItems(
    session: FlightSession,
    cameraState: CameraState,
    celestials: List<CelestialScreenInfo>,
    screenPos: Offset,
    widthPx: Float,
    heightPx: Float,
    playerInterp: Pair<Float, Float>?,
    onLandRequest: (String) -> Unit,
): List<Pair<String, () -> Unit>> {
    val systemMap = session.map

    // Объект под курсором: корабли приоритетнее celestial.
    val playerShipId = session.playerShip()?.shipId
    var hoveredShip: org.oncraft.system.state.ShipInSpace? = null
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
            hoveredShip = s
        }
    }

    hoveredShip?.let { sh ->
        val shipId = sh.shipId
        val items = mutableListOf<Pair<String, () -> Unit>>()
        // «Приблизиться» — waypoint к текущей позиции цели.
        items += "Приблизиться" to {
            val p = sh.positionFloat
            session.combatSetWaypoint(
                Coordinates(p.first.toInt(), p.second.toInt())
            )
        }
        // TD-72: только выбор цели. Бой начинается отдельно, не отсюда.
        items += "Атаковать" to {
            session.combatSetTarget(shipId)
        }
        // TD-65: «Следовать» убрано — setAutopilotTargetById пишет в targetObjectId,
        // а то же поле использует бой для наведения (конфликт).
        // «Отмена target»
        items += "Отмена target" to {
            session.combatSetTarget(null)
        }
        return items.take(6)
    }

    val cel = resolveCelestialHit(screenPos.x, screenPos.y, celestials)
    when (cel) {
        is CelestialHit.Planet -> {
            val p = systemMap.findPlanet(cel.id)
            if (p != null) {
                val items = mutableListOf<Pair<String, () -> Unit>>()
                items += "Лететь" to {
                    session.combatSetWaypointObject(cel.id, p.positionAt(session.state.tick))
                }
                // TD-65: «Следовать» убрано (см. выше).
                items += "Сесть" to {
                    onLandRequest(cel.id)
                }
                items += "Отмена waypoint" to {
                    session.clearAutopilot()
                }
                return items.take(6)
            }
        }
        is CelestialHit.Moon -> {
            val parent = systemMap.findPlanet(cel.parentPlanetId)
            val moon = parent?.moons?.find { it.id == cel.id }
            if (parent != null && moon != null) {
                val items = mutableListOf<Pair<String, () -> Unit>>()
                items += "Лететь" to {
                    session.combatSetWaypointObject(cel.id, parent.positionOfMoon(moon, session.state.tick))
                }
                // TD-65: «Следовать» убрано (см. выше).
                items += "Сесть" to {
                    onLandRequest(cel.id)
                }
                return items.take(6)
            }
        }
        is CelestialHit.Station -> {
            // TD-67: «Стыковаться» отложено в TD-77 — нет API стыковки в FlightSession.
            val station = systemMap.stations.find { it.stationId == cel.id }
            if (station != null) {
                val items = mutableListOf<Pair<String, () -> Unit>>()
                items += "Лететь" to {
                    session.combatSetWaypointObject(cel.id, station.positionAt(session.state.tick))
                }
                items += "Инфо" to {
                    cameraState.centerOn(
                        station.positionAt(session.state.tick).x.toFloat(),
                        station.positionAt(session.state.tick).y.toFloat(),
                    )
                }
                return items.take(6)
            }
        }
        null -> Unit
    }

    // По пустому: отмены + центрирование.
    return listOf(
        "Отмена waypoint" to {
            session.clearAutopilot()
        },
        "Отмена target" to {
            session.combatSetTarget(null)
        },
        "Центрировать камеру" to {
            cameraState.centerOnPlayer()
        },
    )
}
