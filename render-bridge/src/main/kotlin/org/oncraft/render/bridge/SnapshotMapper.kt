package org.oncraft.render.bridge

import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderModuleState
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase

/** Converts domain state at one tick boundary; performs no I/O or simulation. */
class SnapshotMapper {
    private var nextSequence = 1L

    fun map(session: FlightSession): RenderSnapshot {
        val tick = session.gameTime.tick
        val bodies = buildList {
            session.map.planets.forEach { planet ->
                val position = planet.positionAtFloat(tick)
                add(
                    RenderBody(
                        planet.id,
                        RenderBodyKind.PLANET,
                        RenderPoint(position.first, position.second),
                        planet.radius.toFloat(),
                        planet.type.name.lowercase(),
                    ),
                )
                planet.moons.forEach { moon ->
                    val moonPosition = planet.positionOfMoonFloat(moon, tick)
                    add(
                        RenderBody(
                            moon.id,
                            RenderBodyKind.MOON,
                            RenderPoint(moonPosition.first, moonPosition.second),
                            moon.radius.toFloat(),
                            "moon",
                        ),
                    )
                }
            }
            session.map.stations.forEach { station ->
                val position = station.positionAtFloat(tick)
                add(
                    RenderBody(
                        station.stationId,
                        RenderBodyKind.STATION,
                        RenderPoint(position.first, position.second),
                        station.radius.toFloat(),
                        "station",
                    ),
                )
            }
        }
        val ships = session.state.ships.values.sortedBy { it.shipId }.map { ship ->
            val position = ship.positionFloat
            RenderShip(
                id = ship.shipId,
                player = ship.shipId == session.playerShipId,
                position = RenderPoint(position.first, position.second),
                heading = ship.heading,
                speed = ship.speed,
                hullHp = ship.ship.hullHp,
                maxHullHp = ship.ship.maxHullHp,
                shieldHp = ship.ship.shieldHp,
                maxShieldHp = ship.ship.maxShieldHp,
                modelId = ship.ship.templateId,
                modules = ship.ship.slots.mapNotNull { slot ->
                    val id = slot.moduleId ?: slot.moduleInstanceId ?: return@mapNotNull null
                    RenderModuleState(slot.index, id, slot.enabled, slot.energyAllocation)
                },
            )
        }
        return RenderSnapshot(
            sequence = nextSequence++,
            tick = tick,
            systemId = session.map.id,
            worldPhase = if (session.worldPhase == WorldPhase.PLANNING) {
                RenderWorldPhase.PLANNING
            } else {
                RenderWorldPhase.RESOLVING
            },
            ships = ships,
            bodies = bodies,
        )
    }
}
