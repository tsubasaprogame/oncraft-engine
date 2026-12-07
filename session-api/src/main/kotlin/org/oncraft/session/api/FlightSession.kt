package org.oncraft.session.api

import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.GameTime
import org.oncraft.tick.model.TimeScale

/**
 * Контракт сессии полёта для внешних клиентов.
 * Реализуется SystemSession из :slices-session.
 */
interface FlightSession {
    val map: StarSystem
    val state: SystemState
    val gameTime: GameTime

    /**
     * Id корабля игрока в этой системе.
     *
     * Нужен UI и внешнему потребителю: без него нельзя отфильтровать врагов,
     * найти свой корабль в `state.ships` и подписать действие.
     * Раньше читался через каст к `SystemSession` — задача 0.2 (§5.12).
     */
    val playerShipId: String

    /**
     * Продвинуть только игровое время, **не выполняя логический тик**.
     *
     * ## Зачем отдельный метод, а не `tick(n)`
     *
     * UI начисляет час за посадку/взлёт/прыжок. Раньше он писал
     * `session.time = session.time.advance(SECONDS_PER_HOUR)` напрямую.
     * Когда `time` убрали из интерфейса, замена на `tick(90)` оказалась
     * **не эквивалентна**: `tick` гоняет весь мир (бой, NPC AI, движение,
     * юридическое время), поэтому одна посадка превращалась в 90 боевых
     * тиков. Здесь меняется только `GameTime`.
     */
    fun advanceTime(seconds: Double)

    fun playerShip(): ShipInSpace?
    fun applyCommand(command: ShipCommand): Result<SystemState>
    fun setAutopilotTarget(target: Coordinates): Result<SystemState>
    fun setAutopilotTargetById(targetId: String): Result<SystemState>
    fun canLand(targetId: String): Boolean

    /** Доменное намерение автопилота и готовность к переходу после тика. */
    val landingIntent: LandingIntent?
    val pendingPlayerDocking: PendingPlayerDocking?
    fun requestLanding(targetId: String, approach: Coordinates): Result<SystemState>
    fun cancelLanding()
    fun consumePendingPlayerDocking(): PendingPlayerDocking?

    fun tick(n: Int): Result<SystemState>
    fun setTimeScale(scale: TimeScale)

    /**
     * Заменить SystemState целиком. Используется CombatEngine write-back.
     * Не трогает time, map, playerShipId.
     */
    fun replaceState(newState: SystemState)

    // === TD-63 шаг 5: единый цикл мира и боя ===

    /** Текущая фаза единого цикла. */
    val worldPhase: WorldPhase

    /** Тиков осталось в текущем ходу. */
    val worldTickRemaining: Int

    /** Бой активен. Замена старого `combatSession != null`. */
    val inCombat: Boolean

    /** Состояние боя или null. */
    val combatState: org.oncraft.combat.model.CombatState?

    /** Начать ход: PLANNING -> RESOLVING. Единый вход и для боя, и для мира. */
    fun startTurn(): Result<SystemState>

    /** Отложенная пауза: ход доигрывается до конца, потом PLANNING. */
    fun requestPauseAfterTurn()

    /** Начать бой в этой же сессии. */
    fun startCombat(enemyShipId: String): Result<org.oncraft.combat.model.CombatState>

    /** Завершить бой. В RESOLVING возвращает Failure. */
    fun endCombat(): Result<org.oncraft.combat.model.CombatState>

    /** Waypoint игроку в бою. */
    fun combatSetWaypoint(coords: Coordinates): Result<org.oncraft.combat.model.CombatState>

    /** Waypoint с привязкой к объекту (планета/луна). */
    fun combatSetWaypointObject(objectId: String, coords: Coordinates): Result<org.oncraft.combat.model.CombatState>

    /** Выбор цели в бою. null — снять цель. */
    fun combatSetTarget(targetShipId: String?): Result<org.oncraft.combat.model.CombatState>

    /**
     * SR2: цель для конкретного оружия в слоте.
     * `targetShipId = null` — снять цель у этого оружия.
     */
    fun combatSetWeaponTarget(
        slotIndex: Int,
        targetShipId: String?,
    ): Result<org.oncraft.combat.model.CombatState>

    /** TD-66: очистить автопилот игрока (отмена waypoint). */
    fun clearAutopilot(): Result<SystemState>

    // === Задача 0.2 (§5.12): остальное, что UI читал через каст ===

    /**
     * Куда двигать автопилот при посадке на объект (ближайшая точка ленд-зоны).
     * `null` — цель не найдена или не является планетой/луной.
     */
    fun nearestLandingPoint(targetId: String): Coordinates?

    /** Дальность связи: можно ли взаимодействовать с целью. */
    fun canInteract(playerShipId: String, targetShipId: String): Boolean

    /** Можно ли сканировать цель (локатор + мощность сканера). */
    fun canScan(playerShipId: String, targetShipId: String): Boolean

    /** Причина запрета сканирования для игрока или `null`, если сканировать можно. */
    fun scanBlockReason(playerShipId: String, targetShipId: String): String?

    /** Подобрать лут. `false` — далеко или лута нет. */
    fun requestPickup(lootId: String, shipId: String): Boolean

    /** Телепорт игрока к объекту (планета/луна) — используется при посадке. */
    fun teleportPlayerTo(targetId: String): Result<SystemState>

    /**
     * Проверить и, если можно, стартовать следующий ход (Auto-continue).
     * `true` — ход запущен.
     */
    fun tryAutoContinueTurn(): Boolean

    /**
     * Реестр NPC-инстансов системы.
     *
     * `null` — сессия без реестра (тесты, восстановление). Нужен UI для того,
     * чтобы показать груз сканируемого корабля: `ShipInstance` не содержит
     * трюма NPC, он живёт в инстансе.
     */
    val instanceRegistry: org.oncraft.world.engine.InstanceRegistry?

    /**
     * Приёмник сообщений о перемещении NPC (прыжок/деспавн).
     *
     * Метод, а не `var` — чтобы UI не мог прочитать чужое замыкание
     * и чтобы абстракция не текла мутабельным полем.
     * `null` — отписаться (уход с экрана системы).
     */
    fun setTransferNoticeSink(sink: ((shipId: String, destination: String?, tick: Long) -> Unit)?)
}

/**
 * Константы, общие для сессии и её потребителей.
 *
 * Живут в `:session-api`, чтобы UI не тянул `:slices-session` ради одного
 * числа (было: `SystemSession.TAKEOFF_TICKS`).
 */
object SessionConstants {
    /**
     * TD-79b-anim: длина визуальной фазы вылета (тиков) — для alpha-проявления.
     *
     * Источник правды один: `SystemSession` берёт значение отсюда.
     */
    const val TAKEOFF_TICKS: Long = 15L
}
