package org.oncraft.render.bridge

import org.oncraft.combat.model.NoOpWeaponResolver
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderCombat
import org.oncraft.render.api.RenderInteraction
import org.oncraft.render.api.RenderJumpPoint
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderModuleState
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWeapon
import org.oncraft.render.api.RenderWeaponTarget
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase

/** Converts domain state at one tick boundary; performs no I/O or simulation. */
class SnapshotMapper(
    private val weaponResolver: WeaponResolver = NoOpWeaponResolver,
    private val moduleDurabilitySnapshot: () -> (String) -> Int? = { { null } },
) {
    private var nextSequence = 1L

    fun map(
        session: FlightSession,
        location: RenderLocation = RenderLocation(),
        pendingLanding: RenderLanding? = null,
        interaction: RenderInteraction? = null,
    ): RenderSnapshot {
        val moduleDurability = moduleDurabilitySnapshot()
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
            val player = ship.shipId == session.playerShipId
            RenderShip(
                id = ship.shipId,
                player = player,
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
                    RenderModuleState(
                        slotIndex = slot.index,
                        moduleId = id,
                        enabled = slot.enabled,
                        energyAllocation = slot.energyAllocation,
                        broken = slot.moduleInstanceId?.let(moduleDurability) == 0,
                    )
                },
                weapons = if (player) {
                    weaponResolver.weaponsFor(ship.ship).map { weapon ->
                        RenderWeapon(
                            slotIndex = weapon.slotIndex,
                            moduleId = weapon.moduleId,
                            damage = weapon.damage,
                            range = weapon.range,
                            initiative = weapon.initiative,
                            damageType = weapon.damageType,
                        )
                    }
                } else {
                    emptyList()
                },
                shieldReductionPercent = ship.ship.stats["shieldReduction"] ?: 0,
                autopilotTarget = ship.targetCoordinates?.let { target ->
                    RenderPoint(target.x.toFloat(), target.y.toFloat())
                },
            )
        }
        val combat = session.combatState?.let { state ->
            val plan = state.planFor(session.playerShipId)
            RenderCombat(
                turnNumber = state.turnNumber,
                resolutionTicksTotal = state.resolutionTicksTotal,
                tickRemaining = state.tickRemaining,
                sharedTargetId = plan.target,
                weaponTargets = plan.weaponTargets.map { (slotIndex, targetId) ->
                    RenderWeaponTarget(slotIndex, targetId)
                },
                lastShots = state.lastShots.map { shot ->
                    RenderShot(
                        shooterId = shot.shooterId,
                        targetId = shot.targetId,
                        from = RenderPoint(shot.fromX, shot.fromY),
                        to = RenderPoint(shot.toX, shot.toY),
                        damage = shot.damage,
                        moduleId = shot.moduleId,
                        slotIndex = shot.slotIndex,
                        damageType = shot.damageType,
                        volleyIndex = shot.volleyIndex,
                        delayTicks = shot.delayTicks,
                    )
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
            combat = combat,
            location = location.copy(
                landableTargetIds = if (location.kind == RenderLocationKind.SPACE) {
                    session.map.planets.flatMap { planet ->
                        listOf(planet.id) + planet.moons.map { moon -> moon.id }
                    }.filter(session::canLand)
                } else {
                    emptyList()
                },
                pendingLanding = pendingLanding,
            ),
            interaction = interaction,
            jumpPoints = session.map.jumpPoints.sortedBy { it.id }.map { jumpPoint ->
                RenderJumpPoint(
                    id = jumpPoint.id,
                    targetSystemId = jumpPoint.targetSystemId,
                    position = RenderPoint(
                        jumpPoint.coordinates.x.toFloat(),
                        jumpPoint.coordinates.y.toFloat(),
                    ),
                    radius = jumpPoint.radius.toFloat(),
                )
            },
        )
    }
}
