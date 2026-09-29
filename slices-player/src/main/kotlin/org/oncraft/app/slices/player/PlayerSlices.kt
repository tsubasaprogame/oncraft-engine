package org.oncraft.app.slices.player

import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.settings.SettingsStore
import org.oncraft.app.slices.content.ContentSlices
import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.slices.domain.DomainSlices
import org.oncraft.app.slices.registry.RegistrySlices
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState

/**
 * TD-6c: PlayerSlices — фабрики сторов.
 *
 * Правило: PlayerSlices — НЕ владелец состояния. Только фабрики.
 * Инстансы PlayerEngine живут в SessionSlices (или PlayerSession).
 *
 * Для MVP — фабрики. Instance создаётся в SessionSlices.load().
 */
data class PlayerSlices(
    val settingsStore: SettingsStore,
    val playerFactory: (playerId: String, initial: PlayerState) -> PlayerEngine,
    val dialogueActionApplierFactory: (PlayerEngine, MissionEngine) -> PlayerDialogueActionApplier,
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            content: ContentSlices,
            registry: RegistrySlices,
            domain: DomainSlices,
        ): PlayerSlices {
            val settingsStore = SettingsStore(config.saveDir.toFile())

            val playerFactory: (String, PlayerState) -> PlayerEngine =
                { playerId, initial -> PlayerEngine(playerId, initial, eventBus = core.eventBus, playerSource = content.playerSource) }

            val dialogueActionApplierFactory: (PlayerEngine, MissionEngine) -> PlayerDialogueActionApplier =
                { playerEngine, missionEngine -> PlayerDialogueActionApplier(playerEngine, missionEngine) }

            return PlayerSlices(
                settingsStore = settingsStore,
                playerFactory = playerFactory,
                dialogueActionApplierFactory = dialogueActionApplierFactory,
            )
        }
    }
}
