package org.oncraft.app.slices.domain

import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.slices.registry.RegistrySlices
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.engine.LootRoller
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.item.model.ItemResolver
import org.oncraft.multiplayer.engine.MultiplayerEngine

/**
 * TD-6c: DomainSlices — engines (без UI).
 *
 * Правило: Domain НЕ знает про UI.
 * 
 * Удалено: missionEngine, questEngine (переход на Activity system).
 */
data class DomainSlices(
    val dialogueEngine: DialogueEngine,
    val galaxyEngine: GalaxyEngine,
    val itemResolver: ItemResolver,
    val blueprintSpawner: BlueprintSpawner,
    val multiplayerEngine: MultiplayerEngine,
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            /**
             * ACTIVITY Фаза 4b: единственный источник идентификатора игрока.
             *
             * Все остальные слайсы берут его отсюда через
             * `multiplayerEngine.localPlayerId`, а не пишут литерал.
             */
            localPlayerId: String = "local_player",
            registry: RegistrySlices,
        ): DomainSlices {
            val dialogueEngine = DialogueEngine(registry.dialogue, eventBus = core.eventBus)
            val galaxyEngine = GalaxyEngine(eventBus = core.eventBus)
            val itemResolver = ItemResolver(registry.template)
            val blueprintSpawner = BlueprintSpawner(
                templates = registry.template,
                moduleRegistry = registry.module,
                hullRegistry = registry.hull,
                lootRoller = LootRoller(),
            )
            val multiplayerEngine = MultiplayerEngine(localPlayerId = localPlayerId)

            return DomainSlices(
                dialogueEngine = dialogueEngine,
                galaxyEngine = galaxyEngine,
                itemResolver = itemResolver,
                blueprintSpawner = blueprintSpawner,
                multiplayerEngine = multiplayerEngine,
            )
        }
    }
}
