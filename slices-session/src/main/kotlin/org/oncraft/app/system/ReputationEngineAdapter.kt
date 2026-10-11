package org.oncraft.app.system

import org.oncraft.event.model.EventBus
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ProjectileHitEvent
import org.oncraft.event.model.WeaponFiredEvent
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.reputation.engine.rules.ProjectileHitRule
import org.oncraft.reputation.engine.rules.WeaponFiredRule
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.WitnessRef
import org.oncraft.system.state.SystemState
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation

/**
 * Интеграционный слой: EventBus → ReputationEngine → InstanceRegistry.
 *
 * Подписывается на combat events (WeaponFiredEvent, ProjectileHitEvent),
 * resolve shooter/target faction из SystemState,
 * получает witnesses из InstanceRegistry (только NPC в той же системе),
 * применяет deltas обратно в InstanceRegistry.
 *
 * ReputationEngine остаётся чистым — не знает про EventBus/InstanceRegistry.
 * Witness resolution — здесь.
 *
 * Event structure:
 * - WeaponFiredEvent/shooterId, targetId, systemId (добавлен в 3e-1).
 * - ProjectileHitEvent/shooterId, targetId, systemId (добавлен в 3e-1).
 */
class ReputationEngineAdapter(
    private val engine: ReputationEngine,
    private val eventBus: EventBus,
    private val instanceRegistry: InstanceRegistry,
    private val systemStateProvider: (systemId: String) -> SystemState?
) {

    init {
        // Register rules
        engine.register(WeaponFiredRule())
        engine.register(ProjectileHitRule())

        // Subscribe to combat events
        eventBus.subscribe("combat.weapon_fired") { event ->
            if (event is WeaponFiredEvent) {
                handleWeaponFired(event)
            }
        }

        eventBus.subscribe("combat.projectile_hit") { event ->
            if (event is ProjectileHitEvent) {
                handleProjectileHit(event)
            }
        }
    }

    /**
     * Обработать WeaponFiredEvent:
     * 1. Resolve shooter/target faction из SystemState.
     * 2. Получить witnesses из InstanceRegistry (NPC в той же системе).
     * 3. Вызвать engine.process() с witnesses.
     * 4. Применить deltas к InstanceRegistry.
     */
    private fun handleWeaponFired(event: WeaponFiredEvent) {
        val systemId = event.systemId
        if (systemId.isEmpty()) return

        val systemState = systemStateProvider(systemId) ?: return

        val shooterFaction = resolveFaction(event.shooterId, systemState)
        val targetFaction = resolveFaction(event.targetId, systemState)

        // Если не удалось resolve faction — пропускаем.
        if (shooterFaction == null || targetFaction == null) return

        val witnesses = resolveWitnesses(event, systemId, shooterFaction, targetFaction)

        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = systemState.tick,
            playerId = "local_player",
            shooterFaction = shooterFaction,
            targetFaction = targetFaction,
            witnesses = witnesses
        )

        val deltas = engine.process(event, context)
        applyDeltas(deltas)
    }

    /**
     * Обработать ProjectileHitEvent (аналогично WeaponFired, но другая delta).
     */
    private fun handleProjectileHit(event: ProjectileHitEvent) {
        val systemId = event.systemId
        if (systemId.isEmpty()) return

        val systemState = systemStateProvider(systemId) ?: return

        val shooterFaction = resolveFaction(event.shooterId, systemState)
        val targetFaction = resolveFaction(event.targetId, systemState)

        if (shooterFaction == null || targetFaction == null) return

        val witnesses = resolveWitnesses(event, systemId, shooterFaction, targetFaction)

        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = systemState.tick,
            playerId = "local_player",
            shooterFaction = shooterFaction,
            targetFaction = targetFaction,
            witnesses = witnesses
        )

        val deltas = engine.process(event, context)
        applyDeltas(deltas)
    }

    /**
     * Resolve faction для shipId из SystemState.
     * Если ship не найден — null.
     */
    private fun resolveFaction(shipId: String, systemState: SystemState): String? {
        return systemState.findShip(shipId)?.faction
    }

    /**
     * Resolve witnesses: все NPC в той же системе, кроме shooter и target.
     *
     * Witness system: только NPC, которые физически находятся в системе,
     * где произошло событие. NPC в других системах — не свидетели.
     *
     * Дополнительно: только witnesses той же фракции, что target.
     * Пират стреляет в торговца (merchants) → пираты-merchants в системе получают -1.
     */
    private fun resolveWitnesses(
        event: GameEvent,
        systemId: String,
        shooterFaction: String,
        targetFaction: String
    ): List<WitnessRef> {
        // Skip: внутрифракционный конфликт — нет смысла в witnesses.
        if (shooterFaction == targetFaction) return emptyList()

        return instanceRegistry.all()
            .filter { it.isAlive }
            .filter { it.location is InstanceLocation.InSystem }
            .filter { (it.location as InstanceLocation.InSystem).systemId == systemId }
            .filter { it.instanceId != event.shooterId() && it.instanceId != event.targetId() }
            .map { WitnessRef(it.instanceId, it.factionId ?: "unknown") }
    }

    /**
     * Применить ReputationDelta к InstanceRegistry.
     * Для каждого actorId → delta: обновить relations (personal reputation).
     *
     * TODO (3e-2): factionOpinions — отдельное поле в PersistentInstance.
     * Сейчас: пишем в relations (personal), что является partial implementation.
     * factionOpinions будет заполнен отдельной под-фазой.
     */
    private fun applyDeltas(deltas: List<ReputationDelta>) {
        for (delta in deltas) {
            if (delta.isEmpty()) continue

            for ((actorId, change) in delta.changes) {
                val instance = instanceRegistry.byId(actorId) ?: continue
                val currentRelation = instance.relationFor(actorId)
                val oldReputation = currentRelation.reputation
                val newReputation = (oldReputation + change).coerceIn(-100, 100)

                if (newReputation != oldReputation) {
                    val updatedRelation = currentRelation
                        .adjusted(change)
                        .withInteraction(instance.lastSimulatedTick)
                    val updatedInstance = instance.withRelation(updatedRelation)
                    instanceRegistry.update(updatedInstance)
                }
            }
        }
    }

    /**
     * Extension helper: получить shooterId из события.
     */
    private fun GameEvent.shooterId(): String {
        return when (this) {
            is WeaponFiredEvent -> shooterId
            is ProjectileHitEvent -> shooterId
            else -> ""
        }
    }

    /**
     * Extension helper: получить targetId из события.
     */
    private fun GameEvent.targetId(): String {
        return when (this) {
            is WeaponFiredEvent -> targetId
            is ProjectileHitEvent -> targetId
            else -> ""
        }
    }
}
