package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

/**
 * Base type for all events. All events are immutable DTOs.
 *
 * Field timestampMs — monotonic time (for ordering).
 * eventId — unique id (for idempotency, logs, replay).
 */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "eventType"
)
@JsonSubTypes(
    // Quest
    JsonSubTypes.Type(value = QuestStartedEvent::class, name = "quest.started"),
    JsonSubTypes.Type(value = QuestCompletedEvent::class, name = "quest.completed"),
    JsonSubTypes.Type(value = QuestFailedEvent::class, name = "quest.failed"),
    JsonSubTypes.Type(value = LocationEnteredEvent::class, name = "quest.location_entered"),
        JsonSubTypes.Type(value = TransitionChosenEvent::class, name = "quest.transition_chosen"),
        // ACTIVITY Фаза 6: маркер цели на карте системы.
        JsonSubTypes.Type(value = QuestHintEvent::class, name = "quest.hint"),
    // Player
    JsonSubTypes.Type(value = CreditsChangedEvent::class, name = "player.credits_changed"),
    JsonSubTypes.Type(value = ItemAddedEvent::class, name = "player.item_added"),
    JsonSubTypes.Type(value = ItemRemovedEvent::class, name = "player.item_removed"),
    JsonSubTypes.Type(value = ReputationChangedEvent::class, name = "player.reputation_changed"),
    JsonSubTypes.Type(value = PlayerStateChangedEvent::class, name = "player.state_changed"),
    // Galaxy
    JsonSubTypes.Type(value = SystemJumpedEvent::class, name = "galaxy.system_jumped"),
    JsonSubTypes.Type(value = PlanetLandedEvent::class, name = "galaxy.planet_landed"),
    JsonSubTypes.Type(value = PlanetTookOffEvent::class, name = "galaxy.planet_took_off"),
    JsonSubTypes.Type(value = FacilityEnteredEvent::class, name = "galaxy.facility_entered"),
    JsonSubTypes.Type(value = FacilityLeftEvent::class, name = "galaxy.facility_left"),
    // System
    JsonSubTypes.Type(value = GameSavedEvent::class, name = "system.game_saved"),
    JsonSubTypes.Type(value = GameLoadedEvent::class, name = "system.game_loaded"),
    JsonSubTypes.Type(value = LanguageChangedEvent::class, name = "system.language_changed"),
    JsonSubTypes.Type(value = GameModeChangedEvent::class, name = "system.game_mode_changed"),
    // Activity (TD-21)
    JsonSubTypes.Type(value = ActivityOfferedEvent::class, name = "activity.offered"),
    JsonSubTypes.Type(value = ActivityStartedEvent::class, name = "activity.started"),
    JsonSubTypes.Type(value = ActivityStepCompletedEvent::class, name = "activity.step_completed"),
    JsonSubTypes.Type(value = ActivityCompletedEvent::class, name = "activity.completed"),
    JsonSubTypes.Type(value = ActivityFailedEvent::class, name = "activity.failed"),
    JsonSubTypes.Type(value = ActivityAbandonedEvent::class, name = "activity.abandoned"),
    JsonSubTypes.Type(value = ActivityReadyToTurnInEvent::class, name = "activity.ready_to_turn_in"),
    // UI (TD-21)
    JsonSubTypes.Type(value = UiButtonClickedEvent::class, name = "ui.button_clicked"),
    JsonSubTypes.Type(value = UiScreenOpenedEvent::class, name = "ui.screen_opened"),
    JsonSubTypes.Type(value = UiScreenClosedEvent::class, name = "ui.screen_closed"),
    JsonSubTypes.Type(value = UiSelectionChangedEvent::class, name = "ui.selection_changed"),
    // Movement (TD-21)
    JsonSubTypes.Type(value = AreaEnteredEvent::class, name = "movement.area_entered"),
    JsonSubTypes.Type(value = AreaExitedEvent::class, name = "movement.area_exited"),
    JsonSubTypes.Type(value = ShipApproachedEvent::class, name = "movement.ship_approached"),
    JsonSubTypes.Type(value = ShipStoppedNearEvent::class, name = "movement.ship_stopped_near"),
    JsonSubTypes.Type(value = PlanetApproachedEvent::class, name = "movement.planet_approached"),
    JsonSubTypes.Type(value = LandingStartedEvent::class, name = "movement.landing_started"),
    JsonSubTypes.Type(value = LandingCompletedEvent::class, name = "movement.landing_completed"),
    JsonSubTypes.Type(value = TakeoffStartedEvent::class, name = "movement.takeoff_started"),
    JsonSubTypes.Type(value = TakeoffCompletedEvent::class, name = "movement.takeoff_completed"),
    // UI hover (TD-21)
    JsonSubTypes.Type(value = UiHoveredEvent::class, name = "ui.hovered"),
    // Combat (TD-21)
    JsonSubTypes.Type(value = CombatStartedEvent::class, name = "combat.started"),
    JsonSubTypes.Type(value = CombatEndedEvent::class, name = "combat.ended"),
    JsonSubTypes.Type(value = WeaponFiredEvent::class, name = "combat.weapon_fired"),
    JsonSubTypes.Type(value = ProjectileHitEvent::class, name = "combat.projectile_hit"),
    JsonSubTypes.Type(value = ShieldBrokenEvent::class, name = "combat.shield_broken"),
    JsonSubTypes.Type(value = HullLowEvent::class, name = "combat.hull_low"),
    JsonSubTypes.Type(value = ShipKilledEvent::class, name = "combat.ship_killed"),
    JsonSubTypes.Type(value = ModuleDestroyedEvent::class, name = "combat.module_destroyed"),
    JsonSubTypes.Type(value = EnergyLowEvent::class, name = "combat.energy_low"),
    JsonSubTypes.Type(value = OverdriveActivatedEvent::class, name = "combat.overdrive_activated"),
    JsonSubTypes.Type(value = ModulesWorn::class, name = "modules.worn"),
    // Loot (TD-22c)
    JsonSubTypes.Type(value = LootPickedUpEvent::class, name = "loot.picked_up"),
    // Market (TD-21)
    JsonSubTypes.Type(value = MarketOpenedEvent::class, name = "market.opened"),
    JsonSubTypes.Type(value = PriceViewedEvent::class, name = "market.price_viewed"),
    JsonSubTypes.Type(value = ItemBoughtEvent::class, name = "market.item_bought"),
    JsonSubTypes.Type(value = ItemSoldEvent::class, name = "market.item_sold"),
    JsonSubTypes.Type(value = MarketPriceChangedEvent::class, name = "market.price_changed"),
    // Ship (TD-21)
    JsonSubTypes.Type(value = FuelLowEvent::class, name = "ship.fuel_low"),
    JsonSubTypes.Type(value = FuelPurchasedEvent::class, name = "ship.fuel_purchased"),
    JsonSubTypes.Type(value = ShipRepairedEvent::class, name = "ship.repaired"),
    JsonSubTypes.Type(value = ShipUpgradedEvent::class, name = "ship.upgraded"),
    JsonSubTypes.Type(value = ModuleInstalledEvent::class, name = "ship.module_installed"),
    JsonSubTypes.Type(value = ModuleRemovedEvent::class, name = "ship.module_removed"),
    // Inventory (TD-21)
    JsonSubTypes.Type(value = InventoryFullEvent::class, name = "inventory.full"),
    // Dialogue (TD-21)
    JsonSubTypes.Type(value = DialogueStartedEvent::class, name = "dialogue.started"),
    JsonSubTypes.Type(value = DialogueChoiceMadeEvent::class, name = "dialogue.choice_made"),
    JsonSubTypes.Type(value = DialogueCompletedEvent::class, name = "dialogue.completed"),
    JsonSubTypes.Type(value = NpcRelationChangedEvent::class, name = "dialogue.relation_changed"),
    // NPC (TD-21)
    JsonSubTypes.Type(value = NpcSpawnedEvent::class, name = "npc.spawned"),
    JsonSubTypes.Type(value = NpcDespawnedEvent::class, name = "npc.despawned"),
    JsonSubTypes.Type(value = NpcGreetedPlayerEvent::class, name = "npc.greeted_player"),
    // World (TD-21)
    JsonSubTypes.Type(value = TimeHourPassedEvent::class, name = "world.time_hour_passed"),
    JsonSubTypes.Type(value = TimeDayPassedEvent::class, name = "world.time_day_passed"),
    JsonSubTypes.Type(value = FactionControlChangedEvent::class, name = "world.faction_control_changed"),
    JsonSubTypes.Type(value = SystemDiscoveredEvent::class, name = "world.system_discovered"),
    JsonSubTypes.Type(value = WorldEventOccurredEvent::class, name = "world.event_occurred"),
    // Social (TD-119)
    JsonSubTypes.Type(value = SocialActionAppliedEvent::class, name = "social.action_applied"),
    JsonSubTypes.Type(value = CaughtLyingEvent::class,         name = "social.caught_lying"),
    JsonSubTypes.Type(value = CaughtStealingEvent::class,      name = "social.caught_stealing")
)
sealed interface GameEvent {
    val eventId: String
    val timestampMs: Long
}
