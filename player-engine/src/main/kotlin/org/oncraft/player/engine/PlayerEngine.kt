package org.oncraft.player.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.event.model.CreditsChangedEvent
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.ItemAddedEvent
import org.oncraft.event.model.ItemRemovedEvent
import org.oncraft.event.model.PlayerStateChangedEvent
import org.oncraft.event.model.ReputationChangedEvent
import org.oncraft.item.model.ItemFactory
import org.oncraft.player.model.*
import org.oncraft.reputation.model.ReputationThresholds
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class PlayerEngine(
    override val playerId: String,
    initialState: PlayerState,
    private val eventBus: EventBus? = null,
    private val playerSource: org.oncraft.player.model.PlayerSource? = null
) : PlayerEngineAPI {

    init {
        require(initialState.playerId == playerId) {
            "initialState.playerId (${initialState.playerId}) != engine.playerId ($playerId)"
        }
    }

    private var currentState: PlayerState = initialState
    private val restoreMutex = Mutex()

    override suspend fun current(): Result<PlayerState> {
        return Result.Success(currentState)
    }

    override suspend fun version(): Result<Long> {
        return Result.Success(currentState.version)
    }

    /**
     * Синхронный доступ к репутации с фракцией — для AI-решений в игровом цикле.
     * Без `suspend`: AI спрашивает вражду на каждом тике.
     */
    fun reputationWith(factionId: String): Int? =
        (currentState as? PlayerState.Active)?.reputation?.get(factionId)

    /**
     * Снимок всей репутации — для массовых операций (затухание по часам).
     * Возвращает копию: мутировать снимок снаружи нельзя.
     */
    fun reputationSnapshot(): Map<String, Int> =
        (currentState as? PlayerState.Active)?.reputation?.toMap() ?: emptyMap()

    /**
     * Записать репутацию с фракцией без дельты — для затухания,
     * которое само вычисляет новое значение.
     */
    fun setReputation(factionId: String, value: Int) {
        if (factionId.isBlank()) return
        val active = currentState as? PlayerState.Active ?: return
        if (active.reputation[factionId] == value) return
        currentState = active.withReputation(
            factionId,
            value.coerceIn(REPUTATION_MIN, REPUTATION_MAX),
        )
    }

    /**
     * Синхронно сдвинуть репутацию с фракцией.
     *
     * Зачем не через suspend: `ReputationEngineAdapter` вызывается **изнутри**
     * подписки EventBus, то есть в синхронном контексте публикации события.
     * Запускать корутину оттуда — значит менять состояние игрока раньше,
     * чем остальные подписчики увидят событие, и терять детерминизм.
     *
     * Возвращает новое значение или `null`, если фракция неизвестна/нечего менять.
     */
    fun adjustReputation(factionId: String, delta: Int): Int? {
        if (factionId.isBlank() || delta == 0) return null
        val active = currentState as? PlayerState.Active ?: return null
        val current = active.reputation[factionId] ?: 0
        // Границы шкалы живут в `ReputationThresholds` (:reputation-model),
        // но :player-engine не должен тянуть модель репутации ради двух чисел.
        val updated = (current + delta).coerceIn(REPUTATION_MIN, REPUTATION_MAX)
        if (updated == current) return current
        currentState = active.withReputation(factionId, updated)
        return updated
    }

    override suspend fun addCredits(amount: Long, tick: Long): Result<PlayerState> {
        return try {
            require(amount > 0) { "Amount must be positive: $amount" }
            if (currentState.credits > Long.MAX_VALUE - amount) {
                return Result.Failure(OnCraftError.InvalidAmount("Credit overflow"))
            }
            val newState = currentState.withCredits(currentState.credits + amount)
            currentState = newState

            eventBus?.publish(CreditsChangedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                playerId = playerId,
                oldValue = currentState.credits,
                newValue = newState.credits,
                delta = amount
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid amount"))
        }
    }

    override suspend fun spendCredits(amount: Long, tick: Long): Result<PlayerState> {
        return try {
            require(amount > 0) { "Amount must be positive: $amount" }
            if (currentState.credits < amount) {
                return Result.Failure(OnCraftError.InsufficientFunds(
                    "Need $amount credits, have ${currentState.credits}"
                ))
            }
            val newState = currentState.withCredits(currentState.credits - amount)
            currentState = newState

            eventBus?.publish(CreditsChangedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                playerId = playerId,
                oldValue = currentState.credits,
                newValue = newState.credits,
                delta = -amount
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid amount"))
        }
    }

    override suspend fun addItem(itemId: String, qty: Int, tick: Long): Result<PlayerState> {
        return try {
            require(itemId.isNotBlank()) { "Item id must not be blank" }
            require(qty > 0) { "Quantity must be positive: $qty" }

            val item = ItemFactory.create(templateId = itemId, count = qty)
            val newInventory = currentState.inventory.add(item)
            val newTotal = newInventory.totalCount(itemId)
            val newState = (currentState as PlayerState.Active)
                .withInventory(newInventory)
            currentState = newState

            eventBus?.publish(ItemAddedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                playerId = playerId,
                itemId = itemId,
                count = qty,
                newTotal = newTotal
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid item"))
        }
    }

    override suspend fun removeItem(itemId: String, qty: Int, tick: Long): Result<PlayerState> {
        return try {
            require(itemId.isNotBlank()) { "Item id must not be blank" }
            require(qty > 0) { "Quantity must be positive: $qty" }

            val oldTotal = currentState.inventory.totalCount(itemId)
            if (oldTotal < qty) {
                return Result.Failure(OnCraftError.InsufficientItems(
                    "Need $qty of $itemId, have $oldTotal"
                ))
            }
            val newInventory = currentState.inventory.removeByTemplate(itemId, qty)
            val newTotal = newInventory.totalCount(itemId)
            val newState = (currentState as PlayerState.Active)
                .withInventory(newInventory)
            currentState = newState

            eventBus?.publish(ItemRemovedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                playerId = playerId,
                itemId = itemId,
                count = qty,
                newTotal = newTotal
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid item"))
        }
    }

    override suspend fun hasItem(itemId: String, qty: Int): Boolean {
        return currentState.inventory.totalCount(itemId) >= qty
    }

    override suspend fun itemCount(itemId: String): Int {
        return currentState.inventory.totalCount(itemId)
    }

    override suspend fun addReputation(factionId: String, delta: Int, tick: Long): Result<PlayerState> =
        addReputationWithReason(factionId, delta, "player_reputation_changed", tick)

    suspend fun addReputationWithReason(
        factionId: String,
        delta: Int,
        reason: String,
        tick: Long = 0L,
    ): Result<PlayerState> {
        return try {
            require(factionId.isNotBlank()) { "Faction id must not be blank" }
            val currentRep = currentState.reputation[factionId] ?: 0
            val newRep = currentRep + delta
            val newState = currentState.withReputation(factionId, newRep)
            currentState = newState

            eventBus?.publish(ReputationChangedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                actorId = playerId,
                targetId = factionId,
                oldValue = currentRep,
                newValue = newRep,
                delta = delta,
                reason = reason
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid faction"))
        }
    }

    override suspend fun reputation(factionId: String): Int {
        return currentState.reputation[factionId] ?: 0
    }

    override suspend fun restore(state: PlayerState, tick: Long): Result<PlayerState> =
        restoreMutex.withLock { commitLocked(state, tick) }

    /** Caller must hold [restoreMutex]; keeps restore and update commits identical. */
    private suspend fun commitLocked(state: PlayerState, tick: Long): Result<PlayerState> {
        if (state.playerId != this.playerId) {
            return Result.Failure(OnCraftError.EngineError(
                "playerId mismatch: ${state.playerId} != $playerId"
            ))
        }
        currentState = state
        try {
            playerSource?.save(state)
        } catch (e: Exception) {
            System.err.println("[PlayerEngine] save failed: ${e.message}")
        }
        eventBus?.publish(
            PlayerStateChangedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                playerId = playerId,
            )
        )
        return Result.Success(state)
    }

    /**
     * TD-22-quest-corelib: атомарное обновление PlayerState.Active.
     * Используется для flags и подобных мутаций.
     */
    suspend fun updateActive(
        tick: Long = 0L,
        transform: (PlayerState.Active) -> PlayerState.Active,
    ): Result<Unit> =
        restoreMutex.withLock {
            val active = currentState as? PlayerState.Active
                ?: return@withLock Result.Success(Unit)
            when (val result = commitLocked(transform(active), tick)) {
                is Result.Success -> Result.Success(Unit)
                is Result.Failure -> Result.Failure(result.error)
            }
        }

    suspend fun <T> updateActiveOutcome(
        tick: Long = 0L,
        transform: (PlayerState.Active) -> ActiveUpdate<T>,
    ): Result<T> = restoreMutex.withLock {
        val active = currentState as? PlayerState.Active
            ?: return@withLock Result.Failure(
                OnCraftError.PlayerNotFound("No active player: $playerId")
            )

        when (val update = transform(active)) {
            is ActiveUpdate.Keep -> Result.Success(update.value)
            is ActiveUpdate.Commit -> when (val committed = commitLocked(update.state, tick)) {
                is Result.Success -> Result.Success(update.value)
                is Result.Failure -> Result.Failure(committed.error)
            }
        }
    }

    companion object {
        /**
         * Шкала репутации — единый источник в `ReputationThresholds`.
         *
         * Раньше числа дублировались здесь и в `:reputation-model`, а в
         * комментарии стояла ссылка на страж-тест, которого не было —
         * расхождение могло пройти незамеченным. Теперь значения берутся
         * из модуля: одна правка меняет шкалу везде.
         */
        private val REPUTATION_MIN = ReputationThresholds.MIN
        private val REPUTATION_MAX = ReputationThresholds.MAX
    }
}
