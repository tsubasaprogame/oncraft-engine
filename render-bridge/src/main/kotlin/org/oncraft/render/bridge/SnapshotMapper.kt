package org.oncraft.render.bridge

import org.oncraft.combat.model.NoOpWeaponResolver
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCombat
import org.oncraft.render.api.RenderEntity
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
import org.oncraft.render.api.RenderStar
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
        /**
         * Generic scene channel: машины, трасса, пропсы. Пустой список
         * оставляет space-снапшот без новых полей. Порядок нормализуется по
         * `id`, чтобы кадры не зависели от порядка провайдера.
         */
        entities: List<RenderEntity> = emptyList(),
        /** `null` — прежняя ORBIT-камера; space-путь не меняется. */
        camera: RenderCamera? = null,
    ): RenderSnapshot {
        val moduleDurability = moduleDurabilitySnapshot()
        val tick = session.gameTime.tick
        val bodies = buildList {
            session.map.planets.forEach { planet ->
                val position = planet.positionAtFloat(tick)
                // База гелиоцентрической орбиты — барицентр пары; сама
                // планета может быть смещена от него качанием.
                val base = planet.orbit?.positionAtFloat(tick)
                    ?: Pair(planet.coordinates.x.toFloat(), planet.coordinates.y.toFloat())
                add(
                    RenderBody(
                        planet.id,
                        RenderBodyKind.PLANET,
                        RenderPoint(position.first, position.second),
                        planet.radius.toFloat(),
                        // Явный визуальный профиль важнее типа: Юпитер и
                        // Сатурн оба GAS_GIANT, но рисуются по-разному.
                        planet.modelId ?: planet.type.name.lowercase(),
                        // Планета обращается вокруг центра своей орбиты.
                        orbitRadius = planet.orbit?.radius?.toFloat(),
                        orbitCenter = planet.orbit?.let {
                            RenderPoint(it.centerX.toFloat(), it.centerY.toFloat())
                        },
                    ),
                )
                planet.moons.forEach { moon ->
                    val moonPosition = planet.positionOfMoonFloat(moon, tick)
                    val moonOrbit = moon.orbit
                    val barycentric = moon.barycenterFraction > 0.0
                    // У барицентрической пары круг рисуется вокруг общего
                    // центра масс, у обычной луны — вокруг планеты.
                    val center = if (barycentric) base else position
                    val centerX = center.first + (moonOrbit?.centerX?.toFloat() ?: 0f)
                    val centerY = center.second + (moonOrbit?.centerY?.toFloat() ?: 0f)
                    add(
                        RenderBody(
                            moon.id,
                            RenderBodyKind.MOON,
                            RenderPoint(moonPosition.first, moonPosition.second),
                            moon.radius.toFloat(),
                            "moon",
                            // Для барицентрической пары orbit.radius — это
                            // разделение тел, а видимый круг вокруг
                            // барицентра меньше на долю планеты.
                            orbitRadius = moonOrbit?.let { orbit ->
                                (orbit.radius * (1.0 - moon.barycenterFraction)).toFloat()
                            },
                            orbitParentId = planet.id,
                            orbitCenter = if (moonOrbit == null) {
                                null
                            } else {
                                RenderPoint(centerX, centerY)
                            },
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
            // Звезда в центре карты. Радиус задаёт контент; без него —
            // 1.2 % меньшей стороны карты. Ореол рисуется в 2.4 радиуса
            // и не достаёт до Меркурия.
            star = RenderStar(
                starClass = session.map.starClass,
                position = RenderPoint(
                    session.map.width / 2f,
                    session.map.height / 2f,
                ),
                radius = session.map.starRadius?.toFloat()
                    ?: (minOf(session.map.width, session.map.height) * 0.012f),
            ),
            entities = entities.sortedBy { it.id },
            camera = camera,
        )
    }
}
