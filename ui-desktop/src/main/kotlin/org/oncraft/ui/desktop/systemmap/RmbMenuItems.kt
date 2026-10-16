package org.oncraft.ui.desktop.systemmap

import androidx.compose.ui.geometry.Offset
import org.oncraft.entity.model.Coordinates
import org.oncraft.session.api.FlightSession
import org.oncraft.space.model.hit.CelestialHit
import org.oncraft.space.model.hit.CelestialScreenInfo
import org.oncraft.space.model.hit.resolveCelestialHit
import org.oncraft.ui.desktop.render.CameraState
import org.oncraft.ui.desktop.RmbMenuItem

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
    onScanRequest: (String) -> Unit = {},
    canInteract: (playerShipId: String, targetShipId: String) -> Boolean = { _, _ -> false },
): List<RmbMenuItem> {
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
        val items = mutableListOf<RmbMenuItem>()
        // «Приблизиться» — waypoint к текущей позиции цели.
        items += RmbMenuItem("Приблизиться", action = {
            val p = sh.positionFloat
            session.combatSetWaypoint(
                Coordinates(p.first.toInt(), p.second.toInt())
            )
        })
        // TD-72: только выбор цели. Бой начинается отдельно, не отсюда.
        items += RmbMenuItem("Атаковать", action = {
            session.combatSetTarget(shipId)
        })
        // TD-65: «Следовать» убрано — setAutopilotTargetById пишет в targetObjectId,
        // а то же поле использует бой для наведения (конфликт).
        // «Отмена target»
        items += RmbMenuItem("Отмена target", action = {
            session.combatSetTarget(null)
        })

        // TD-22a (Scanner): сканировать — если в радиусе локатора
        val playerId = session.playerShip()?.shipId
        if (playerId != null && playerId != shipId) {
            val canInteractNow = canInteract(playerId, shipId)
            val canScanNow = canInteractNow && (session as? org.oncraft.app.system.SystemSession)?.canScan(playerId, shipId) ?: false
            val reason: String? = when {
                !canInteractNow -> "не хватает дальности связи"
                !canScanNow -> {
                    val pShip = session.state.findShip(playerId)?.ship
                    val tShip = session.state.findShip(shipId)?.ship
                    val scan = pShip?.scannerPercent ?: 0
                    val shield = tShip?.stats?.get("damageReduction") ?: 0
                    "не хватает мощности сканера ($scan vs $shield)"
                }
                else -> null
            }
            items += RmbMenuItem(
                label = "Сканировать",
                enabled = canScanNow,
                disabledReason = reason,
                action = { onScanRequest(shipId) },
            )
        }
        return items.take(7)
    }

    // TD-22c: лут под курсором
    val playerShip = session.playerShip()
    if (playerShip != null) {
        var hoveredLoot: org.oncraft.system.state.LootDrop? = null
        var bestLootDist = Float.MAX_VALUE
        for (loot in session.state.lootDrops) {
            val sp = cameraState.worldToScreenFloat(
                loot.x, loot.y,
                widthPx, heightPx, systemMap.width, systemMap.height, playerInterp
            )
            val d = (sp - screenPos).getDistance()
            if (d <= 25f && d < bestLootDist) {
                bestLootDist = d
                hoveredLoot = loot
            }
        }
        hoveredLoot?.let { loot ->
            val items = mutableListOf<RmbMenuItem>()
            val grabRadius = playerShip.ship.grabRadius
            val dx = playerShip.positionFloat.first - loot.x
            val dy = playerShip.positionFloat.second - loot.y
            val dist = kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
            val canPickup = grabRadius > 0 && dist <= grabRadius
            items += RmbMenuItem(
                label = "Подобрать",
                enabled = canPickup,
                disabledReason = if (canPickup) null else "слишком далеко (радиус: $grabRadius)",
                action = {
                    (session as? org.oncraft.app.system.SystemSession)?.requestPickup(loot.id, playerShip.shipId)
                }
            )
            val itemNames = loot.items.joinToString(", ") { it.templateId }
            items += RmbMenuItem("Инфо", action = {
                // TODO: показать тултип с деталями лута
            })
            return items.take(6)
        }
    }

    val cel = resolveCelestialHit(screenPos.x, screenPos.y, celestials)
    when (cel) {
        is CelestialHit.Planet -> {
            val p = systemMap.findPlanet(cel.id)
            if (p != null) {
                val items = mutableListOf<RmbMenuItem>()
                items += RmbMenuItem("Лететь", action = {
                    session.combatSetWaypointObject(cel.id, p.positionAt(session.state.tick))
                })
                // TD-65: «Следовать» убрано (см. выше).
                items += RmbMenuItem("Сесть", action = {
                    onLandRequest(cel.id)
                })
                items += RmbMenuItem("Отмена waypoint", action = {
                    session.clearAutopilot()
                })
                return items.take(6)
            }
        }
        is CelestialHit.Moon -> {
            val parent = systemMap.findPlanet(cel.parentPlanetId)
            val moon = parent?.moons?.find { it.id == cel.id }
            if (parent != null && moon != null) {
                val items = mutableListOf<RmbMenuItem>()
                items += RmbMenuItem("Лететь", action = {
                    session.combatSetWaypointObject(cel.id, parent.positionOfMoon(moon, session.state.tick))
                })
                // TD-65: «Следовать» убрано (см. выше).
                items += RmbMenuItem("Сесть", action = {
                    onLandRequest(cel.id)
                })
                return items.take(6)
            }
        }
        is CelestialHit.Station -> {
            // TD-67: «Стыковаться» отложено в TD-77 — нет API стыковки в FlightSession.
            val station = systemMap.stations.find { it.stationId == cel.id }
            if (station != null) {
                val items = mutableListOf<RmbMenuItem>()
                items += RmbMenuItem("Лететь", action = {
                    session.combatSetWaypointObject(cel.id, station.positionAt(session.state.tick))
                })
                items += RmbMenuItem("Инфо", action = {
                    cameraState.centerOn(
                        station.positionAt(session.state.tick).x.toFloat(),
                        station.positionAt(session.state.tick).y.toFloat(),
                    )
                })
                return items.take(6)
            }
        }
        null -> Unit
    }

    // По пустому: отмены + центрирование.
    return listOf(
        RmbMenuItem("Отмена waypoint", action = { session.clearAutopilot() }),
        RmbMenuItem("Отмена target", action = { session.combatSetTarget(null) }),
        RmbMenuItem("Центрировать камеру", action = { cameraState.centerOnPlayer() }),
    )
}
