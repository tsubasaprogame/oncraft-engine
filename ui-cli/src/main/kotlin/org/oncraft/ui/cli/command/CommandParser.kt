package org.oncraft.ui.cli.command

import org.oncraft.ui.cli.command.Command.*

/**
 * Parses raw CLI input strings into [Command] objects.
 */
object CommandParser {

    private val TrimmedPattern = Regex("\\s+")

    fun parse(line: String): Command {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return Unknown(line)

        val parts = trimmed.split(TrimmedPattern, limit = 2)
        val command = parts[0].lowercase()
        val arg = parts.getOrNull(1)?.trim()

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
            "turn" -> Turn
            "endturn", "et" -> EndTurn
            "whoami", "who" -> WhoAmI
            "initiative", "init" -> Initiative
            "templates", "tpl" -> Templates
            "events", "ev" -> {
                val n = arg?.toIntOrNull()
                Events(n)
            }
            "blueprints", "bp" -> Blueprints
            else -> Unknown(line)
        }
    }
}
