package org.oncraft.ui.cli

import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.combat.engine.CombatSession
import org.oncraft.dialogue.engine.DialogueActionApplier
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.event.engine.EventBusHolder
import org.oncraft.faction.model.FactionRegistry
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxySource
import org.oncraft.i18n.Messages
import org.oncraft.i18n.MessagesRegistry
import org.oncraft.item.model.ItemResolver
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.mission.engine.MissionRegistry
import org.oncraft.mission.model.Mission
import org.oncraft.multiplayer.engine.MultiplayerEngineAPI
import org.oncraft.player.engine.PlayerEngineAPI
import org.oncraft.player.model.PlayerSource
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestEngineAPI
import org.oncraft.quest.model.QuestSource
import org.oncraft.quest.model.Transition
import org.oncraft.save.model.GameSaveService
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.ui.cli.output.QuestRenderer
import org.oncraft.session.api.FlightSession

/**
 * Общий контекст CLI. Все handlers получают доступ к зависимостям и state
 * через этот объект. Помогает декомпозировать QuestCli (TD-6).
 *
 * МИГРАЦИЯ: постепенно. Сначала создаётся объект, потом поля QuestCli
 * заменяются на ctx.field. До полной миграции оба должны существовать.
 */
class CliContext(
    // === Immutable dependencies ===
    val engine: QuestEngineAPI,
    val questSource: QuestSource,
    val galaxyEngine: GalaxyEngineAPI?,
    val galaxySource: GalaxySource?,
    val playerEngine: PlayerEngineAPI?,
    val multiplayerEngine: MultiplayerEngineAPI?,
    val templateRegistry: TemplateRegistry?,
    val itemResolver: ItemResolver?,
    val eventBusHolder: EventBusHolder?,
    val blueprintRegistry: BlueprintRegistry?,
    val blueprintSpawner: BlueprintSpawner?,
    val missionEngine: MissionEngine?,
    val missionRegistry: MissionRegistry?,
    val dialogueEngine: DialogueEngine?,
    val dialogueRegistry: DialogueRegistry?,
    val dialogueActionApplier: DialogueActionApplier?,
    val playerSource: PlayerSource?,
    val factionRegistry: FactionRegistry?,
    val renderer: QuestRenderer,
    val sessionLoader: ((String) -> FlightSession?)?
) {
    // === Mutable state ===
    var gameSaveService: GameSaveService? = null
    var currentLocale: String = "en"
    var messages: Messages = MessagesRegistry.forLocale(currentLocale)
    var currentQuestFile: String? = null
    var currentGalaxyFile: String? = null
    var lastAvailableTransitions: List<Transition> = emptyList()
    var lastAvailableMissions: List<Mission> = emptyList()
    var currentQuest: Quest? = null
    var currentGalaxy: Galaxy? = null
    var systemSession: FlightSession? = null
    var combatSession: CombatSession? = null
    var currentDialogueSessionId: String? = null
    var currentDialogueId: String? = null
}
