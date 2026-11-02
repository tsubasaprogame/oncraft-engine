package org.oncraft.app.system

import org.oncraft.entity.model.Coordinates
import org.oncraft.event.model.ModuleDestroyedEvent
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.replay.log.CommandExecutor
import org.oncraft.replay.log.CommandPayload
import org.oncraft.replay.model.CommandKind
import org.oncraft.replay.model.LoggedCommand

/**
 * TD-230 Фаза 4: исполнение записанных команд в `SystemSession`.
 *
 * ## Почему отдельный класс, а не метод сессии
 *
 * Диспетчеризация по `CommandKind` — это «знание о формате лога». Сессии
 * оно не нужно: она не должна обрастать ветками на каждый вид команды.
 * Здесь же всё в одном месте: добавили `CommandKind` — добавили ветку,
 * и компилятор напомнит, потому что `when` исчерпывающий.
 *
 * ## Отказоустойчивость
 *
 * Ни одна ветка не бросает: исключение из `applyCommand` или разбор
 * битого payload дают `false`, и реплей продолжает. `when` исчерпывающий
 * без `else` — забытая константа ломает сборку, а не реплей в проде.
 */
internal class SessionCommandExecutor(
    private val session: SystemSession,
) : CommandExecutor {

    override fun execute(command: LoggedCommand): Boolean = try {
        when (command.kind) {
            CommandKind.SHIP_COMMAND -> {
                val cmd = CommandPayload.decode(command.payload, ShipCommand::class.java)
                cmd != null && session.applyCommand(cmd) is org.oncraft.core.errors.Result.Success
            }
            CommandKind.AUTOPILOT_TARGET -> {
                val coords = CommandPayload.decode(command.payload, Coordinates::class.java)
                coords != null &&
                    session.setAutopilotTarget(coords) is org.oncraft.core.errors.Result.Success
            }
            CommandKind.AUTOPILOT_TARGET_BY_ID -> {
                val id = targetIdOf(command.payload)
                id != null &&
                    session.setAutopilotTargetById(id) is org.oncraft.core.errors.Result.Success
            }
            CommandKind.CLEAR_AUTOPILOT ->
                session.clearAutopilot() is org.oncraft.core.errors.Result.Success
            CommandKind.TURN_START ->
                session.startTurn() is org.oncraft.core.errors.Result.Success
            CommandKind.COMBAT_START -> {
                val id = targetIdOf(command.payload, "enemyShipId")
                id != null &&
                    session.startCombat(id) is org.oncraft.core.errors.Result.Success ||
                    session.combatState != null
            }
            CommandKind.COMBAT_END ->
                session.endCombat() is org.oncraft.core.errors.Result.Success ||
                    session.combatState == null
            CommandKind.COMBAT_WAYPOINT -> {
                val coords = CommandPayload.decode(command.payload, Coordinates::class.java)
                coords != null &&
                    session.combatSetWaypoint(coords) is org.oncraft.core.errors.Result.Success
            }
            CommandKind.COMBAT_WAYPOINT_OBJECT -> {
                // Координаты пересчитываются сессией по объекту (с упреждением),
                // поэтому в payload достаточно id.
                val id = targetIdOf(command.payload, "objectId")
                id != null &&
                    session.combatSetWaypointObjectById(id) is org.oncraft.core.errors.Result.Success
            }
            CommandKind.COMBAT_TARGET -> {
                val id = targetIdOf(command.payload, "targetShipId")
                session.combatSetTarget(id) is org.oncraft.core.errors.Result.Success
            }
            CommandKind.WEAPON_TARGET -> {
                val slot = intOf(command.payload, "slotIndex") ?: return false
                val id = targetIdOf(command.payload, "targetShipId")
                session.combatSetWeaponTarget(slot, id) is org.oncraft.core.errors.Result.Success
            }
            CommandKind.WEAPON_TARGETS_CLEAR ->
                session.clearWeaponTargets() is org.oncraft.core.errors.Result.Success
            CommandKind.PAUSE_AFTER_TURN -> {
                session.requestPauseAfterTurn()
                true
            }
            CommandKind.TELEPORT_PLAYER -> {
                val id = targetIdOf(command.payload)
                id != null &&
                    session.teleportPlayerTo(id) is org.oncraft.core.errors.Result.Success
            }
            CommandKind.PICKUP_LOOT -> {
                val lootId = targetIdOf(command.payload, "lootId") ?: return false
                val shipId = targetIdOf(command.payload, "shipId") ?: return false
                session.requestPickup(lootId, shipId)
            }
            // ACTIVITY Фаза 5: квестовые команды обрабатывает не сессия,
            // а `ActivitySlices` — у неё есть `PlayerEngine` и реестр.
            // Здесь они — no-op, и это осознанно: `SessionCommandExecutor`
            // исполняет команды уровня полёта/боя. Возвращаем `true`,
            // чтобы реплей не считал такие записи сбоем: их штатно
            // проиграет другой исполнитель.
            CommandKind.QUEST_INPUT,
            CommandKind.QUEST_CHOICE,
            CommandKind.QUEST_STEP,
            CommandKind.QUEST_ROLL -> true
            CommandKind.MODULE_DESTROYED ->
                CommandPayload.decode(command.payload, ModuleDestroyedEvent::class.java) != null
            CommandKind.ASTEROID_DESTROY -> {
                val id = targetIdOf(command.payload)
                id != null && session.destroyAsteroid(id)
            }
        }
    } catch (e: Exception) {
        // Реплей обязан дойти до конца: потеря одной команды лучше,
        // чем потеря всего результата.
        false
    }

    /** Достать строковое поле из JSON-payload без строгой типизации. */
    private fun targetIdOf(payload: String, field: String = "targetId"): String? {
        val map = CommandPayload.decode(payload, Map::class.java) ?: return null
        val value = map[field] ?: map["enemyShipId"] ?: map["targetShipId"]
        return (value as? String)?.takeIf { it.isNotBlank() }
    }

    /** Достать целое поле из JSON-payload. */
    private fun intOf(payload: String, field: String): Int? {
        val map = CommandPayload.decode(payload, Map::class.java) ?: return null
        return (map[field] as? Number)?.toInt()
    }
}
