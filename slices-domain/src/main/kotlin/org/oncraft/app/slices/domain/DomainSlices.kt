package org.oncraft.app.slices.domain

import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.slices.registry.RegistrySlices
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.engine.LootRoller
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.engine.QuestEngine
import org.oncraft.engine.action.QuestActionRegistry
import org.oncraft.engine.loader.QuestLoader
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.item.model.ItemResolver
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.multiplayer.engine.MultiplayerEngine
import org.oncraft.quest.model.Quest
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.reputation.engine.rules.AttackRule
import org.oncraft.reputation.engine.rules.DamageRule
import org.oncraft.reputation.engine.rules.KillRule
import org.oncraft.reputation.engine.rules.TradeRule

/**
 * TD-6c: DomainSlices — engines (без UI).
 *
 * Правило: Domain НЕ знает про UI.
 */
data class DomainSlices(
    val missionEngine: MissionEngine,
    val dialogueEngine: DialogueEngine,
    val galaxyEngine: GalaxyEngine,
    val reputationEngine: ReputationEngine,
    val itemResolver: ItemResolver,
    val blueprintSpawner: BlueprintSpawner,
    val multiplayerEngine: MultiplayerEngine,
    val questEngine: QuestEngine,
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            registry: RegistrySlices,
            actionRegistry: QuestActionRegistry,
            formulaFacade: (String, FormulaContext) -> Value,
        ): DomainSlices {
            val missionEngine = MissionEngine(registry.mission)
            val dialogueEngine = DialogueEngine(registry.dialogue, eventBus = core.eventBus)
            val galaxyEngine = GalaxyEngine(eventBus = core.eventBus)
            val reputationEngine = ReputationEngine().apply {
                register(AttackRule())
                register(DamageRule())
                register(KillRule())
                register(TradeRule())
            }
            val itemResolver = ItemResolver(registry.template)
            val blueprintSpawner = BlueprintSpawner(
                templates = registry.template,
                moduleRegistry = registry.module,
                lootRoller = LootRoller(),
            )
            val multiplayerEngine = MultiplayerEngine(localPlayerId = "local_player")

            val questLoader = object : QuestLoader {
                override suspend fun load(id: String): Result<Quest> =
                    Result.Failure(OnCraftError.SourceError("QuestLoader stub: $id"))
            }
            val questEngine = QuestEngine(
                loader = questLoader,
                registry = actionRegistry,
                formulaFacade = formulaFacade,
                eventBus = core.eventBus,
            )

            return DomainSlices(
                missionEngine = missionEngine,
                dialogueEngine = dialogueEngine,
                galaxyEngine = galaxyEngine,
                reputationEngine = reputationEngine,
                itemResolver = itemResolver,
                blueprintSpawner = blueprintSpawner,
                multiplayerEngine = multiplayerEngine,
                questEngine = questEngine,
            )
        }
    }
}
