package org.oncraft.app.system

import org.oncraft.app.slices.session.location.DockingGeometry
import org.oncraft.combat.model.ai.NpcAiMath
import org.oncraft.entity.model.Coordinates
import org.oncraft.market.model.Market
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.engine.NpcEconomy
import org.oncraft.world.model.HangarLocation
import org.oncraft.world.model.HullPercent
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.PersistentInstance
import kotlin.random.Random

/**
 * Переходы NPC между системами и ангарами.
 *
 * ## Модель
 *
 * NPC живёт не в корабле, а в `InstanceRegistry`: корабль в системе —
 * это лишь его текущее проявление. Ангар — третье состояние, где корабля
 * нет вовсе. Переходы `TravelTo → InHangar → Takeoff → InSystem` идут
 * по целям (`NpcGoal`) и выполняются после движения на текущем тике.
 *
 * ## Почему вынесено
 *
 * Блок не читает боевое состояние, фазу мира или игрока: ему нужны
 * реестр инстансов, карта и сид. Он был последним крупным куском внутри
 * `SystemSession`, и держать его там значило смешивать жизненный цикл
 * NPC с боем и посадкой игрока.
 *
 * ## Детерминизм
 *
 * Сид берётся из [rng]: `systemId + tick + instanceId`. Порядок обхода
 * сортируется по `instanceId`, иначе `HashMap`-порядок реестра менял бы
 * решения NPC от запуска к запуску.
 */
