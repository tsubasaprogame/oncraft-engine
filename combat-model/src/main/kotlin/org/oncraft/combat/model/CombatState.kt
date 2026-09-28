package org.oncraft.combat.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.TickConfig

/**
 * Состояние боя.
 *
 * Combat надстраивается над SystemState — та же симуляция.
 * Фаза RESOLVING длится combatTickSeconds x TickConfig.LOGIC_HZ тиков.
 */
data class CombatState(
    @JsonProperty("systemState") val systemState: SystemState,
    @JsonProperty("phase") val phase: CombatPhase = CombatPhase.IDLE,
    @JsonProperty("turnNumber") val turnNumber: Int = 0,
    @JsonProperty("combatTickSeconds") val combatTickSeconds: Double = 3.0,
    @JsonProperty("tickRemaining") val tickRemaining: Int = 0,
    @JsonProperty("plans") val plans: Map<String, CombatPlan> = emptyMap(),
    @JsonProperty("lastShots") val lastShots: List<Shot> = emptyList(),
    @JsonProperty("lastAttackers") val lastAttackers: Map<String, String> = emptyMap()
) {
    init {
        require(combatTickSeconds > 0.0) {
            "combatTickSeconds must be > 0, got $combatTickSeconds"
        }
        require(turnNumber >= 0) { "turnNumber must be >= 0, got $turnNumber" }
        require(tickRemaining >= 0) { "tickRemaining must be >= 0, got $tickRemaining" }
    }

    @get:JsonIgnore
    val resolutionTicksTotal: Int
        get() = (combatTickSeconds * TickConfig.LOGIC_HZ).toInt()

    @get:JsonIgnore
    val isIdle: Boolean get() = phase == CombatPhase.IDLE

    @get:JsonIgnore
    val isPlanning: Boolean get() = phase == CombatPhase.PLANNING

    @get:JsonIgnore
    val isResolving: Boolean get() = phase == CombatPhase.RESOLVING

    fun planFor(playerId: String): CombatPlan =
        plans[playerId] ?: CombatPlan(playerId)

    fun withPlan(plan: CombatPlan): CombatState =
        copy(plans = plans + (plan.playerId to plan))

    fun allReady(playerIds: Set<String>): Boolean =
        playerIds.isNotEmpty() && playerIds.all { plans[it]?.ready == true }

    fun withPhase(newPhase: CombatPhase): CombatState = copy(phase = newPhase)

    fun withSystemState(newState: SystemState): CombatState =
        copy(systemState = newState)

    fun withLastShots(shots: List<Shot>): CombatState =
        copy(lastShots = shots)

    fun clearShots(): CombatState =
        copy(lastShots = emptyList())

    fun withLastAttacker(targetId: String, attackerId: String): CombatState =
        copy(lastAttackers = lastAttackers + (targetId to attackerId))
}