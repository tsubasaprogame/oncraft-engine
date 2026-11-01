# TD-18 — Content Referential Integrity

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `ContentSnapshot` + `runValidators` в `:content-validator`, 44 теста.

**Дата:** 2026-09-22
**Статус:** дизайн
**Автор:** техлид + Claude

## Проблема

Сейчас в JSON-контенте cross-layer ссылки **не валидируются**.

**Примеры:**
- `mission.giverSystemId = "sol"` — а `sol` не существует → миссия молча не появится.
- `blueprint.factionId = "federation"` — а такой фракции нет → NPC без фракции.
- `route.toSystemId = "nowhere"` — а системы нет → краш в `GalaxyEngine.travel` (сейчас валидируется, но только в galaxy).
- Save с битой ссылкой после удаления системы из контента → краш или молчаливое игнорирование.

**При 6 системах терпимо. При 30 — фатально.** Это **блокер до массовой генерации.**

## Что есть сейчас

**Валидация:**
- `GalaxyValidator` (`:galaxy-model`) — startSystemId, routes, duplicate ids.
- `QuestValidator` (`:quest-model`) — locations, transitions, actions.
- Вызов: `FileGalaxySource` → `GalaxyValidator`, fail → `Result.Failure`.
- Warnings → stderr.

**Нет валидации:**
- Mission ↔ System/Planet/Facility.
- Blueprint ↔ Faction/Template.
- Dialogue ↔ NPC/Mission.
- Route cross-layer (route → system уже валидируется, но не в связке с missions).
- Любая cross-layer: mission → system → planet → facility.

**AppContext** (`:app/AppContext.kt`) — единая точка загрузки:
- 10 `File*Source` — все в одном месте.
- 5 registries — template, faction, blueprint, mission, dialogue.
- Порядок: source.load() → registry.register() → следующий source.

## Целевая архитектура

### 4 уровня валидации

**L1: Startup validation** (fail-safe, не fail-fast).
При `AppContext` создании:
- Загружаем весь контент.
- `ContentValidator.validateAll(snapshot)` → `ValidationReport`.
- **Errors → лог + skip битого объекта.** Не краш.
- **Warnings → лог.**
- Игра стартует с тем, что прошло.

Почему не fail-fast: лучше 29 систем без 1 битой, чем 0 систем.

**L2: Pre-generation validation.**
Перед процедурной генерацией (Фаза F):
- `ContentValidator.validatePartial(newObjects, snapshot)`.
- Новые объекты должны ссылаться только на существующее.
- Иначе — re-roll или fix.

**L3: Runtime fallback.**
При runtime-обращении к битой ссылке:
- `ContentResolver.resolveOrFallback(id, type)`.
- Пытаемся найти → нет → `default[type]` → нет → placeholder.
- Никогда не крашим. Логируем.

**L4: Save migration.**
При загрузке save:
- `SaveValidator.validateSave(save, snapshot)`.
- Битые ссылки → миграция (заменить на default или удалить).
- Пользователь видит warning "1 quest removed (source missing)".

### Список cross-layer ссылок (v1)

| Откуда (тип) | Поле | Куда (тип) | Обязательное? |
|---|---|---|---|
| Mission | giverSystemId | System.id | да (nullable) |
| Mission | giverPlanetId | Planet.id | нет |
| Mission | giverFacilityId | Facility.id | нет |
| Blueprint | factionId | Faction.id | нет |
| Dialogue | npcId | NPC.id | нет |
| Route | fromSystemId | System.id | да |
| Route | toSystemId | System.id | да |
| Planet | (в System) | System.id | да (по вложенности) |
| Facility | (в Planet) | Planet.id | да |
| Mission | prerequisiteMissionIds | Mission.id | опционально (позже) |

**v1:** только обязательные + mission → system/planet/facility.

### Unified ContentValidator API

Новый модуль: `:content-validator` (или в `:app`).

```kotlin
data class ContentSnapshot(
    val systems: Map<String, SystemId>,
    val planets: Map<String, PlanetId>,
    val facilities: Map<String, FacilityId>,
    val factions: Map<String, FactionId>,
    val missions: Map<String, MissionId>,
    val blueprints: Map<String, BlueprintId>,
    val dialogues: Map<String, DialogueId>
)

data class ValidationIssue(
    val severity: Severity,  // ERROR | WARNING
    val source: String,      // "mission:find_brother"
    val field: String,       // "giverSystemId"
    val value: String,       // "sol"
    val message: String,
    val fix: FixHint?        // null = skip, non-null = auto-fixable
)

data class ValidationReport(
    val issues: List<ValidationIssue>,
    val validObjects: List<Any>  // прошли валидацию
)

interface ContentValidator {
    fun validateAll(snapshot: ContentSnapshot): ValidationReport
    fun validatePartial(newObjects: List<Any>, snapshot: ContentSnapshot): ValidationReport
}
```

### Runtime fallback

```kotlin
class ContentResolver(
    private val snapshot: ContentSnapshot,
    private val defaults: Map<Type, Any>  // default[type]
) {
    fun <T> resolveOrFallback(id: String, type: Class<T>): T {
        snapshot.find(id, type)?.let { return it }
        defaults[type]?.let { return it }
        return placeholderOf(type)  // никогда не крашим
    }
}
```

### Уровни строгости

| Что | L1 Startup | L2 Pre-gen | L3 Runtime | L4 Save |
|---|---|---|---|---|
| Отсутствует обязательная ссылка | ERROR → skip | ERROR → re-roll | fallback | миграция |
| Отсутствует опциональная ссылка | WARNING | — | fallback | миграция |
| Duplicate id | ERROR → skip второго | ERROR | — | — |
| Circular reference | — | ERROR | — | — |
| Осиротевший объект (нет ссылок на него) | WARNING | — | — | — |

## Порядок реализации

**18.1** — `ContentSnapshot` + `ValidationIssue` + `ValidationReport` в `:content-validator` (или `:core`).

**18.2** — `ContentValidator` — валидация v1 (mission → system/planet/facility).

**18.3** — `AppContext` integration: собрать snapshot, вызвать validator, log + skip.

**18.4** — `ContentResolver` для runtime fallback.

**18.5** — Расширить валидацию: blueprint → faction, dialogue → npc.

**18.6** — Save migration: битые ссылки → cleanup.

**18.7** — Startup: сделать так, чтобы warnings в stderr были **осмысленные** (с именами файлов).

**18.8** — Smoke: битый JSON намеренно → игра стартует, warning в логе.

## Что НЕ входит

- Процедурная генерация (Фаза F).
- Cross-region validation (Фаза F, 20+ систем).
- Валидация формул в квестах (отдельно).
- Автофикс контента (не сейчас).

## Риски

🟡 **Средний.**
- Не сломать работающий startup (fail-safe).
- Не потерять данные в save.
- Производительность при 30+ системах (snapshot построение — O(n)).

**Митигация:** маленькими шагами, каждый — тест + smoke.

## Открытые вопросы

1. **ContentSnapshot:** строить при старте полностью или лениво?
2. **Skip-стратегия:** если mission → system битая, скипать mission целиком или показывать без location?
3. **Save cleanup:** удалять битую quest или оставлять с fallback?
4. **Логи:** куда писать (stderr / отдельный файл / EventBus)?
5. **Модуль:** новый `:content-validator` или расширить `:core`?