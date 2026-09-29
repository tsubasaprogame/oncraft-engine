package org.oncraft.app.slices.session.activity

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Reward
import org.oncraft.core.errors.Result
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.GameEvent
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState

/**
 * TD-21: ActivitySlices — актор обработки Activity-событий.
 *
 * Зачем актор:
 *  - EventBus sync, но PlayerEngine suspend.
 *  - runBlocking в listener блокирует publisher.
 *  - Нужна последовательная обработка в одном месте.
 *
 * Архитектура:
 *  - Channel<GameEvent>(UNLIMITED) — FIFO очередь.
 *  - enqueue(event) — non-blocking trySend из EventBus listener.
 *  - Одна корутина в scope — consume, processEvent().
 *  - Mutex — сериализация (защита от гонок с другими операциями).
 *
 * Lifecycle:
 *  - Создаётся в SessionSlices.load().
 *  - Запускает корутину в init.
 *  - close() — graceful shutdown.
 */
class ActivitySlices(
    private val engine: ActivityEngine,
    private val registry: ActivityRegistry,
    private val playerEngine: PlayerEngine,
    private val eventBus: EventBus,
    private val playerId: String,
    private val itemChecker: ItemChecker,
) {

    private val channel = Channel<GameEvent>(Channel.UNLIMITED)
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    var currentTick: Long = 0L

    init {
        scope.launch {
            for (event in channel) {
                mutex.withLock {
                    try {
                        processEvent(event)
                    } catch (e: Exception) {
                        System.err.println(
                            "[Activity] process failed for ${event::class.simpleName}: ${e.message}"
                        )
                    }
                }
            }
        }
    }

    /**
     * Enqueue event для обработки. Non-blocking.
     * Вызывается из EventBus listener.
     */
    fun enqueue(event: GameEvent) {
        channel.trySend(event)
    }

    /**
     * Graceful shutdown.
     */
    fun close() {
        channel.close()
        scope.cancel()
    }

    // === Приватная логика ===

    private suspend fun processEvent(event: GameEvent) {
        val currentState = readPlayerState() ?: return
        val result = engine.progress(
            event = event,
            currentState = currentState.activities,
            currentTick = currentTick,
            playerId = playerId,
            itemChecker = itemChecker,
        )
        if (!result.advanced) return

        applyRewards(result.pendingRewards)
        applyActions(result.pendingActions)
        writeActivities(result.newState)
        result.publishedEvents.forEach { eventBus.publish(it) }
    }

    private suspend fun readPlayerState(): PlayerState.Active? {
        val current = playerEngine.current()
        return (current as? Result.Success)?.value as? PlayerState.Active
    }

    private suspend fun writeActivities(newState: ActivityState) {
        val current = readPlayerState() ?: return
        val updated = current.copy(activities = newState)
        playerEngine.restore(updated)
    }

    private suspend fun applyRewards(rewards: List<Reward>) {
        for (reward in rewards) {
            if (reward.credits > 0) {
                playerEngine.addCredits(reward.credits)
            }
            for (item in reward.items) {
                playerEngine.addItem(item.itemId, item.count)
            }
            for ((factionId, delta) in reward.reputation) {
                if (delta != 0) {
                    playerEngine.addReputation(factionId, delta)
                }
            }
            // unlocks и nextActivities — TODO шаг 4c.
        }
    }

    private suspend fun applyActions(actions: List<Action>) {
        for (action in actions) {
            when (action.type) {
                ActionType.GIVE_CREDITS -> {
                    if (action.amount > 0) playerEngine.addCredits(action.amount)
                }
                ActionType.GIVE_ITEM -> {
                    val itemId = action.itemId ?: continue
                    playerEngine.addItem(itemId, action.count)
                }
                ActionType.ADD_REPUTATION -> {
                    val fid = action.factionId ?: continue
                    if (action.delta != 0) playerEngine.addReputation(fid, action.delta)
                }
                ActionType.UNLOCK_ACTIVITY -> {
                    // TODO шаг 4c: авто-старт следующей Activity.
                }
                ActionType.UNLOCK_FACILITY -> {
                    // TODO шаг 4c: флаг доступности.
                }
                ActionType.SET_FLAG -> {
                    // TODO шаг 4c: playerFlags в PlayerState.
                }
                ActionType.PUBLISH_EVENT -> {
                    // TODO шаг 4c: маппинг eventType -> GameEvent.
                }
            }
        }
    }
}
