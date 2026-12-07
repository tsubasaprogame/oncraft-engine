package org.oncraft.app.system

import org.oncraft.blueprint.engine.LootRoller
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.LootPickedUpEvent
import org.oncraft.system.state.LootDrop
import org.oncraft.system.state.SystemState
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Добыча: выпадение с погибших кораблей и подбор игроком.
 *
 * ## Зачем отдельный класс
 *
 * Это была четверть `SystemSession` — 90 строк из 1651, и они не связаны
 * ни с боем, ни с тиками, ни с навигацией: только с `lootDrops` в состоянии.
 * Пока код лежал в общем классе, любая правка добычи трогала файл, от
 * которого зависит всё остальное.
 *
 * ## Почему хранится набор живых кораблей
 *
 * «Корабль погиб» — это разница между прошлым и текущим состоянием.
 * Считать её внутри сессии значило бы держать изменяемое поле в объекте,
 * который в остальном работает с неизменяемым состоянием. Здесь это
 * поле изолировано и меняется в одном месте.
 *
 * @param lastAliveShipIds корабли, живые на прошлом шаге
 */
class LootService(
    private val registry: BlueprintRegistry,
    private val lootRoller: LootRoller,
    private val eventBus: EventBus?,
    private val systemId: () -> String,
) {

    private var lastAliveShipIds: Set<String> = emptySet()

    /**
     * Выпадение добычи с кораблей, погибших с прошлого шага.
     *
     * @param systemId система, в которой произошло событие
     * @param tick текущий тик: от него считается сид
     * @param rngSeed базовый сид мира
     */
    fun spawnForDeadShips(
        state: SystemState,
        systemId: String,
        tick: Long,
        rngSeed: Long,
    ): SystemState {
        val dead = state.ships.keys.filter { id ->
            val wasAlive = id in lastAliveShipIds
            val ship = state.findShip(id)
            wasAlive && (ship == null || !ship.ship.isAlive)
        }
        if (dead.isEmpty()) {
            lastAliveShipIds = state.ships.keys
            return state
        }

        val rng = Random(rngSeed + tick)
        var next = state
        for (shipId in dead) {
            val ship = state.findShip(shipId) ?: continue
            val blueprint = registry.all().find { it.id == ship.blueprintId } ?: continue
            if (blueprint.loot.isEmpty()) continue
            val items = lootRoller.roll(blueprint.loot, rng)
            if (items.isEmpty()) continue
            next = next.withLootDrop(
                LootDrop(
                    id = "loot-${shipId.take(8)}-$tick",
                    systemId = systemId,
                    x = ship.positionFloat.first,
                    y = ship.positionFloat.second,
                    items = items,
                    originShipId = shipId,
                ),
            )
        }
        lastAliveShipIds = state.ships.keys
        return next
    }

    /**
     * Запрос на подбор: проверяет радиус захвата и включает притягивание.
     *
     * @return `false`, если лута нет или он вне радиуса — тогда состояние
     *   не меняется и команда не логируется
     */
    fun requestPickup(state: SystemState, lootId: String, shipId: String): Boolean {
        val ship = state.findShip(shipId) ?: return false
        val loot = state.lootDrops.find { it.id == lootId } ?: return false
        if (distance(ship.positionFloat, loot.x, loot.y) > ship.ship.grabRadius) return false
        return true
    }

    /**
     * Шаг притягивания: двигает лут к кораблям с `pullingTowards`.
     *
     * При достижении [PICKUP_DISTANCE] публикуется [LootPickedUpEvent],
     * лут удаляется, флаг снимается.
     */
    fun processPull(state: SystemState, tick: Long): SystemState {
        var next = state
        for ((shipId, ship) in state.ships) {
            val lootId = ship.pullingTowards ?: continue
            val loot = next.lootDrops.find { it.id == lootId }
            if (loot == null) {
                next = next.updateShip(shipId) { it.copy(pullingTowards = null) }
                continue
            }
            val dx = ship.positionFloat.first - loot.x
            val dy = ship.positionFloat.second - loot.y
            val dist = sqrt((dx * dx + dy * dy).toDouble())
            if (dist < PICKUP_DISTANCE) {
                eventBus?.publish(
                    LootPickedUpEvent(
                        eventId = EventFactory.nextId(),
                        timestampMs = EventFactory.at(tick),
                        systemId = systemId(),
                        playerShipId = shipId,
                        items = loot.items,
                    ),
                )
                next = next.withoutLootDrop(lootId)
                next = next.updateShip(shipId) { it.copy(pullingTowards = null) }
            } else {
                val speed = ship.ship.pullSpeed.coerceAtLeast(1).toFloat()
                next = next.updateLootDrop(lootId) {
                    it.copy(
                        x = loot.x + (dx / dist).toFloat() * speed,
                        y = loot.y + (dy / dist).toFloat() * speed,
                    )
                }
            }
        }
        return next
    }

    /** Забыть историю: нужно при подмене состояния, иначе первый шаг даст ложные смерти. */
    fun reset() {
        lastAliveShipIds = emptySet()
    }

    private fun distance(position: Pair<Float, Float>, x: Float, y: Float): Double {
        val dx = position.first - x
        val dy = position.second - y
        return sqrt((dx * dx + dy * dy).toDouble())
    }

    companion object {
        /** Ближе этого лут считается подобранным. */
        const val PICKUP_DISTANCE: Float = 5f
    }
}
