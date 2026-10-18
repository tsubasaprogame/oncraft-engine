# TD-90: Named/Generic NPC

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `NpcSlot`/`namedNpc` — 0 вхождений; сознательно после кампании.

**Приоритет:** 🟢 (после кампании)
**Оценка:** 1-2 дня кода + контент

## Суть

Два уровня NPC. Named — 10-30, полная память. Generic — сотни, процедурка.

Промоция через важные события (спасение, убийство, квест).

## Решение

### NpcSlot

```kotlin
sealed interface NpcSlot {
    /** Named NPC — полная память, диалоги, квесты. */
    data class Named(
        val id: String,
        val name: String,
        val faction: String,
        val personality: NpcPersonality,
        val memory: NpcMemory = NpcMemory.empty(),
        val dialogueTree: DialogueTree? = null
    ) : NpcSlot

    /** Generic NPC — процедурный, без памяти. */
    data class Generic(
        val templateId: String,
        val faction: String,
        val role: NpcRole  // worker, trader, guard, pirate
    ) : NpcSlot
}

enum class NpcRole {
    WORKER, TRADER, GUARD, PIRATE, PASSENGER
}

data class NpcPersonality(
    val aggression: Float = 0.5f,
    val curiosity: Float = 0.5f,
    val loyalty: Float = 0.5f,
    val intellect: Int = 50
)
```

### NpcPromotionService

```kotlin
class NpcPromotionService {
    /**
     * Generic → Named через важные события.
     * Возвращает Named, если условия выполнены.
     */
    fun promote(
        generic: NpcSlot.Generic,
        event: ImportantEvent,
        context: PromotionContext
    ): NpcSlot.Named? {
        return when (event) {
            is SavedByPlayer -> tryPromote(generic, event, context)
            is KilledPlayerTarget -> tryPromote(generic, event, context)
            is QuestGiver -> tryPromote(generic, event, context)
            else -> null
        }
    }

    private fun tryPromote(
        generic: NpcSlot.Generic,
        event: ImportantEvent,
        context: PromotionContext
    ): NpcSlot.Named? {
        // Проверить лимит Named NPC (10-30)
        if (context.namedCount >= context.maxNamed) return null

        // Проверить значимость события
        if (event.impact < context.promotionThreshold) return null

        // Сгенерировать имя + личность
        val name = NameGenerator.generate(generic.faction)
        val personality = PersonalityGenerator.generate(generic.faction, event)

        return NpcSlot.Named(
            id = "named_${UUID.randomUUID()}",
            name = name,
            faction = generic.faction,
            personality = personality,
            memory = NpcMemory.empty().with(event)
        )
    }
}

sealed interface ImportantEvent {
    data class SavedByPlayer(val npcId: String, val impact: Int) : ImportantEvent
    data class KilledPlayerTarget(val npcId: String, val target: String, val impact: Int) : ImportantEvent
    data class QuestGiver(val npcId: String, val questId: String, val impact: Int) : ImportantEvent
}
```

### NpcMemory

```kotlin
data class NpcMemory(
    val encounters: List<Encounter> = emptyList(),
    val reputationDelta: Int = 0
) {
    companion object {
        fun empty() = NpcMemory()
    }

    fun with(event: ImportantEvent): NpcMemory {
        return copy(
            encounters = encounters + Encounter(
                tick = event.timestamp,
                type = event::class.simpleName!!,
                impact = event.impact
            ),
            reputationDelta = reputationDelta + event.impact
        )
    }
}

data class Encounter(
    val tick: Int,
    val type: String,
    val impact: Int
)
```

### Лимиты

```kotlin
data class SystemNpcLimits(
    val maxNamed: Int = 20,       // на систему
    val maxGeneric: Int = 200,    // на систему
    val maxByFaction: Map<String, Int> = mapOf(
        "sol_patrol" to 10,
        "pirates" to 15,
        "traders" to 20
    )
)
```

## Файлы

- `:npc-model/src/.../NpcSlot.kt`
- `:npc-model/src/.../NpcPersonality.kt`
- `:npc-model/src/.../NpcMemory.kt`
- `:npc-engine/src/.../NpcPromotionService.kt`
- `:npc-engine/src/.../NameGenerator.kt`
- `:npc-engine/src/.../PersonalityGenerator.kt`
- `docs/TD-90-named-generic-npc.md`
