package org.oncraft.app.system

import org.oncraft.event.model.BetrayalEvent
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ProjectileHitEvent
import org.oncraft.event.model.ShipKilledEvent
import org.oncraft.event.model.TradeCompletedEvent
import org.oncraft.event.model.WeaponFiredEvent
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.reputation.engine.rules.BetrayalRule
import org.oncraft.reputation.engine.rules.ProjectileHitRule
import org.oncraft.reputation.engine.rules.ShipKilledRule
import org.oncraft.reputation.engine.rules.TradeWitnessRule
import org.oncraft.reputation.engine.rules.WeaponFiredRule
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationThresholds
import org.oncraft.reputation.model.WitnessRef
import org.oncraft.system.state.SystemState
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation

/**
 * Интеграционный слой: EventBus → ReputationEngine → InstanceRegistry.
 *
 * Подписывается на combat events (WeaponFiredEvent, ProjectileHitEvent, ShipKilledEvent)
 * и market events (TradeCompletedEvent),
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
 * - ShipKilledEvent/shooterId, targetId, targetFaction, systemId (был, дополнен в 3e-2).
 * - TradeCompletedEvent/playerId, marketFaction, systemId, type, templateId, qty (добавлен в 3e-3).
 * - BetrayalEvent/attackerId, victimId, faction, systemId (добавлен в 3e-4).
 */
