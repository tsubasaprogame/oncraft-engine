package org.oncraft.app.system

import org.oncraft.app.ship.ShipStatsRecomputer
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.model.BlueprintKind
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.blueprint.model.EntityBlueprint
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.HangarLocation
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.model.toControllerType
import kotlin.random.Random

class SystemSpawner(
    private val blueprints: BlueprintRegistry,
    private val spawner: BlueprintSpawner,
    private val instances: InstanceRegistry,
    private val hullRegistry: HullRegistry,
    private val moduleRegistry: ModuleRegistry,
    private val templateRegistry: org.oncraft.template.model.TemplateRegistry,
    private val overloadModeProvider: () -> String = { "hull" },
    /**
     * Шина событий (опциональна).
     *
     * Нужна, чтобы публиковать `NpcSpawnedEvent` при материализации NPC:
     * будущий `WorldEventEngine` подписывается на неё, а не сканирует реестр.
     * null — спавнер работает в тестах без шины.
     */
    private val eventBus: org.oncraft.event.model.EventBus? = null,
) {

    fun populate(
        map: StarSystem,
        playerShipId: String,
        currentState: SystemState,
        seed: Long
    ): SystemState {
        populateWithArrivals(map, playerShipId, currentState, seed)
        return currentState
    }

    /**
     * Материализовать одного конкретного NPC в уже работающую систему.
     *
     * Зачем нужно: `populate()` вызывается **только** при создании сессии
     * системы. Если NPC прилетел позже (его `arrivalTick` наступил, пока
     * игрок уже был в системе), он оставался в `InTransit` навсегда —
     * «улетают и нигде не появляются». `SystemSession` вызывает этот
     * метод каждый тик для тех, кто прибыл.
     *
     * Возвращает корабль или null, если instance не в `InSystem` этой системы.
     */
    fun materializeOne(
        instanceId: String,
        systemId: String,
        seed: Long,
    ): ShipInSpace? {
        val inst = instances.byId(instanceId) ?: return null
        if (!inst.isAlive) return null
        val loc = inst.location as? InstanceLocation.InSystem ?: return null
        if (loc.systemId != systemId) return null
        return restoreInstance(inst, Random(seed))
    }

    fun populateWithArrivals(
        map: StarSystem,
        playerShipId: String,
        currentState: SystemState,
        seed: Long
    ): SystemState {
        val rng = Random(seed)

        // 1. Прилетевшие NPC (InTransit → toSystemId == map.id) — конвертируем в InSystem.
        val arrived = instances.all().filter { inst ->
            // НЕ `isAlive`: в транзите NPC имеет состояние `FLED` («ушёл из системы»),
            // и проверка на ALIVE отбрасывала всех прибывающих. Нужно «не мёртв».
            inst.state != InstanceState.DEAD &&
            inst.location is InstanceLocation.InTransit &&
            (inst.location as InstanceLocation.InTransit).toSystemId == map.id &&
            // Только те, чей срок уже наступил. Иначе NPC «прилетал»
            // раньше времени, если сессия системы создавалась заново.
            currentState.tick >= (inst.location as InstanceLocation.InTransit).arrivalTick
        }
        arrived.forEach { inst ->
            val transit = inst.location as InstanceLocation.InTransit
            // Прилёт — **со стороны системы, из которой пришли**: берём jump
            // point, ведущий обратно в `fromSystemId`. Раньше брали случайный,
            // и корабль появлялся в другом конце карты — выглядело как
            // телепортация, а не как переход.
            val backJump = map.jumpPoints.firstOrNull { it.targetSystemId == transit.fromSystemId }
            val arrivalPos = backJump?.coordinates ?: Coordinates(
                map.width / 2, map.height / 2
            )
            instances.update(inst.copy(
                location = InstanceLocation.InSystem(map.id, arrivalPos),
                state = InstanceState.ALIVE
            ))
            // Позиция в NpcState — чтобы при выходе игрока `dematerialize`
            // не откатила прибытие обратно в точку до входа (0,0).
            instances.updateState(
                inst.instanceId,
                (instances.getState(inst.instanceId) ?: NpcState()).copy(
                    lastX = arrivalPos.x,
                    lastY = arrivalPos.y,
                )
            )
            System.err.println("[System] ${inst.instanceId} arrived from transit via ${backJump?.id ?: "center"}")
        }

        // 2. Проверить реестр — есть ли уже instances в этой системе
        //    (NPC в космосе — только те, кто ВЫЛЕТЕЛ из ангара или прилетел из transit).
        // TD-79b (фикс #4): populate() больше НЕ создаёт NPC в космосе с нуля.
        //    Спавн NPC происходит исключительно в ангарах (populateHangars).
        val existing = instances.all().filter { inst ->
            inst.isAlive &&
            inst.location is InstanceLocation.InSystem &&
            (inst.location as InstanceLocation.InSystem).systemId == map.id
        }

        var state = currentState
        existing.forEach { inst ->
            val restored = restoreInstance(inst, rng) ?: return@forEach
            state = state.withShip(restored)
        }
        return state
    }

    private fun restoreInstance(
        inst: PersistentInstance,
        rng: Random
    ): ShipInSpace? {
        val loc = inst.location as? InstanceLocation.InSystem ?: return null
        // Дефект 2: если известна последняя позиция из dematerialize —
        // ставим NPC туда, а не в координаты локации (те могли устареть).
        val st = instances.getState(inst.instanceId)
        val lx = st?.lastX
        val ly = st?.lastY
        val pos = if (lx != null && ly != null) {
            Coordinates(lx, ly)
        } else {
            loc.coordinates
        }
        return rebuildShip(inst, pos, rng)
    }

    /**
     * TD-79b: воссоздать ShipInSpace из PersistentInstance в заданной точке.
     * Используется при restore и при вылете из ангара (Takeoff).
     */
    fun rebuildShip(
        inst: PersistentInstance,
        coordinates: Coordinates,
        rng: Random
    ): ShipInSpace? {
        val bp = blueprints.all().find { it.id == inst.blueprintId } ?: return null
        val entity = spawner.spawn(bp, coordinates, rng)
        val rawShip = entity.ship ?: return null

        // TD-22-hull-slots: если NPC использует hull — recompute (slots уже из hull,
        // но нужно посчитать HP/shield/scanner/locator из модулей).
        // hullId может быть null — тогда корабль без корпуса, recompute не нужен.
        val hullIdValue = rawShip.hullId
        val recomputed = if (!hullIdValue.isNullOrBlank()) {
            val hull = hullRegistry.get(hullIdValue)
            val template = templateRegistry.get(rawShip.templateId) as? org.oncraft.template.model.ShipTemplate
            ShipStatsRecomputer.recompute(
                ship = rawShip,
                newSlots = rawShip.slots,
                modules = moduleRegistry,
                baseTemplate = template,
                hull = hull,
                overloadMode = overloadModeProvider(),
            )
        } else rawShip

        // TD-22-hull-slots fix: при сборке корабля HP берётся из hull+модулей.
        //
        // АБЬЮЗ-фикс (2026-10-25): раньше здесь было безусловное лечение
        // до максимума — раненый NPC садился в ангар и вылетал невредимым.
        // Теперь прочность восстанавливается из `NpcState.hullPercent`,
        // которую записывает посадка. 100% (дефолт) = свежий корабль.
        val percent = instances.getState(inst.instanceId)?.hullPercent ?: 100
        val healed = recomputed.copy(
            hullHp = org.oncraft.world.model.HullPercent.toHp(percent, recomputed.maxHullHp),
            shieldHp = org.oncraft.world.model.HullPercent.toHp(percent, recomputed.maxShieldHp),
        )

        val shipWithId = healed.copy(id = inst.instanceId)
        // TD-78 Step 2: resolve ControllerType from blueprint.behavior
        val role = NpcRole.fromBehavior(bp.behavior) { unknownBehavior ->
            println("WARN: Unknown behavior '$unknownBehavior' for blueprint ${bp.id}, defaulting to CIVILIAN")
        }
        val controller = role.toControllerType()

        return ShipInSpace(
            shipId = inst.instanceId,
            ship = shipWithId,
            coordinates = coordinates,
            velocity = Velocity.ZERO,
            heading = rng.nextDouble() * 360.0,
            controller = controller,
            faction = bp.faction ?: "neutral",
            blueprintId = bp.id
        )
    }

    /**
     * TD-79b: заполнить ангары — создать NPC в ангарах объектов с SPACEPORT.
     * NPC создаются БЕЗ ShipInSpace (они в ангаре).
     *
     * @return количество созданных NPC
     */
    fun populateHangars(
        map: StarSystem,
        tick: Long,
        seed: Long,
        npcPerHangar: Int = NPC_PER_HANGAR
    ): Int {
        val rng = Random(seed)
        val hangarObjects = map.hangarObjectIds()
        if (hangarObjects.isEmpty()) {
            System.err.println("WARN: no hangar objects (SPACEPORT) in system ${map.id}, no NPC in hangars")
            return 0
        }
        // TD-79b (фикс E): только корабли. NPC-персонажи (bartender/barkeeper,
        // kind=NPC) не имеют ship → не должны попадать в ангары (иначе Takeoff зависает).
        val candidates = blueprints.all().filter {
            it.kind == BlueprintKind.SHIP && it.behavior != null
        }
        if (candidates.isEmpty()) return 0

        var created = 0
        for (objectId in hangarObjects) {
            repeat(npcPerHangar) {
                val bp = candidates.random(rng)
                val suffix = rng.nextLong().toString(16).take(8).padStart(8, '0')
                val instanceId = "${bp.id}-$suffix"
                val role = NpcRole.fromBehavior(bp.behavior) {}
                val waitTime = rng.nextInt(180, 301).toLong()
                // TD-79b (фикс #1): fallback-координаты = позиция объекта-ангара,
                // а НЕ центр карты (центр — часто солнце).
                val hangarPos = map.positionOf(objectId, tick)
                    ?: Coordinates(map.width / 2, map.height / 2)
                instances.add(
                    PersistentInstance(
                        instanceId = instanceId,
                        blueprintId = bp.id,
                        overrides = null,
                        location = InstanceLocation.InHangar(
                            hangar = HangarLocation(objectId = objectId, systemId = map.id),
                            takeoffCoordinates = hangarPos
                        ),
                        state = InstanceState.ALIVE,
                        createdAt = tick,
                        lastSimulatedTick = tick,
                        factionId = bp.faction
                    )
                )
                // Заводим состояние в кэш (goal = WaitInHangar).
                // TD-80/3e: raidTendency удалён — все NPC имеют factionOpinions из witness system.
                instances.updateState(
                    instanceId,
                    org.oncraft.world.model.NpcState(
                        role = role,
                        goal = NpcGoal.WaitInHangar(tick + waitTime),
                        homeObjectId = objectId
                    )
                )
                // Событие спавна для будущего WorldEventEngine: подписчик узнаёт
                // о новом NPC из шины, а не сканируя реестр на каждом тике.
                eventBus?.publish(
                    org.oncraft.event.model.NpcSpawnedEvent(
                        eventId = org.oncraft.event.model.EventFactory.nextId(),
                        timestampMs = org.oncraft.event.model.EventFactory.at(tick),
                        npcId = instanceId,
                        factionId = bp.faction,
                        systemId = map.id,
                    )
                )
                created++
            }
        }
        return created
    }

    companion object {
        /**
         * TD-79b: сколько NPC создавать в каждом ангаре по умолчанию.
         *
         * Синхронизировано с `AppConfig.DEFAULT_NPC_PER_HANGAR`: живое значение
         * приходит из `AppConfig`, а эта константа — дефолт для тестов и
         * вызовов без конфига. При расхождении прав тот, что в AppConfig.
         */
        const val NPC_PER_HANGAR: Int = 6
    }
}
