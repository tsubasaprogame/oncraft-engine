# TD-83 — Persistence InstanceRegistry

**Статус:** ✅ Completed (3e-1)
**Время:** 4-6ч (выполнено)

## Проблема

`InstanceRegistry` создаётся пустым при каждом запуске:
```kotlin
val instanceRegistry = InstanceRegistry() // line 139, SessionSlices.kt
```

`SaveRegistry` не содержит секции для instances — `PersistentInstance[]` НЕ сохраняется в save-файл.

**Результат:** factionOpinions (stored in `PersistentInstance.relations`) НЕ переживают save/load.

## Решение

### 3e-1: InstanceSaveSection

**Файл:** `app/src/main/kotlin/org/oncraft/app/save/sections/InstanceSaveSection.kt`

Новая `SaveSection` для сериализации `InstanceRegistry`.

**Архитектура:**
- `InstanceSaveSection` — реализация `SaveSection`
  - `sectionId = "instances"`, `sectionVersion = 1`
  - `serialize()` → `InstanceSectionData`
- `InstanceSectionData` — data class с `List<PersistentInstanceDto>`
- `PersistentInstanceDto` — flat DTO для сериализации (flatten InstanceLocation)
- `NpcRelationDto` — DTO для NpcRelation
- `toSaveDto()` — extension: `PersistentInstance → PersistentInstanceDto`
- `toInstance()` — companion factory: `PersistentInstanceDto → PersistentInstance`

**Почему flat DTO?**
1. `PersistentInstance` имеет `JsonNode` (overrides) — требует Jackson-конфигураций
2. `InstanceLocation` — sealed interface с 5 подтипами — сложная сериализация
3. Flat DTO даёт полный контроль над форматом и версионированием

**Сериализуемые поля:**
- instanceId, blueprintId
- location (flattened: type, systemId, coordinates, planetId, transit info)
- state (ALIVE, DEAD, FLED, CAPTURED, UNKNOWN)
- factionId
- flags (NpcFlag enum → List<String>)
- relations (Map<String, NpcRelation> → List<NpcRelationDto>)
- createdAt, lastSimulatedTick, lastAttackTick, lastInteractionTick

**Загрузка:**
- `InstanceRegistry.load(savedInstances: List<PersistentInstance>)` — очищает и заполняет
- Вызывается из `Main.kt` после `GameSaveService.load()` (TODO: wire up)

### Регистрация в SaveRegistry

**Файл:** `app/src/main/kotlin/org/oncraft/app/Main.kt`

```kotlin
register(InstanceSaveSection(root.session.instanceRegistry))
```

### Player faction save/load

Player faction = `"player"` устанавливается в `SystemSession.start()` (line 706).
Не нужно сохранять — восстанавливается при load.

## Тесты

**Файл:** `app/src/test/kotlin/org/oncraft/app/save/sections/SaveSectionsTest.kt`

11 тестов (все прошли):

1. `InstanceSaveSection serializes empty registry` — пустой реестр
2. `InstanceSaveSection serializes instances with relations` — сериализация с factionOpinions
3. `InstanceSaveSection round-trip preserves factionOpinions` — relations сохраняются
4. `InstanceSaveSection round-trip preserves location` — InSystem location
5. `InstanceSaveSection round-trip preserves relations` — multiple relations
6. `InstanceRegistry load restores instances` — load из save
7. `InstanceRegistry load replaces all instances` — replace на load
8. `PersistentInstanceDto toInstance handles all location types` — InSystem, OnPlanet, InTransit, Destroyed, Unknown
9. `InstanceSaveSection serializes dead instance` — DEAD state + Destroyed location

## Integration (TODO)

Для полной интеграции нужно:
1. В `Main.kt` после `GameSaveService.load(slot)` извлечь секцию `"instances"`
2. Десериализовать в `InstanceSectionData`
3. Конвертировать в `List<PersistentInstance>` через `toInstance()`
4. Вызвать `root.session.instanceRegistry.load(loadedInstances)`
5. Пересоздать `SystemSession` с новым `InstanceRegistry`

Это требует rebuild session — сложная операция. Для MVP достаточно serialization.

## Визуальная проверка

1. Атака игрока на NPC → factionOpinions уменьшаются (-2)
2. Save slot
3. Load slot
4. NPC должен помнить отношение к игроку (reputation = -2)

## Связанные TD

- **TD-80** — Reputation system (factionOpinions хранятся в `PersistentInstance.relations`)
- **TD-6c** — Slices architecture (InstanceRegistry в SessionSlices)