class ReputationEngineAdapter(
    private val engine: ReputationEngine,
    private val eventBus: EventBus,
    private val instanceRegistry: InstanceRegistry,
    private val systemStateProvider: (systemId: String) -> SystemState?,
    /**
     * Куда писать штрафы/награды фракций игрока.
     *
     * `PlayerState.reputation` — единственный источник истины о том, как
     * относятся к игроку фракции. Раньше адаптер писал только в relations
     * NPC (`InstanceRegistry`), и репутация игрока оставалась пустой —
     * поэтому AI не мог отличить врага от нейтрала.
     *
     * `null` — допустимо (тесты без игрока): тогда пишем только в registry.
     */
    private val playerReputationSink: ((factionId: String, delta: Int) -> Unit)? = null,
    /**
     * ACTIVITY Фаза 4b: идентификатор локального игрока.
     *
     * Раньше литерал `"local_player"` стоял в четырёх событиях этого
     * адаптера. В коопе это дало бы события от чужого имени.
     */
    private val playerId: String = "local_player",
) : AutoCloseable {

    private val unsubscribers = mutableListOf<() -> Unit>()

    init {
        // Register rules
        engine.register(WeaponFiredRule())
        engine.register(ProjectileHitRule())
        engine.register(ShipKilledRule())
        engine.register(TradeWitnessRule())
        engine.register(BetrayalRule())

        // Subscribe to combat events
        unsubscribers.add(eventBus.subscribe("combat.weapon_fired") { event ->
            if (event is WeaponFiredEvent) {
                handleWeaponFired(event)
            }
        })

        unsubscribers.add(eventBus.subscribe("combat.projectile_hit") { event ->
            if (event is ProjectileHitEvent) {
                handleProjectileHit(event)
            }
        })

        unsubscribers.add(eventBus.subscribe("combat.ship_killed") { event ->
            if (event is ShipKilledEvent) {
                handleShipKilled(event)
            }
        })

        unsubscribers.add(eventBus.subscribe("combat.betrayal") { event ->
            if (event is BetrayalEvent) {
                handleBetrayal(event)
            }
        })

        // Subscribe to market events
        unsubscribers.add(eventBus.subscribe("market.trade_completed") { event ->
            if (event is TradeCompletedEvent) {
                handleTradeCompleted(event)
            }
        })
    }

    override fun close() {
        unsubscribers.forEach { it() }
        unsubscribers.clear()
    }

    /**
     * Обработать WeaponFiredEvent:
     * 1. Resolve shooter/target faction из SystemState.
     * 2. Если same-faction → опубликовать BetrayalEvent.
     * 3. Получить witnesses из InstanceRegistry (NPC в той же системе).
     * 4. Вызвать engine.process() с witnesses.
     * 5. Применить deltas к InstanceRegistry.
     */
    private fun handleWeaponFired(event: WeaponFiredEvent) {
        val systemId = event.systemId
        if (systemId.isEmpty()) return

        val systemState = systemStateProvider(systemId) ?: return

        val shooterFaction = resolveFaction(event.shooterId, systemState)
        val targetFaction = resolveFaction(event.targetId, systemState)

        // Если не удалось resolve faction — пропускаем.
        if (shooterFaction == null || targetFaction == null) return

        // TD-80/3e-4: same-faction attack → BetrayalEvent.
        if (shooterFaction == targetFaction && event.shooterId != event.targetId) {
            eventBus?.publish(
                BetrayalEvent(
                    eventId = EventFactory.nextId(),
                    timestampMs = EventFactory.at(systemState.tick),
                    attackerId = event.shooterId,
                    victimId = event.targetId,
                    faction = shooterFaction,
                    systemId = systemId
                )
            )
        }

        val witnesses = resolveWitnesses(event, systemId, shooterFaction, targetFaction)

        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = systemState.tick,
            playerId = playerId,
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
            playerId = playerId,
            shooterFaction = shooterFaction,
            targetFaction = targetFaction,
            witnesses = witnesses
        )

        val deltas = engine.process(event, context)
        applyDeltas(deltas)
    }

    /**
     * Обработать ShipKilledEvent:
     * 1. Resolve shooter/victim faction из SystemState.
     * 2. Получить witnesses из InstanceRegistry (NPC в той же системе).
     * 3. Вызвать engine.process() с witnesses.
     * 4. Применить deltas к InstanceRegistry.
     *
     * Delta: witness faction (той же фракции, что victim) → -25 о фракции attacker'а.
     */
    private fun handleShipKilled(event: ShipKilledEvent) {
        val systemId = event.systemId
        if (systemId.isEmpty()) return

        val systemState = systemStateProvider(systemId) ?: return

        // ShooterId == targetId → самоубийство/неизвестный убийца → skip.
        if (event.shooterId == event.targetId) return

        val shooterFaction = resolveFaction(event.shooterId, systemState)
        val victimFaction = event.targetFaction

        if (shooterFaction == null || victimFaction == null) return

        val witnesses = resolveWitnessesForShipKilled(
            event, systemId, shooterFaction, victimFaction
        )

        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = systemState.tick,
            playerId = playerId,
            shooterFaction = shooterFaction,
            targetFaction = victimFaction,
            witnesses = witnesses
        )

        val deltas = engine.process(event, context)
        applyDeltas(deltas)
    }

    /**
     * Обработать BetrayalEvent:
     * 1. Получить witnesses из InstanceRegistry (NPC в той же системе).
     * 2. Вызвать engine.process() с witnesses.
     * 3. Применить deltas к InstanceRegistry.
     *
     * Delta: witness faction (той же фракции, что victim) → -30 о фракции attacker'а.
     */
    private fun handleBetrayal(event: BetrayalEvent) {
        val systemId = event.systemId
        if (systemId.isEmpty()) return

        val systemState = systemStateProvider(systemId) ?: return

        val faction = event.faction

        // Skip: нет faction.
        if (faction == null) return

        // Skip: self-betrayal.
        if (event.attackerId == event.victimId) return

        // Witnesses: все NPC в системе той же фракции, что attacker/victim.
        val witnesses = resolveWitnessesForBetrayal(event, systemId, faction)

        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = systemState.tick,
            playerId = playerId,
            shooterFaction = faction,
            targetFaction = faction,
            witnesses = witnesses
        )

        val deltas = engine.process(event, context)
        applyDeltas(deltas)
    }

    /**
     * Обработать TradeCompletedEvent:
     * 1. Получить witnesses из InstanceRegistry (NPC в той же системе).
     * 2. Вызвать engine.process() с witnesses.
     * 3. Применить deltas к InstanceRegistry.
     *
     * Delta: witness faction (той же фракции, что market) → +1 о фракции игрока.
     */
    private fun handleTradeCompleted(event: TradeCompletedEvent) {
        val systemId = event.systemId
        if (systemId.isEmpty()) return

        val systemState = systemStateProvider(systemId) ?: return

        val marketFaction = event.marketFaction

        // Skip: player faction — игрок не может торговать сам с собой.
        if (marketFaction == "player") return
        if (marketFaction == null) return

        // Для торговли witnesses = все NPC в системе (не фильтруем по фракции).
        // TradeRule сам отфильтрует witnesses.marketFaction == event.marketFaction.
        val witnesses = resolveWitnessesForTrade(event, systemId)

        val context = ReputationContext(
            currentReputation = emptyMap(),
            currentTick = systemState.tick,
            playerId = event.playerId,
            shooterFaction = null,
            targetFaction = marketFaction,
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
     * Resolve witnesses для ShipKilledEvent.
     * Аналогично resolveWitnesses, но использует shooterId/targetId из ShipKilledEvent.
     */
    private fun resolveWitnessesForShipKilled(
        event: ShipKilledEvent,
        systemId: String,
        shooterFaction: String,
        victimFaction: String
    ): List<WitnessRef> {
        // Skip: внутрифракционная резня — нет смысла в witnesses.
        if (shooterFaction == victimFaction) return emptyList()

        return instanceRegistry.all()
            .filter { it.isAlive }
            .filter { it.location is InstanceLocation.InSystem }
            .filter { (it.location as InstanceLocation.InSystem).systemId == systemId }
            .filter { it.instanceId != event.shooterId && it.instanceId != event.targetId }
            .map { WitnessRef(it.instanceId, it.factionId ?: "unknown") }
    }

    /**
     * Resolve witnesses для BetrayalEvent.
     * Все NPC той же фракции в системе — свидетели предательства.
     * BetrayalRule сам отфильтрует по factionId.
     */
    private fun resolveWitnessesForBetrayal(
        event: BetrayalEvent,
        systemId: String,
        faction: String
    ): List<WitnessRef> {
        return instanceRegistry.all()
            .filter { it.isAlive }
            .filter { it.location is InstanceLocation.InSystem }
            .filter { (it.location as InstanceLocation.InSystem).systemId == systemId }
            .filter { it.factionId == faction }
            .filter { it.instanceId != event.attackerId && it.instanceId != event.victimId }
            .map { WitnessRef(it.instanceId, it.factionId ?: "unknown") }
    }

    /**
     * Resolve witnesses для TradeCompletedEvent.
     * Все NPC в системе — свидетели торговли.
     * TradeRule сам отфильтрует по factionId.
     */
    private fun resolveWitnessesForTrade(
        event: TradeCompletedEvent,
        systemId: String
    ): List<WitnessRef> {
        return instanceRegistry.all()
            .filter { it.isAlive }
            .filter { it.location is InstanceLocation.InSystem }
            .filter { (it.location as InstanceLocation.InSystem).systemId == systemId }
            .map { WitnessRef(it.instanceId, it.factionId ?: "unknown") }
    }

    /**
     * Применить ReputationDelta.
     *
     * Два адресата:
     * 1. **Фракция игрока** (`PlayerState.reputation`) — основной канал:
     *    именно по нему AI решает, враждебен ли игрок фракции, и по нему
     *    же закрываются рынки.
     * 2. **Личные relations NPC** — для тех правил, что пишут instanceId
     *    в качестве ключа.
     *
     * Ключ дельты может быть как `factionId`, так и `instanceId` — проверяем
     * оба, чтобы не зависеть от того, какой канал выбрало правило.
     */
    private fun applyDeltas(deltas: List<ReputationDelta>) {
        for (delta in deltas) {
            if (delta.isEmpty()) continue

            for ((actorId, change) in delta.changes) {
                // 1. Фракционный канал — репутация игрока к фракции.
                val instance = instanceRegistry.byId(actorId)
                if (instance == null) {
                    // Ключ — не инстанс, значит это factionId.
                    playerReputationSink?.invoke(actorId, change)
                    continue
                }

                // 2. Личный канал — relation конкретного NPC.
                val currentRelation = instance.relationFor(actorId)
                val oldReputation = currentRelation.reputation
                val newReputation = (oldReputation + change)
                    .coerceIn(ReputationThresholds.MIN, ReputationThresholds.MAX)

                if (newReputation != oldReputation) {
                    val updatedRelation = currentRelation
                        .adjusted(change)
                        .withInteraction(instance.lastSimulatedTick)
                    val updatedInstance = instance.withRelation(updatedRelation)
                    instanceRegistry.update(updatedInstance)
                }

                // Тот же ключ может быть и фракцией — пишем в оба.
                playerReputationSink?.invoke(actorId, change)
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
            is ShipKilledEvent -> shooterId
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
            is ShipKilledEvent -> targetId
            else -> ""
        }
    }
}
