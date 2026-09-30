package org.oncraft.app.slices.root

import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.engine.QuestEngine
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.mission.engine.MissionRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.session.api.FlightSession

/**
 * TD-6c: facade на RootSlices. Заменяет ctx.xxx из AppContext.
 *
 * Временная мера — UI не переписывается. Позже — удалить facade,
 * переписать call sites на root.core.xxx напрямую. См. TD-XX.
 *
 * P1 удалено 2026-09-30 (16 ext). P2 удалено 2026-09-30 (8 ext).
 * Осталось 7.
 */

// Registry
val RootSlices.missionRegistry: MissionRegistry get() = registry.mission
val RootSlices.dialogueRegistry: DialogueRegistry get() = registry.dialogue
val RootSlices.moduleRegistry: ModuleRegistry get() = registry.module

// Domain
val RootSlices.missionEngine: MissionEngine get() = domain.missionEngine
val RootSlices.dialogueEngine: DialogueEngine get() = domain.dialogueEngine
val RootSlices.galaxyEngine: GalaxyEngine get() = domain.galaxyEngine
val RootSlices.questEngine: QuestEngine get() = domain.questEngine

// Player
val RootSlices.playerEngine: PlayerEngine get() = session.playerEngine

// Session
val RootSlices.sessionLoader: (String) -> FlightSession? get() = session.sessionLoader
