package org.oncraft.app.slices.domain

import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.slices.registry.RegistrySlices
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.engine.LootRoller
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.item.model.ItemResolver
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.multiplayer.engine.MultiplayerEngine
import org.oncraft.reputation.engine.ReputationEngine

/**
 * TD-6c: DomainSlices — engines (без UI).
 *
 * Правило: Domain НЕ знает про UI.
 *
 * НЕ входит:
 *  - playerEngine, dialogueActionApplier → PlayerSlices
 *  - questEngine → отложен (требует QuestLoader + formulaFacade)
 */
data class DomainSlices(
    val missionEngine: MissionEngine,
    val dialogueEngine: DialogueEngine,
    val galaxyEngine: GalaxyEngine,
    val reputationEngine: ReputationEngine,
    val itemResolver: ItemResolver,
    val blueprintSpawner: BlueprintSpawner,
    val multiplayerEngine: MultiplayerEngine,
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            registry: RegistrySlices,
        ): DomainSlices {
            val missionEngine = MissionEngine(registry.mission)
            val dialogueEngine = DialogueEngine(registry.dialogue)
            val galaxyEngine = GalaxyEngine(eventBus = core.eventBus)
            val reputationEngine = ReputationEngine()
            val itemResolver = ItemResolver(registry.template)
            val blueprintSpawner = BlueprintSpawner(
                templates = registry.template,
                moduleRegistry = registry.module,
                lootRoller = LootRoller(),
            )
            val multiplayerEngine = MultiplayerEngine(localPlayerId = "local_player")

            return DomainSlices(
                missionEngine = missionEngine,
                dialogueEngine = dialogueEngine,
                galaxyEngine = galaxyEngine,
                reputationEngine = reputationEngine,
                itemResolver = itemResolver,
                blueprintSpawner = blueprintSpawner,
                multiplayerEngine = multiplayerEngine,
            )
        }
    }
}