class HangarTransitionService(
    private val registry: InstanceRegistry,
    private val map: StarSystem,
    private val rng: (String) -> Random,
    private val tradeTargets: () -> List<String>,
    private val npcShipFactory: (((instance: PersistentInstance, coords: Coordinates) -> ShipInSpace?))?,
    /**
     * Рынок по facilityId для ангарной экономики.
     *
     * Передаётся из `SystemSession` (`:slices-session`), чтобы `:world-engine`
     * не знал про `MarketSlices`. `null` — покупок нет, только кредитный дрейф.
     */
    private val marketFor: (String) -> Market? = { null },
) {

    /** Итог обработки: новое состояние системы и число переходов. */
    data class Result(val state: SystemState, val transitions: Int)

    /**
     * Выполнить переходы после движения на текущем тике.
     *
     * @param initial состояние до переходов
     * @param currentTick текущий тик мира
     * @param debugLandingZone печатать отладку спавна (свойство системы)
     */
    fun process(
        initial: SystemState,
        currentTick: Long,
        debugLandingZone: Boolean = false,
    ): Result {
        var state = initial
        var transitions = 0
        var targetsCache: List<String>? = null

        for (instance in registry.all().sortedBy { it.instanceId }) {
            if (instance.state != InstanceState.ALIVE) continue
            val npcState = registry.getState(instance.instanceId) ?: continue

            when (val goal = npcState.goal) {
                is NpcGoal.TravelTo -> {
                    val ship = state.findShip(instance.instanceId)
                    if (ship != null && DockingGeometry.contains(
                            map,
                            state.tick,
                            goal.objectId,
                            ship.positionFloat,
                        )
                    ) {
                        state = land(instance.instanceId, goal.objectId, state)
                        transitions++
                    }
                }

                is NpcGoal.DockAt -> {
                    state = land(instance.instanceId, goal.stationId, state)
                    transitions++
                }

                is NpcGoal.Landing -> {
                    state = land(instance.instanceId, goal.targetObjectId, state)
                    transitions++
                }

                is NpcGoal.WaitInHangar -> {
                    val location = instance.location as? InstanceLocation.InHangar ?: continue
                    // Экономика двигается, пока NPC стоит в ангаре. null означает
                    // «менять нечего» — лишний updateState не нужен.
                    val traded = NpcEconomy.tick(
                        state = npcState,
                        instance = instance,
                        hangar = location.hangar,
                        tick = currentTick,
                        market = marketAt(location.hangar.objectId),
                    ) ?: npcState
                    if (traded !== npcState) {
                        registry.updateState(instance.instanceId, traded)
                    }
                    if (currentTick < goal.untilTick) continue
                    if (targetsCache == null) targetsCache = tradeTargets()
                    val target = targetsCache.randomOrNull(rng(instance.instanceId)) ?: continue
                    // TD-79b-anim: фиксируем старт фазы вылета для alpha-анимации.
                    // Берём traded, а не исходный npcState: покупка на последнем
                    // тике стоянки не должна теряться при смене goal.
                    registry.updateState(
                        instance.instanceId,
                        traded.copy(
                            goal = NpcGoal.Takeoff(target),
                            phaseStartTick = currentTick,
                        ),
                    )
                    transitions++
                }

                is NpcGoal.Takeoff -> {
                    val location = instance.location as? InstanceLocation.InHangar ?: continue
                    val factory = npcShipFactory ?: continue
                    // TD-81: вылет на границе зоны, а не в точных координатах стоянки.
                    val hangarPosition = map.positionOf(location.hangar.objectId, currentTick)
                    val takeoffPosition = hangarPosition
                        ?.let { position -> NpcAiMath.takeoffSpawn(position, rng(instance.instanceId)) }
                        ?: location.takeoffCoordinates

                    if (debugLandingZone && hangarPosition != null) {
                        val dx = (takeoffPosition.x - hangarPosition.x).toDouble()
                        val dy = (takeoffPosition.y - hangarPosition.y).toDouble()
                        println(
                            "[t=$currentTick] TAKEOFF: ${instance.instanceId.take(8)} " +
                                "role=${npcState.role} obj=${location.hangar.objectId} " +
                                "spawn=($takeoffPosition) hangar=($hangarPosition) " +
                                "distToHangar=${kotlin.math.sqrt(dx * dx + dy * dy).toInt()}",
                        )
                    }

                    val ship = factory(instance, takeoffPosition)
                    if (ship == null) {
                        // TD-79b: ограниченное число попыток, затем DEAD.
                        val attempts = npcState.busyUntilTick
                        if (attempts >= MAX_TAKEOFF_ATTEMPTS) {
                            registry.update(instance.copy(state = InstanceState.DEAD))
                        } else {
                            registry.updateState(
                                instance.instanceId,
                                npcState.copy(
                                    goal = NpcGoal.WaitInHangar(currentTick + TAKEOFF_RETRY_TICKS),
                                    busyUntilTick = attempts + 1,
                                ),
                            )
                        }
                        continue
                    }

                    state = state.withShip(ship)
                    registry.update(
                        instance.copy(location = InstanceLocation.InSystem(map.id, takeoffPosition)),
                    )
                    // Патруль не умеет TravelTo (decidePatrol ждёт Idle), остальные летят к цели.
                    val role = NpcRole.fromControllerType(ship.controller)
                    val nextGoal = if (role == NpcRole.PATROL) {
                        NpcGoal.Idle
                    } else {
                        NpcGoal.TravelTo(goal.targetObjectId)
                    }
                    registry.updateState(
                        instance.instanceId,
                        npcState.copy(
                            goal = nextGoal,
                            busyUntilTick = 0,
                            // Новый goal — нужен свежий waypoint, иначе NPC полетит по старому.
                            lastWaypointGoal = null,
                        ),
                    )
                    transitions++
                }

                else -> Unit
            }
        }

        return Result(state, transitions)
    }

    /**
     * Посадить NPC в ангар.
     *
     * Если корабля нет — инстанс помечается мёртвым. Если корабль вне
     * док-зоны — цель откатывается к `TravelTo`: NPC не «телепортируется»
     * в ангар и будет заходить снова.
     */
    private fun land(instanceId: String, targetId: String, state: SystemState): SystemState {
        val instance = registry.byId(instanceId) ?: return state
        val npcState = registry.getState(instanceId) ?: return state
        val ship = state.findShip(instanceId)
        if (ship == null) {
            registry.update(instance.copy(state = InstanceState.DEAD))
            return state
        }
        if (!DockingGeometry.contains(map, state.tick, targetId, ship.positionFloat)) {
            registry.updateState(
                instanceId,
                npcState.copy(goal = NpcGoal.TravelTo(targetId), lastWaypointGoal = null),
            )
            return state
        }

        val next = state.withoutShip(instanceId)
        registry.update(
            instance.copy(
                location = InstanceLocation.InHangar(
                    hangar = HangarLocation(objectId = targetId, systemId = map.id),
                    takeoffCoordinates = ship.coordinates,
                ),
            ),
        )
        val waitTime = rng(instanceId).nextInt(HANGAR_WAIT_MIN, HANGAR_WAIT_MAX + 1).toLong()
        registry.updateState(
            instanceId,
            npcState.copy(
                goal = NpcGoal.WaitInHangar(state.tick + waitTime),
                isFleeing = false,
                hullPercent = HullPercent.fromHp(ship.ship.hullHp, ship.ship.maxHullHp),
                // Корабль исчезает из системы на время стоянки: сохраняем
                // вместимость трюма, иначе ангарная экономика не сможет
                // проверить, влезет ли покупка.
                cargoCapacity = ship.ship.cargoCapacity,
            ),
        )
        return next
    }

    /**
     * Рынок, доступный в ангаре объекта.
     *
     * У планеты/луны рынок — facility типа [FacilityType.MARKET] на этом
     * объекте. У станции facilities в модели нет, поэтому пробуем сам
     * objectId: так станция-рынок заработает без изменения модели.
     */
    private fun marketAt(objectId: String): Market? {
        val facilityIds = map.facilitiesOf(objectId)
            .filter { it.type == FacilityType.MARKET && it.available }
            .map { it.id }
            .sorted()
        for (facilityId in facilityIds) {
            marketFor(facilityId)?.let { return it }
        }
        return marketFor(objectId)
    }

    companion object {
        /** Сколько тиков NPC стоит в ангаре прежде чем просит вылет. */
        const val HANGAR_WAIT_MIN: Int = 180
        const val HANGAR_WAIT_MAX: Int = 300

        /** Предел попыток вылета, после которого инстанс считается мёртвым. */
        const val MAX_TAKEOFF_ATTEMPTS: Long = 3L

        /** Пауза перед повтором вылета. */
        const val TAKEOFF_RETRY_TICKS: Long = 30L
    }
}
