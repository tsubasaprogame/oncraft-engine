# TD-92: Gossip / Memory Decay

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `MemoryNode`/`gossipMemory` — 0 вхождений в коде.

**Приоритет:** 🟢 (после кампании)
**Оценка:** 1-2 недели

## Суть

Репутация — граф памяти, не число. Память стареет через WorldClock. Через 10 дней — тускнеет. Через 30 — нейтрально.

## Решение

### MemoryNode

```kotlin
/** Узел памяти — одно событие в голове NPC. */
data class MemoryNode(
    val eventId: String,
    val eventType: String,       // "KilledPirate", "SavedTrader", etc.
    val magnitude: Int,          // значимость (1-100)
    val tickCreated: Int,        // когда запомнил
    val tickLastAccessed: Int,   // когда вспоминал
    val emotionalValence: Int    // -100 (плохо) до +100 (хорошо)
) {
    /**
     * Актуальность памяти на данном тике.
     * 1.0 = свежее, 0.0 = забыто.
     */
    fun freshness(tick: Int, clock: WorldClock): Float {
        val ageDays = (tick - tickCreated) / ticksPerDay
        return when {
            ageDays < 1 -> 1.0f
            ageDays < 10 -> 1.0f - (ageDays - 1) * 0.05f  // тускнеет
            ageDays < 30 -> 0.5f - (ageDays - 10) * 0.025f // нейтрально к 30
            else -> 0.0f  // забыто
        }
    }

    /** Нейтральная память — потеряла эмоциональный окрас. */
    fun neutralize(): MemoryNode =
        copy(emotionalValence = 0, freshness = 0.0f)
}
```

### MemoryDecay

```kotlin
/**
 * Управляет старением памяти.
 * Вызывается periodically через TickScheduler.
 */
class MemoryDecay(
    private val clock: WorldClock
) {
    /**
     * Обновить все памяти NPC.
     * Забытые — удалить. Тусклые — снизить valence.
     */
    fun decay(npcId: String, memories: List<MemoryNode>): List<MemoryNode> {
        val currentTick = clock.currentTick()

        return memories.mapNotNull { node ->
            val fresh = node.freshness(currentTick, clock)
            when {
                fresh <= 0f -> null  // забыто — удалить
                fresh < 0.3f -> {
                    // тусклая — нейтральная
                    node.neutralize()
                }
                fresh < 0.7f -> {
                    // слегка тусклая — снизить valence
                    node.copy(
                        emotionalValence = (node.emotionalValence * fresh).toInt()
                    )
                }
                else -> node  // свежая — без изменений
            }
        }
    }
}
```

### GossipEvent

```kotlin
/**
 * Событие — NPC рассказал другому NPC про событие.
 * Создаётся через TD-92b (Gossip Propagation).
 */
data class GossipEvent(
    val sourceNpcId: String,
    val targetNpcId: String,
    val originalEventId: String,
    val transferredMagnitude: Int,
    val tick: Int
)
```

### NpcMemoryGraph

```kotlin
/**
 * Граф памяти NPC.
 * Репутация — агрегация weighted(valence × freshness) по всем узлам.
 */
class NpcMemoryGraph(
    private val npcId: String,
    private val nodes: MutableMap<String, MemoryNode> = mutableMapOf()
) {
    /** Добавить событие в память. */
    fun add(eventId: String, eventType: String, magnitude: Int, valence: Int) {
        nodes[eventId] = MemoryNode(
            eventId = eventId,
            eventType = eventType,
            magnitude = magnitude,
            tickCreated = clock.currentTick(),
            tickLastAccessed = clock.currentTick(),
            emotionalValence = valence
        )
    }

    /**
     * Актуальная репутация — взвешенная сумма по всем памятям.
     * -100 (ненависть) до +100 (симпатия).
     */
    fun currentReputation(): Int {
        val currentTick = clock.currentTick()
        var weightedSum = 0
        var totalWeight = 0f

        for (node in nodes.values) {
            val fresh = node.freshness(currentTick, clock)
            if (fresh > 0f) {
                weightedSum += node.emotionalValence * fresh
                totalWeight += fresh
            }
        }

        return if (totalWeight > 0f) {
            (weightedSum / totalWeight).toInt().coerceIn(-100, 100)
        } else 0
    }

    /** Вспомнить ближайшее событие определённого типа. */
    fun recall(eventType: String): MemoryNode? {
        return nodes.values
            .filter { it.eventType == eventType }
            .maxByOrNull { it.freshness(clock.currentTick(), clock) }
    }

    /** Все события, которые NPC помнит. */
    fun allMemories(): List<MemoryNode> = nodes.values.toList()
}
```

### RepuationEngine — обновление

```kotlin
class ReputationEngine(
    private val memoryDecay: MemoryDecay,
    private val clock: WorldClock
) {
    /**
     * Обновить репутации всех NPC.
     * Вызывается через TickScheduler (realSeconds(60) — раз в минуту).
     */
    fun updateAllReputations() {
        for ((npcId, graph) in memoryGraphs) {
            val freshMemories = memoryDecay.decay(npcId, graph.allMemories())
            // сохранить updated memories
            memoryGraphs[npcId] = graph.copy(nodes = freshMemories.associateBy { it.eventId }.toMutableMap())
        }
    }

    fun getReputation(npcId: String): Int =
        memoryGraphs[npcId]?.currentReputation() ?: 0
}
```

## Файлы

- `:memory-model/src/.../MemoryNode.kt`
- `:memory-model/src/.../NpcMemoryGraph.kt`
- `:memory-engine/src/.../MemoryDecay.kt`
- Обновить `:reputation-engine/src/.../ReputationEngine.kt`
- `docs/TD-92-gossip-memory-decay.md`
