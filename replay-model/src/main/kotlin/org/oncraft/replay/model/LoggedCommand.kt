package org.oncraft.replay.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-230 Фаза 1: тип записанной команды.
 *
 * `enum`, а не `sealed interface` — требование Jackson (см. AGENTS.md, Rules →
 * Serialization). Новый вид команды = новая константа, а не новый класс:
 * лог должен читаться старыми сборками даже после расширения.
 *
 * **Команды — единственный вход в мутирующий API `SystemSession`.**
 * Если появляется новый метод, меняющий состояние, здесь должна появиться
 * константа, иначе реплей потеряет шаг и разойдётся с реальностью.
 * `MODULE_DESTROYED` — исключение: маркер ожидаемого факта, не мутирующая команда.
 */
enum class CommandKind {
    /** `applyCommand(ShipCommand)` — газ, тормоз, поворот. */
    SHIP_COMMAND,

    /** `setAutopilotTarget` — автопилот в точку. */
    AUTOPILOT_TARGET,

    /** `setAutopilotTargetById` — автопилот к объекту. */
    AUTOPILOT_TARGET_BY_ID,

    /** `clearAutopilot` — сброс автопилота. */
    CLEAR_AUTOPILOT,

    /** `startTurn` — запуск такта. */
    TURN_START,

    /** `startCombat` — вход в бой. */
    COMBAT_START,

    /** `endCombat` — выход из боя. */
    COMBAT_END,

    /** `combatSetWaypoint` — waypoint в бою. */
    COMBAT_WAYPOINT,

    /** `combatSetWaypointObject` — waypoint к движущемуся объекту. */
    COMBAT_WAYPOINT_OBJECT,

    /** `combatSetTarget` — общая цель боя. */
    COMBAT_TARGET,

    /** `combatSetWeaponTarget` — цель конкретному оружию. */
    WEAPON_TARGET,

    /** `clearWeaponTargets` — снять все пер-оружийные наведения. */
    WEAPON_TARGETS_CLEAR,

    /** `requestPauseAfterTurn` — отложенная пауза. */
    PAUSE_AFTER_TURN,

    /** `teleportPlayerTo` — служебный переход (debug/сюжет). */
    TELEPORT_PLAYER,

    /** `requestPickup` — подбор лута. */
    PICKUP_LOOT,

    // ── ACTIVITY Фаза 5: квестовые команды ──
    //
    // До этого лог покрывал только корабль и бой: ни одно действие квеста
    // в реплей не попадало. Следствие было скрытым — реплей квеста
    // расходился с реальностью, и заметить это можно было только по
    // несовпадению финала.

    /** `submitInput` — игрок ввёл значение в `Step.input`. */
    QUEST_INPUT,

    /** `chooseStep` — игрок выбрал `Choice`. */
    QUEST_CHOICE,

    /** Смена текущего шага (включая автопереход по `nextCondition`). */
    QUEST_STEP,

    /** Случайный ролл квеста (будущий `ROLL_RANDOM`). */
    QUEST_ROLL,

    /** Ожидаемый факт разрушения модуля; при реплее не применяет износ повторно. */
    MODULE_DESTROYED,

    /** Доменное решение разрушить астероид и создать осколки по внешнему рецепту. */
    ASTEROID_DESTROY,
}

/**
 * Одна записанная команда (TD-230).
 *
 * @param tick тик состояния **до** применения — точка, из которой команда
 *   должна быть переиграна. Использование `state.tick` до мутации
 *   принципиально: при реплее сначала докручиваем до этого тика, потом применяем.
 * @param sequence монотонный порядковый номер. Два поля времени нужны потому,
 *   что за один тик может прийти несколько команд, и `tick` их не различит.
 *   Сортировка при реплее — **строго по `(tick, sequence)`**, иначе результат
 *   зависит от порядка `Map.values`, что сделало бы реплей недетерминированным.
 * @param playerId кто нажал. Уже сейчас нужен для отладки, а в сети станет
 *   адресом команды.
 * @param payload JSON аргументов команды. Строка, не объект: старые сборки
 *   не падают на неизвестных полях (Jackson `FAIL_ON_UNKNOWN_PROPERTIES = false`).
 */
data class LoggedCommand @JsonCreator constructor(
    @JsonProperty("tick") val tick: Long,
    @JsonProperty("sequence") val sequence: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("kind") val kind: CommandKind,
    @JsonProperty("payload") val payload: String,
)
