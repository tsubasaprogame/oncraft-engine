# TD-92b: Gossip Propagation

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — зависит от TD-92 (не начат).

**Приоритет:** 🟢 (после TD-92)
**Оценка:** 1-2 недели

## Суть

NPC **передают** истории про игрока друг другу.

Два параметра: `GossipTendency` (делится) + `ListeningTendency` (слушает).

Формула: `P(передача) = gossipA × listenB × важность_события`.

Фракции слушают разное: патруль — всё, пираты — про сильных, торговцы — про деньги.

## Решение

### GossipTendency + ListeningTendency

```kotlin
/**
 * Насколько NPC склонен делиться историями.
 * 0.0 = молчуан, 1.0 = болтун.
 */
data class GossipTendency(
    val base: Float,               // общая склонность
    val modifiers: Map<String, Float> = emptyMap()  // по типам событий
) {
    fun forEvent(eventType: String): Float =
        modifiers[eventType] ?: base
}

/**
 * Насколько NPC склонен слушать и запоминать.
 * 0.0 = игнорирует, 1.0 = жадно впитывает.
 */
data class ListeningTendency(
    val base: Float,
    val factionFilters: Map<String, Float> = emptyMap()
) {
    fun forFaction(sourceFaction: String): Float =
        factionFilters[sourceFaction] ?: base
}
```

### Faction gossip profiles

```kotlin
object GossipProfiles {
    val PATROL = GossipTendency(
        base = 0.7f,
        modifiers = mapOf(
            "PlayerCombat" to 0.9f,
            "PlayerCrime" to 0.9f,
            "PlayerTrade" to 0.5f
        )
    )

    val PIRATES = GossipTendency(
        base = 0.8f,
        modifiers = mapOf(
            "PlayerCombat" to 1.0f,
            "PlayerKill" to 1.0f,
            "PlayerStealth" to 0.3f
        )
    )

    val TRADERS = GossipTendency(
        base = 0.5f,
        modifiers = mapOf(
            "PlayerTrade" to 0.9f,
            "PlayerCrime" to 0.7f,
            "PlayerCombat" to 0.4f
        )
    )

    val CIVILIANS = GossipTendency(
        base = 0.6f,
        modifiers = mapOf(
            "PlayerCombat" to 0.8f,
            "PlayerHelp" to 0.7f,
            "PlayerCrime" to 0.5f
        )
    )

    fun forFaction(faction: String): GossipTendency =
        when {
            faction.contains("patrol") -> PATROL
            faction.contains("pirate") -> PIRATES
            faction.contains("trade") -> TRADERS
            else -> CIVILIANS
        }
}
```

### ListeningTendency по фракциям

```kotlin
object ListeningProfiles {
    val PATROL = ListeningTendency(
        base = 0.8f,
        factionFilters = mapOf(
            "sol_gov" to 0.9f,
            "pirate" to 0.7f,
            "trader" to 0.5f
        )
    )

    val PIRATES = ListeningTendency(
        base = 0.6f,
        factionFilters = mapOf(
            "sol_gov" to 0.9f,  // про сильных
            "pirate" to 0.4f,
            "trader" to 0.3f
        )
    )

    val TRADERS = ListeningTendency(
        base = 0.7f,
        factionFilters = mapOf(
            "sol_gov" to 0.6f,
            "pirate" to 0.5f,
            "trader" to 0.8f  // про деньги
        )
    )

    fun forFaction(faction: String): ListeningTendency =
        when {
            faction.contains("patrol") -> PATROL
            faction.contains("pirate") -> PIRATES
            faction.contains("trade") -> TRADERS
            else -> ListeningTendency(0.5f)
        }
}
```

### GossipPropagationService

```kotlin
class GossipPropagationService(
    private val rng: Rng,
    private val clock: WorldClock
) {
    /**
     * Попытаться передать gossip от A к B.
     * @return GossipEvent если передача успешна, null иначе.
     */
    fun tryPropagate(
        sourceId: String,
        targetId: String,
        memory: MemoryNode,
        sourceTendency: GossipTendency,
        targetTendency: ListeningTendency
    ): GossipEvent? {
        // Проверить proximity — только ближние NPC
        if (!areNearby(sourceId, targetId)) return null

        // Проверить faction filter
        val factionWeight = targetTendency.forFaction(getFaction(sourceId))
        if (factionWeight < 0.3f) return null  // не интересуется

        // Формула: P = gossipA × listenB × magnitude/100
        val eventWeight = memory.magnitude / 100f
        val probability = sourceTendency.forEvent(memory.eventType)
            * targetTendency.base
            * factionWeight
            * eventWeight

        if (rng.nextFloat() > probability) return null

        // Передача успешна — создать GossipEvent
        return GossipEvent(
            sourceNpcId = sourceId,
            targetNpcId = targetId,
            originalEventId = memory.eventId,
            transferredMagnitude = (memory.magnitude * probability).toInt(),
            tick = clock.currentTick()
        )
    }

    /** Прогон всех возможных gossip в системе. */
    fun propagateAll(systemId: String) {
        val npcs = getSystemNpcs(systemId)
        val pairs = npcs.combinations(2)

        for ((source, target) in pairs) {
            val sourceMemories = getMemories(source)
            for (memory in sourceMemories) {
                val gossip = tryPropagate(
                    sourceId = source,
                    targetId = target,
                    memory = memory,
                    sourceTendency = GossipProfiles.forFaction(getFaction(source)),
                    targetTendency = ListeningProfiles.forFaction(getFaction(target))
                )
                gossip?.let {
                    targetMemoryGraph.add(it.originalEventId, memory.eventType, it.transferredMagnitude, it.transferredMagnitude.sign())
                }
            }
        }
    }
}
```

### Proximity check

```kotlin
/**
 * NPC должны быть рядом для gossip.
 * Same facility или adjacent rooms.
 */
private fun areNearby(npcA: String, npcB: String): Boolean {
    val posA = getNpcPosition(npcA)
    val posB = getNpcPosition(npcB)
    return posA.facilityId == posB.facilityId &&
        posA.distanceTo(posB) < gossipRange
}

private val gossipRange = 5.0f  // meters
```

## Файлы

- `:gossip-model/src/.../GossipTendency.kt`
- `:gossip-model/src/.../ListeningTendency.kt`
- `:gossip-engine/src/.../GossipPropagationService.kt`
- `:gossip-engine/src/.../GossipProfiles.kt`
- `:gossip-engine/src/.../ListeningProfiles.kt`
- `docs/TD-92b-gossip-propagation.md`
