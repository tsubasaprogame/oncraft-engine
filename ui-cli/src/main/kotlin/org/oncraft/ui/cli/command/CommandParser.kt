package org.oncraft.ui.cli.command

import org.oncraft.ui.cli.command.Command.*
import org.oncraft.ui.cli.command.Command.Turning

/**
 * Parses raw CLI input strings into [Command] objects.
 */
object CommandParser {

    private val TrimmedPattern = Regex("\\s+")

    private fun parseDialogueCommand(target: String): Command {
        // Format: "dialogue_id npc_id" or just "dialogue_id"
        val parts = target.split(TrimmedPattern, limit = 2)
        val dialogueId = parts[0]
        val npcId = parts.getOrNull(1) ?: dialogueId
        return Dialogue(dialogueId, npcId)
    }

    fun parse(line: String): Command {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return Unknown(line)

        val parts = trimmed.split(TrimmedPattern, limit = 2)
        val command = parts[0].lowercase()
        val arg = parts.getOrNull(1)?.trim()

        // Flight commands MUST come before multiplayer (same prefix "turn")
        if (command == "turn") {
            // turn <dir> <amount> -> flight
            if (arg != null) {
                val turnParts = arg.split(" ")
                if (turnParts.size == 2) {
                    val dir = turnParts[0].lowercase()
                    val amount = turnParts[1].toDoubleOrNull()
                    if (dir in listOf("left", "right") && amount != null) {
                        return Turning(dir, amount.coerceIn(0.0, 1.0))
                    }
                }
            }
            // turn <degrees> -> flight
            if (arg != null) {
                val degrees = arg.toDoubleOrNull()
                if (degrees != null) {
                    return TurnDegrees(degrees)
                }
            }
            // turn без аргументов -> multiplayer
            return Command.Turn
        }

        return when (command) {
            "start" -> {
                val fileName = arg ?: return Unknown(line)
                if (fileName.isBlank()) Unknown(line) else Start(fileName)
            }
            "choose", "c" -> {
                val transitionId = arg ?: return Unknown(line)
                if (transitionId.isBlank()) Unknown(line) else Choose(transitionId)
            }
            "status", "s" -> Status
            "transitions", "t" -> Transitions
            "save" -> Save(arg ?: "default")
            "load" -> Load(arg ?: "default")
            "help", "?" -> Help
            "map", "m" -> Map
            "goto", "g" -> {
                val target = arg ?: return Unknown(line)
                if (target.isBlank()) Unknown(line) else Goto(target)
            }
            "system", "sys" -> System
            "land" -> {
                val target = arg ?: return Unknown(line)
                if (target.isBlank()) Unknown(line) else Land(target)
            }
            "takeoff", "liftoff" -> TakeOff
            "visit", "v" -> {
                val target = arg ?: return Unknown(line)
                if (target.isBlank()) Unknown(line) else Visit(target)
            }
            "leave", "back" -> Leave
            "quit", "q" -> Quit
            "exit" -> ExitContext
            "player", "p" -> PlayerInfo
            "inventory", "inv", "credits" -> PlayerInfo
            "lang" -> {
                val code = arg ?: return Unknown(line)
                if (code.isBlank()) Unknown(line) else Lang(code.lowercase())
            }
            "mode" -> {
                val m = arg ?: return Unknown(line)
                if (m.isBlank()) Unknown(line) else Mode(m.lowercase())
            }
            "players", "pl" -> Players
            "endturn", "et" -> EndTurn
            "whoami", "who" -> WhoAmI
            "initiative", "init" -> Initiative
            "templates", "tpl" -> Templates
            "events", "ev" -> {
                val n = arg?.toIntOrNull()
                Events(n)
            }
            "blueprints", "bp" -> Blueprints
            // Flight commands (turn handled above before multiplayer)
            "thrust", "th" -> {
                val n = arg?.toDoubleOrNull() ?: return Unknown(line)
                if (n < 0.0) Unknown(line) else Thrust(n)
            }
            "autopilot", "ap" -> {
                val target = arg ?: return Unknown(line)
                if (target.isBlank()) Unknown(line) else Autopilot(target)
            }
            "tick" -> Tick(arg?.toIntOrNull())
            "speed" -> {
                val raw = arg?.removeSuffix("x") ?: return Unknown(line)
                val scale = raw.toDoubleOrNull() ?: return Unknown(line)
                if (scale <= 0.0) Unknown(line) else Speed(scale)
            }
            "enter", "fly" -> {
                val systemId = arg ?: return Unknown(line)
                if (systemId.isBlank()) Unknown(line) else EnterSystem(systemId)
            }
            "missions", "ms" -> Missions(arg)
            "take" -> {
                val id = arg ?: return Unknown(line)
                if (id.isBlank()) Unknown(line) else Take(id)
            }
            "questlog", "ql" -> QuestLog
            "complete" -> {
                val id = arg ?: return Unknown(line)
                if (id.isBlank()) Unknown(line) else CompleteMission(id)
            }
            // Dialogue commands
            "dialogue", "dlg" -> {
                val target = arg ?: return Unknown(line)
                if (target.isBlank()) Unknown(line) else parseDialogueCommand(target)
            }
            "select", "s" -> {
                val choiceId = arg ?: return Unknown(line)
                if (choiceId.isBlank()) Unknown(line) else DialogueSelect(choiceId)
            }
            // Combat debug commands (TD-20.0b-debug)
            "combat.start" -> {
                val enemyId = arg ?: return Unknown(line)
                if (enemyId.isBlank()) Unknown(line) else CombatStart(enemyId.trim())
            }
            "combat.waypoint" -> {
                val a = arg ?: return Unknown(line)
                val parts = a.trim().split(TrimmedPattern)
                if (parts.size != 2) return Unknown(line)
                val x = parts[0].toIntOrNull() ?: return Unknown(line)
                val y = parts[1].toIntOrNull() ?: return Unknown(line)
                CombatWaypoint(x, y)
            }
            "combat.ready" -> CombatReady
            "combat.resolve" -> {
                val ticks = arg?.toIntOrNull() ?: 90
                CombatResolve(ticks)
            }
            "combat.status" -> CombatStatus
            "combat.end" -> CombatEnd
            else -> Unknown(line)
        }
    }
}
