# TD-92c: Gossip Distortion

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — зависит от TD-92b (не начат).

**Приоритет:** 🟢 (после TD-92b)
**Оценка:** 2-3 недели

## Суть

Слухи **искажаются** при передаче. Как глухой телефон.

«Убил патрульного» → «напал на патруль» → «устроил резню» → «маньяк-убийца».

Формула: `distortion = f(gossipCount, npcIntellect, eventMagnitude)`.

## Решение

### DistortionEngine

```kotlin
/**
 * Искажает gossip при каждой передаче.
 * Чем больше цепочка и ниже интеллект — тем сильнее искажение.
 */
class DistortionEngine(
    private val rng: Rng
) {
    /**
     * Исказить gossip.
     * @return GossipEvent с искажённым описанием.
     */
    fun distort(
        original: GossipEvent,
        chainLength: Int,
        npcIntellect: Int,
        eventMagnitude: Int
    ): GossipEvent {
        // Формула искажения
        val distortionFactor = calculateDistortion(chainLength, npcIntellect, eventMagnitude)

        val distortedType = distortEventType(original.originalEventId, distortionFactor)
        val distortedMagnitude = (original.transferredMagnitude * (1f - distortionFactor * 0.5f))
            .toInt()
            .coerceIn(1, 100)

        return GossipEvent(
            sourceNpcId = original.sourceNpcId,
            targetNpcId = original.targetNpcId,
            originalEventId = distortedType,  // искажённый тип
            transferredMagnitude = distortedMagnitude,
            tick = original.tick
        )
    }

    private fun calculateDistortion(
        chainLength: Int,
        npcIntellect: Int,
        eventMagnitude: Int
    ): Float {
        // Цепочка: +20% за каждое звено (max 0.8)
        val chainFactor = (chainLength * 0.2f).coerceIn(0f, 0.8f)

        // Интеллект: -5% за каждые 10 очков (min 0.0)
        val intellectFactor = (1f - npcIntellect / 200f).coerceAtLeast(0f)

        // Magnitude: крупные события искажаются меньше
        val magnitudeFactor = 1f - (eventMagnitude / 200f).coerceAtMost(0.3f)

        return (chainFactor * intellectFactor * magnitudeFactor).coerceIn(0f, 0.9f)
    }

    /**
     * Исказить тип события.
     * «KilledPatrol» → «AttackedPatrol» → «StartedMassacre» → «MurderManiac».
     */
    private fun distortEventType(
        originalType: String,
        distortion: Float
    ): String {
        if (distortion < 0.1f) return originalType  // почти не искажено

        val distortions = distortionMap[originalType] ?: emptyList()
        val index = (distortion * (distortions.size + 1)).toInt().coerceAtMost(distortions.size - 1)
        return distortions[index]
    }

    /** Таблица искажений для каждого типа события. */
    private val distortionMap = mapOf(
        "KilledPatrol" to listOf(
            "AttackedPatrol",
            "StartedFirefight",
            "StartedMassacre",
            "MurderManiac"
        ),
        "SavedTrader" to listOf(
            "HelpedTrader",
            "TraderAlly",
            "TraderHero",
            "TraderSavior"
        ),
        "PlayerTrade" to listOf(
            "TraderVisit",
            "TraderBulkBuy",
            "TraderTycoon",
            "TradeBaron"
        ),
        "StealthEntry" to listOf(
            "QuietEntry",
            "SuspiciousActivity",
            "Infiltration",
            "SpyRing"
        )
    )
}
```

### DistortionContext

```kotlin
/**
 * Контекст для отслеживания цепочки искажений.
 */
data class DistortionContext(
    val originalEventId: String,
    val chainLength: Int = 0,
    val lastDistortion: Float = 0f
)
```

### GossipPropagationService — интеграция

```kotlin
class GossipPropagationService(
    private val rng: Rng,
    private val clock: WorldClock,
    private val distortionEngine: DistortionEngine
) {
    fun tryPropagate(
        sourceId: String,
        targetId: String,
        memory: MemoryNode,
        sourceTendency: GossipTendency,
        targetTendency: ListeningTendency,
        distortionCtx: DistortionContext
    ): GossipEvent? {
        // ... проверка proximity, probability ...

        val gossip = GossipEvent(
            sourceNpcId = sourceId,
            targetNpcId = targetId,
            originalEventId = memory.eventId,
            transferredMagnitude = (memory.magnitude * probability).toInt(),
            tick = clock.currentTick()
        )

        // Исказить если цепочка > 0
        return if (distortionCtx.chainLength > 0) {
            distortionEngine.distort(
                original = gossip,
                chainLength = distortionCtx.chainLength,
                npcIntellect = getNpcIntellect(targetId),
                eventMagnitude = gossip.transferredMagnitude
            )
        } else {
            gossip
        }
    }
}
```

## Примеры искажений

| Оригинал | Цепочка 1 | Цепочка 2 | Цепочка 3 |
|---|---|---|---|
| KilledPatrol | AttackedPatrol | StartedFirefight | StartedMassacre |
| SavedTrader | HelpedTrader | TraderAlly | TraderHero |
| PlayerTrade | TraderVisit | TraderBulkBuy | TraderTycoon |
| StealthEntry | QuietEntry | SuspiciousActivity | Infiltration |

## Файлы

- `:gossip-engine/src/.../DistortionEngine.kt`
- `:gossip-model/src/.../DistortionContext.kt`
- Обновить `:gossip-engine/src/.../GossipPropagationService.kt`
- `docs/TD-92c-gossip-distortion.md`
