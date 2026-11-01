# TD-87: Faction Wars v1

> **Статус (ревизия 2026-10-18):** НЕ НАЧАТ — `FactionWar` — 0 вхождений в коде; `isHostile` есть, но в спавне не используется.

**Приоритет:** P1 (после TD-86 permanent)
**Оценка:** 3–4 дня

## Суть

Фракции не воюют. `isHostile` есть, но не используется в спавне. Пираты — «мобы», а не политический актор.

## Решение

### :world-model

```kotlin
data class FactionWar(
    val factionA: String,
    val factionB: String,
    val state: WarState = WarState.PEACE
)

enum class WarState {
    PEACE,    // нейтральные отношения
    TENSE,    // напряжённость, повышенная агрессия
    WAR,      // активные боевые действия
    TOTAL_WAR // всеобщая ненависть
}
```

### :world-engine

```
:world-engine
  - WarRegistry — персистентный через InstanceSaveSection
```

```kotlin
class WarRegistry {
    private val wars: MutableMap<Pair<String, String>, WarState> = mutableMapOf()

    fun getWar(factionA: String, factionB: String): WarState
    fun setWar(factionA: String, factionB: String, state: WarState)
    fun export(): Map<String, String>  // для SaveRegistry
    fun restore(data: Map<String, String>)
}
```

Персистентность через `InstanceSaveSection` (sectionId = "faction_wars").

### SystemSpawner — учёт войн

```kotlin
fun shouldSpawnNPC(systemId: String, faction: String): Boolean {
    // Получить войны в системе
    val activeWars = warRegistry.getActiveWars(systemId)

    return if (activeWars.any { isFrontline(systemId, faction, it) }) {
        // На фронте — обе стороны спавнятся
        true
    } else {
        // Вне фронта — мирные фракции не спавнятся как враждебные
        val isHostile = factionRegistry.isHostile(faction)
        !isHostile || activeWars.any { it.factions.contains(faction) }
    }
}
```

Логика:
- **На фронте** — спавнятся обе воюющие стороны.
- **Вне фронта** — мирные фракции не спавнятся как враждебные.

### Глобальный лимит NPC

```kotlin
val maxPirates = 3 * systemCount + 2 * activeWarCount
```

- `systemCount` — количество систем в секторе
- `activeWarCount` — количество активных войн (WAR или TOTAL_WAR)

### FactionRegistry.isHostile

Реально применяется в:
1. **Спавне** — `SystemSpawner` проверяет `isHostile` перед спавном.
2. **AI** — `PursueConsideration` учитывает `isHostile` для выбора целей.

## Файлы

- `:world-model/src/.../FactionWar.kt`
- `:world-model/src/.../WarState.kt`
- `:world-engine/src/.../WarRegistry.kt`
- Обновить `:session/src/.../SystemSpawner.kt`
- Обновить `:world-engine/src/.../FactionRegistry.kt`
- `docs/TD-87-faction-wars.md`
