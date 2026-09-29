package org.oncraft.app.slices.root

import org.oncraft.app.system.SystemSession
import org.oncraft.blueprint.engine.AssetRegistry
import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.event.engine.EventBusHolder
import org.oncraft.event.model.EventBus
import org.oncraft.faction.model.FactionRegistry
import org.oncraft.engine.QuestEngine
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.item.model.ItemResolver
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.mission.engine.MissionRegistry
import org.oncraft.multiplayer.engine.MultiplayerEngine
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.session.api.FlightSession

/**
 * TD-6c: facade на RootSlices. Заменяет ctx.xxx из AppContext.
 *
 * Временная мера — UI не переписывается. Позже — удалить facade,
 * переписать call sites на root.core.xxx напрямую. См. TD-XX.
 */

// Core
val RootSlices.eventBus: EventBus get() = core.eventBus
val RootSlices.eventBusHolder: EventBusHolder get() = core.eventBusHolder

// Content — playerSource/questSource
val RootSlices.questSource get() = content.questSource
val RootSlices.questIndexSource get() = content.questIndexSource
val RootSlices.playerSource get() = content.playerSource
val RootSlices.galaxySource get() = content.galaxySource

// Registry
val RootSlices.templateRegistry: TemplateRegistry get() = registry.template
val RootSlices.factionRegistry: FactionRegistry get() = registry.faction
val RootSlices.blueprintRegistry: BlueprintRegistry get() = registry.blueprint
val RootSlices.missionRegistry: MissionRegistry get() = registry.mission
val RootSlices.dialogueRegistry: DialogueRegistry get() = registry.dialogue
val RootSlices.moduleRegistry: ModuleRegistry get() = registry.module
val RootSlices.assetRegistry: AssetRegistry get() = registry.asset
val RootSlices.activityRegistry: ActivityRegistry get() = registry.activity

// Domain
val RootSlices.missionEngine: MissionEngine get() = domain.missionEngine
val RootSlices.dialogueEngine: DialogueEngine get() = domain.dialogueEngine
val RootSlices.galaxyEngine: GalaxyEngine get() = domain.galaxyEngine
val RootSlices.reputationEngine: ReputationEngine get() = domain.reputationEngine
val RootSlices.itemResolver: ItemResolver get() = domain.itemResolver
val RootSlices.blueprintSpawner: BlueprintSpawner get() = domain.blueprintSpawner
val RootSlices.multiplayerEngine: MultiplayerEngine get() = domain.multiplayerEngine

// Player
val RootSlices.playerEngine: PlayerEngine get() = session.playerEngine
val RootSlices.dialogueActionApplier get() = session.dialogueActionApplier
val RootSlices.playerShipRef: ShipInstance get() = session.playerShipRef
val RootSlices.playerShipId: String get() = session.playerShipId

// Session
val RootSlices.sessionLoader: (String) -> FlightSession? get() = session.sessionLoader
val RootSlices.sessionCache: MutableMap<String, SystemSession> get() = session.sessionCache
val RootSlices.activitySlices get() = session.activitySlices
val RootSlices.gameSeed: Long get() = config.gameSeed

// Domain — questEngine
val RootSlices.questEngine: QuestEngine get() = domain.questEngine

// Config — saveDir
val RootSlices.saveDir: java.nio.file.Path get() = config.saveDir
