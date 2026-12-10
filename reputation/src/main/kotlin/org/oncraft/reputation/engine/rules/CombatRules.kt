package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ProjectileHitEvent
import org.oncraft.event.model.ShipKilledEvent
import org.oncraft.event.model.WeaponFiredEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule

class AttackRule : ReputationRule {
    override val id = "player_attack_npc"
    override fun appliesTo(event: GameEvent) = event is WeaponFiredEvent
    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val fired = event as WeaponFiredEvent
        return personalDelta(fired.shooterId, fired.targetId, context, -5, "player_attack_npc")
    }
}

class DamageRule : ReputationRule {
    override val id = "player_damage_npc"
    override fun appliesTo(event: GameEvent) = event is ProjectileHitEvent
    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val hit = event as ProjectileHitEvent
        return personalDelta(hit.shooterId, hit.targetId, context, -10, "player_damage_npc")
    }
}

class KillRule : ReputationRule {
    override val id = "player_kill_npc"
    override fun appliesTo(event: GameEvent) = event is ShipKilledEvent
    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val killed = event as ShipKilledEvent
        return personalDelta(killed.shooterId, killed.targetId, context, -30, "player_kill_npc")
    }
}

private fun personalDelta(
    actorId: String,
    targetId: String,
    context: ReputationContext,
    amount: Int,
    reason: String,
): ReputationDelta =
    if (actorId == context.playerId && actorId != targetId) ReputationDelta(mapOf(targetId to amount), reason)
    else ReputationDelta.EMPTY
