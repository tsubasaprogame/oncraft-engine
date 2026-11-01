# TD-83 — Persistence InstanceRegistry

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `InstanceRegistry` + `PersistentInstance` (138 вхождений), сохраняются в save.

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

## Integration (✅ Completed)

### Wiring in QuestCli

**Файл:** `ui-cli/src/main/kotlin/org/oncraft/ui/cli/QuestCli.kt`

Добавлен callback `instanceRestoreHook` в конструктор QuestCli:
```kotlin
class QuestCli(
    ...
    private val instanceRestoreHook: (List<PersistentInstance>) -> Unit = {}
) {
```

В `handleLoad()` добавлен блок 4 после блока 3 (Quest):
```kotlin
// 4. Instances (TD-83: NPC instances survive save/load)
val instancesNode = save.sections["instances"]
if (instancesNode != null && !instancesNode.isNull) {
    val instanceData = jsonMapper.treeToValue(instancesNode, InstanceSectionData::class.java)
    instanceRestoreHook(instanceData.instances.map { it.toInstance() })
}
```

### Wiring in Main.kt

**Файл:** `app/src/main/kotlin/org/oncraft/app/Main.kt`

Hook передаётся в QuestCli:
```kotlin
val cli = QuestCli(
    ...
    instanceRestoreHook = { instances ->
        root.session.instanceRegistry.load(instances)
    }
)
```

### Wiring in SessionSlices

**Файл:** `slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt`

Добавлен параметр `savedInstances` в `load()`:
```kotlin
fun load(
    ...
    savedInstances: List<PersistentInstance> = emptyList(),
): SessionSlices {
    ...
    val instanceRegistry = InstanceRegistry().apply {
        if (savedInstances.isNotEmpty()) load(savedInstances)
    }
```

### Flow

1. **Save:** User types `save slot1` → `QuestCli.handleSave()` → `GameSaveService.save()` → `InstanceSaveSection.serialize()` → `instances` секция в JSON
2. **Load:** User types `load slot1` → `QuestCli.handleLoad()` → `GameSaveService.load()` → извлечение `instances` секции → десериализация в `InstanceSectionData` → `PersistentInstanceDto.toInstance()` → `instanceRestoreHook()` → `InstanceRegistry.load()` → NPC instances восстановлены

### UI-CLI dependency

Добавлена зависимость `ui-cli → world-engine` для доступа к `PersistentInstance` в QuestCli.

## Тесты

**Файл:** `app/src/test/kotlin/org/oncraft/app/save/sections/SaveSectionsTest.kt`

14 тестов (все прошли):

### Unit-тесты (11)
1. `InstanceSaveSection serializes empty registry` — пустой реестр
2. `InstanceSaveSection serializes instances with relations` — сериализация с factionOpinions
3. `InstanceSaveSection round-trip preserves factionOpinions` — relations сохраняются
4. `InstanceSaveSection round-trip preserves location` — InSystem location
5. `InstanceSaveSection round-trip preserves relations` — multiple relations
6. `InstanceRegistry load restores instances` — load из save
7. `InstanceRegistry load replaces all instances` — replace на load
8. `PersistentInstanceDto toInstance handles all location types` — InSystem, OnPlanet, InTransit, Destroyed, Unknown
9. `InstanceSaveSection serializes dead instance` — DEAD state + Destroyed location

### Integration-тесты (3)
10. `Integration-NPC with factionOpinions survives full save-load cycle` — Pirate NPC с reputation=-50 → save → load → verify
11. `Integration-Multiple NPCs with different relations survive save-load` — 3 NPC с разными factionOpinions
12. `Integration-Empty instances section loads as empty registry` — пустой массив JSON

## UI-desktop save/load (✅ Completed)

### UI-desktop wiring (commit `b94d020`)

**ui-desktop/build.gradle.kts:**
- `implementation(project(":save-model"))`
- `implementation(project(":world-engine"))`
- `implementation(libs.jackson.module.kotlin)`

**ui-desktop/Main.kt:**
- Create `SaveRegistry` with `InstanceSaveSection(root.session.instanceRegistry)`
- Create `GameSaveService` with save dir from `oncraft.saves.dir`
- `onSave("slot1")` → `gameSaveService.save("slot1")`
- `onLoad("slot1")` → `gameSaveService.load("slot1")` → extract instances → `root.session.instanceRegistry.load()`

**ui-desktop/state/AppState.kt:**
- `AppState.Ready` now includes `onSave`, `onLoad`, `hasSave` fields

**ui-desktop/MainMenu.kt:**
- Added Save/Load buttons
- Load button disabled when `hasSave = false`
- Single slot: "slot1"

**Flow:**
1. App starts → `RootSlices.bootstrap()` → `SaveRegistry` + `GameSaveService` created
2. User clicks Save → `GameSaveService.save("slot1")` → instances serialized
3. User clicks Load → `GameSaveService.load("slot1")` → instances deserialized → `instanceRegistry.load()` → NPC remembers player

### MVP scope

- Single slot: "slot1"
- No slot selection UI
- No autosave
- No fancy UX
- Full save/load UI — separate TD

## Визуальная проверка

1. Атака игрока на NPC → factionOpinions уменьшаются (-2)
2. Save slot (CLI) или Save button (UI-desktop)
3. Load slot (CLI) или Load button (UI-desktop)
4. [ReputationDebug] показывает сохранённые значения (factionOpinions = -2)

## Связанные TD

- **TD-80** — Reputation system (factionOpinions хранятся в `PersistentInstance.relations`)
- **TD-6c** — Slices architecture (InstanceRegistry в SessionSlices)
- **TD-84** — Full save/load UI (multiple slots, slot selection, autosave)
