# TD-89: Reactive Quest Templates

> **Статус (ревизия 2026-10-18):** НЕ НАЧАТ — `QuestTemplate` — 0 вхождений в коде.

**Приоритет:** P2 (после полёта/пиратов/войн)
**Оценка:** 2–3 TD

## Суть

Квесты — не скрипты, а шаблоны + ключи (паттерны событий). Ветки emerge из event stream. Один шаблон → много исходов.

**Дифференциатор проекта.**

## Решение

### QuestTemplateRegistry

Шаблоны как `ModuleBlueprint`:

```kotlin
data class QuestTemplate(
    val id: String,
    val name: String,
    val eventKeys: List<EventKey>,
    val branches: List<QuestBranch>,
    val rewards: QuestRewards
)
```

### EventKey — composable condition

```kotlin
data class EventKey(
    val event: String,           // "ShipKilledEvent"
    val filters: Map<String, String>  // {"victim.faction": "sol_patrol"}
)
```

### EventPattern.match

```kotlin
fun interface EventPattern {
    fun match(event: GameEvent, context: QuestContext): Boolean
}
```

Сопоставляет событие мира с event key шаблона.

### QuestInstanceSpawner

```kotlin
class QuestInstanceSpawner {
    /**
     * Шаблон + события мира → экземпляр квеста.
     * Возвращает QuestInstance с инициализированными шагами.
     */
    fun spawn(
        template: QuestTemplate,
        worldEvents: List<GameEvent>,
        playerState: PlayerState
    ): QuestInstance?
}
```

### Branch resolver — data-driven таблица

```kotlin
data class QuestBranch(
    val id: String,
    val condition: EventKey?,    // null = default branch
    val nextSteps: List<StepTemplate>,
    val onFail: EventKey?
)
```

Переходы между ветками — data-driven, через таблицы условий.

---

## Расширение TD-21 (Activities)

### Condition → добавить EventKey как тип

```kotlin
sealed interface Condition {
    data class TalkTo(val npcId: String) : Condition
    data class Kill(val targetId: String) : Condition
    data class Visit(val systemId: String) : Condition
    data class Wait(val ticks: Int) : Condition
    data class Deliver(val activityId: String) : Condition
    data class Choice(val options: List<ChoiceOption>) : Condition
    data class EventKey(val key: EventKey) : Condition  // ← НОВОЕ
}
```

### Activity → добавить keys

```kotlin
data class Activity(
    // ... существующее ...
    val keys: List<EventKey> = emptyList()  // ← НОВОЕ
)
```

### ActivityRegistry → индекс bySourceEvent

```kotlin
class ActivityRegistry {
    private val bySourceEvent: MutableMap<String, List<String>> = mutableMapOf()

    fun indexBySourceEvent(activities: List<Activity>) {
        for (activity in activities) {
            for (key in activity.keys) {
                bySourceEvent.getOrPut(key.event) { mutableListOf() }.add(activity.id)
            }
        }
    }

    fun activitiesForEvent(eventType: String): List<String> =
        bySourceEvent[eventType] ?: emptyList()
}
```

### ActivityEngine → onEvent

```kotlin
class ActivityEngine {
    fun onEvent(event: GameEvent, context: QuestContext): List<Transition> {
        val matchingIds = activityRegistry.activitiesForEvent(event::class.simpleName!!)
        return matchingIds.mapNotNull { activityId ->
            val activity = getActivity(activityId)
            val pattern = EventPattern.from(activity.keys)
            if (pattern.match(event, context)) {
                resolveTransition(activity, event, context)
            } else null
        }
    }

    private fun resolveTransition(
        activity: Activity,
        event: GameEvent,
        context: QuestContext
    ): Transition?
}
```

## Файлы

- `:quest-model/src/.../QuestTemplate.kt`
- `:quest-model/src/.../EventKey.kt`
- `:quest-model/src/.../QuestBranch.kt`
- `:quest-model/src/.../EventPattern.kt`
- `:quest-engine/src/.../QuestInstanceSpawner.kt`
- Обновить `:quest-model/src/.../Condition.kt`
- Обновить `:quest-model/src/.../Activity.kt`
- Обновить `:quest-engine/src/.../ActivityRegistry.kt`
- Обновить `:quest-engine/src/.../ActivityEngine.kt`
- `docs/TD-89-reactive-quests.md`
