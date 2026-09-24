package org.oncraft.ui.cli.command

/**
 * Sealed interface for CLI commands.
 * Each command represents a user action in the quest CLI.
 */
sealed interface Command {
    data class Start(val fileName: String) : Command
    data class Choose(val transitionId: String) : Command
    data object Status : Command
    data object Transitions : Command
    data class Save(val slot: String) : Command
    data class Load(val slot: String) : Command
    data object Help : Command
    data object Quit : Command
    data class Unknown(val raw: String) : Command

    // Galaxy commands
    data object Map : Command
    data class Goto(val target: String) : Command
    data object System : Command
    data class Land(val target: String) : Command
    data object TakeOff : Command
    data class Visit(val target: String) : Command
    data object Leave : Command
    data object ExitContext : Command
    data object PlayerInfo : Command
    data class Lang(val code: String) : Command

    // Multiplayer commands
    data class Mode(val mode: String) : Command
    data object Players : Command
    data object Turn : Command
    data object EndTurn : Command
    data object WhoAmI : Command
    data object Initiative : Command

    // Template commands
    data object Templates : Command

    // Event commands
    data class Events(val limit: Int?) : Command

    // Blueprint commands
    data object Blueprints : Command

    // Flight commands
    data class Thrust(val amount: Double) : Command
    data class Turning(val direction: String, val amount: Double) : Command
    data class TurnDegrees(val degrees: Double) : Command
    data class Autopilot(val targetId: String) : Command
    data class Tick(val count: Int?) : Command
    data class Speed(val scale: Double) : Command
    data class EnterSystem(val systemId: String) : Command

    // Mission commands
    data class Missions(val giverId: String?) : Command
    data class Take(val missionId: String) : Command
    data object QuestLog : Command
    data class CompleteMission(val missionId: String) : Command

    // Dialogue commands
    data class Dialogue(val dialogueId: String, val npcId: String) : Command
    data class DialogueSelect(val choiceId: String) : Command

    // Combat debug commands (TD-20.0b-debug)
    data class CombatStart(val enemyShipId: String) : Command
    data class CombatWaypoint(val x: Int, val y: Int) : Command
    data object CombatReady : Command
    data class CombatResolve(val ticks: Int) : Command
    data object CombatStatus : Command
    data object CombatEnd : Command
}
