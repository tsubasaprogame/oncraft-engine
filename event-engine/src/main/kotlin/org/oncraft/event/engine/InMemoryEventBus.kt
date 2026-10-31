package org.oncraft.event.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent

class InMemoryEventBus(
    private val store: InMemoryEventStore? = null
) : EventBus {

    private data class Subscriber(
        val filterTypeName: String?,
        val listener: EventListener
    )

    private val subscribers = mutableListOf<Subscriber>()

    override fun publish(event: GameEvent): Result<Unit> {
        val typeName = eventTypeName(event)
        val snapshot = subscribers.toList()
        for (sub in snapshot) {
            if (sub.filterTypeName == null || sub.filterTypeName == typeName) {
                try {
                    sub.listener.onEvent(event)
                } catch (e: Exception) {
                    return Result.Failure(
                        OnCraftError.EventDeliveryFailed(
                            "Listener failed on ${typeName}: ${e.message}", e
                        )
                    )
                }
            }
        }
        // AUTO-APPEND to store (after subscribers, so even on failure we keep events)
        store?.append(event)
        return Result.Success(Unit)
    }

    override fun subscribe(listener: EventListener): () -> Unit {
        val sub = Subscriber(null, listener)
        subscribers += sub
        return { subscribers.remove(sub) }
    }

    override fun subscribe(typeName: String, listener: EventListener): () -> Unit {
        val sub = Subscriber(typeName, listener)
        subscribers += sub
        return { subscribers.remove(sub) }
    }

    override fun subscriberCount(): Int = subscribers.size

    override fun clear() {
        subscribers.clear()
    }

    private fun eventTypeName(event: GameEvent): String = when (event) {
        is org.oncraft.event.model.QuestStartedEvent -> "quest.started"
        is org.oncraft.event.model.QuestCompletedEvent -> "quest.completed"
        is org.oncraft.event.model.QuestFailedEvent -> "quest.failed"
        is org.oncraft.event.model.LocationEnteredEvent -> "quest.location_entered"
        is org.oncraft.event.model.TransitionChosenEvent -> "quest.transition_chosen"
        is org.oncraft.event.model.CreditsChangedEvent -> "player.credits_changed"
        is org.oncraft.event.model.ItemAddedEvent -> "player.item_added"
        is org.oncraft.event.model.ItemRemovedEvent -> "player.item_removed"
        is org.oncraft.event.model.ReputationChangedEvent -> "player.reputation_changed"
        is org.oncraft.event.model.SystemJumpedEvent -> "galaxy.system_jumped"
        is org.oncraft.event.model.PlanetLandedEvent -> "galaxy.planet_landed"
        is org.oncraft.event.model.PlanetTookOffEvent -> "galaxy.planet_took_off"
        is org.oncraft.event.model.FacilityEnteredEvent -> "galaxy.facility_entered"
        is org.oncraft.event.model.FacilityLeftEvent -> "galaxy.facility_left"
        is org.oncraft.event.model.GameSavedEvent -> "system.game_saved"
        is org.oncraft.event.model.GameLoadedEvent -> "system.game_loaded"
        is org.oncraft.event.model.LanguageChangedEvent -> "system.language_changed"
        is org.oncraft.event.model.GameModeChangedEvent -> "system.game_mode_changed"
        // Activity (TD-21)
        is org.oncraft.event.model.ActivityOfferedEvent -> "activity.offered"
        is org.oncraft.event.model.ActivityStartedEvent -> "activity.started"
        is org.oncraft.event.model.ActivityStepCompletedEvent -> "activity.step_completed"
        is org.oncraft.event.model.ActivityCompletedEvent -> "activity.completed"
        is org.oncraft.event.model.ActivityFailedEvent -> "activity.failed"
        is org.oncraft.event.model.ActivityAbandonedEvent -> "activity.abandoned"
        is org.oncraft.event.model.CombatStartedEvent -> "combat.started"
        is org.oncraft.event.model.CombatEndedEvent -> "combat.ended"
        is org.oncraft.event.model.WeaponFiredEvent -> "combat.weapon_fired"
        is org.oncraft.event.model.ProjectileHitEvent -> "combat.projectile_hit"
        is org.oncraft.event.model.ShieldBrokenEvent -> "combat.shield_broken"
        is org.oncraft.event.model.HullLowEvent -> "combat.hull_low"
        is org.oncraft.event.model.ShipKilledEvent -> "combat.ship_killed"
        is org.oncraft.event.model.ModuleDestroyedEvent -> "combat.module_destroyed"
        is org.oncraft.event.model.EnergyLowEvent -> "combat.energy_low"
        is org.oncraft.event.model.OverdriveActivatedEvent -> "combat.overdrive_activated"
        is org.oncraft.event.model.ModulesWorn -> "modules.worn"
        // Social (TD-119)
        is org.oncraft.event.model.SocialActionAppliedEvent -> "social.action_applied"
        is org.oncraft.event.model.CaughtLyingEvent         -> "social.caught_lying"
        is org.oncraft.event.model.CaughtStealingEvent      -> "social.caught_stealing"
        else -> "unknown"
    }
}
