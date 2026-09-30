package org.oncraft.app.slices.root

import org.oncraft.activity.model.ActivityRegistry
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
 * P1 удалено 2026-09-30 (16 ext). Осталось 15.
 */

// Content — playerSource/questSource
val RootSlices.questSource get() = content.questSource
val RootSlices.questIndexSource get() = content.questIndexSource
val RootSlices.galaxySource get() = content.galaxySource

// Registry
val RootSlices.missionRegistry: MissionRegistry get() = registry.mission
val RootSlices.dialogueRegistry: DialogueRegistry get() = registry.dialogue
val RootSlices.moduleRegistry: ModuleRegistry get() = registry.module
val RootSlices.activityRegistry: ActivityRegistry get() = registry.activity

// Domain
val RootSlices.missionEngine: MissionEngine get() = domain.missionEngine
val RootSlices.dialogueEngine: DialogueEngine get() = domain.dialogueEngine
val RootSlices.galaxyEngine: GalaxyEngine get() = domain.galaxyEngine
val RootSlices.questEngine: QuestEngine get() = domain.questEngine

// Player
val RootSlices.playerEngine: PlayerEngine get() = session.playerEngine
val RootSlices.dialogueActionApplier get() = session.dialogueActionApplier

// Session
val RootSlices.sessionLoader: (String) -> FlightSession? get() = session.sessionLoader
val RootSlices.activitySlices get() = session.activitySlices
