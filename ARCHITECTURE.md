# OnCraft Architecture

## Обзор

OnCraft — модульный Kotlin-проект для создания космической RPG в духе Space Rangers 2.

### Слайсы (TD-6c ✅, v8.0+)

Проект использует **slices-архитектуру** — модульный bootstrap, заменяющий монолитный `:app`.

**Bootstrap:** `RootSlices.bootstrap(args)` → `RootSlices` data class.
**Цепочка:** AppConfig → CoreSlices → ContentSlices → RegistrySlices → DomainSlices → PlayerSlices → SessionSlices → RootSlices

**8 slice-модулей:**
| Модуль | Назначение |
|---|---|
| :slices-core | EventBus, WorldClock, RNG, TickConfig |
| :slices-content | 14 FileXxxSource (JSON loading) |
| :slices-registry | Index/registry layer, content validation |
| :slices-domain | Game engines (dialogue, galaxy, reputation, etc.) |
| :slices-player | Player factories, settings |
| :slices-session | Runtime session, flight, combat, activities, social |
| :slices-root | Root facade |
| :session-api | Interface for UI (FlightSession) |

Подробности: `docs/MODULES.md#Slices-Layer`, `AGENTS.md#Architecture`

### Аудиоархитектура (OpenAL, 2026-10-31)

```
:ui-desktop ───────┐
                   ├──> :audio-openal ──> :audio-engine ──> :core
:render-lwjgl ─────┘             │
                                 └──> LWJGL OpenAL/stb + JLayer + jFLAC
```

- `:audio-engine` — публичный фасад `AudioEngine`, интерфейс `AudioBackend`, `AudioPosition`, `AudioStreamHandle`, `PlaylistMode` и безопасный `NoopAudioBackend`. Нативных зависимостей нет.
- `:audio-openal` — единственная production-реализация. Подключается только в точках входа Compose и LWJGL через `OpenAlBootstrap.install()`; доменные модули OpenAL не импортируют.
- Один daemon-поток `oncraft-openal` владеет device/context и выполняет все AL-вызовы. UI и render thread передают неизменяемые команды через потокобезопасную очередь.
- Общий пул — 32 source. Короткие эффекты кэшируются; музыка, циклы и независимые потоки используют порционное PCM-декодирование и не вытесняются короткими эффектами.
- WAV, MP3, OGG и FLAC декодируются во время воспроизведения. JavaSound и `mp3spi` не используются; исходные аудиофайлы не изменяются.
- Основной музыкальный канал поддерживает последовательные и seeded shuffle-плейлисты, repeat и next/previous. Независимые потоки управляются через handles и не останавливаются при смене плейлиста.
- Ошибка устройства или ресурса не роняет игру. `close()` и повторная установка backend освобождают прежние нативные ресурсы.

Проверка: `:audio-engine:test` (3), `:audio-openal:test` (30), компиляция `:ui-desktop` и `:render-lwjgl`, opt-in `:audio-openal:openAlSmoke` (`OPENAL_SMOKE_OK`). Спецификация: `docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md`.

### Ключевые принципы

1. **Строгая модульность** — каждый модуль зависит только от нижестоящих
2. **Модель-драйвен** — данные отделены от логики
3. **Event-driven** — модули общаются через EventBus
4. **Immutable** — Inventory, PlayerState, Inventory — immutable
5. **Slices** — модульный bootstrap, нет монолитного AppContext
6. **Migration-first** — save-файлы мигрируют автоматически
7. **Test-driven** — 200+ тестов покрывают ядро

## Зависимости модулей

```
core (OnCraftError, Result<T>, AssetRef)
  |
  +-> entity-model (Entity, LivingEntity, Ship, Character, Slot)
  |     |
  |     +-> template-model (Template, CharacterTemplate, ShipTemplate, ItemTemplate)
  |     |     |
  |     |     +-> item-model (ItemInstance, ItemFactory)
  |     |     |     |
  |     |     |     +-> inventory-model (Inventory)
  |     |     |
  |     |     +-> character-model (CharacterInstance, CharacterFactory)
  |     |     |
  |     |     +-> ship-model (ShipInstance, ShipFactory)
  |     |
  |     +-> player-model (PlayerState, ShipInstance, MissionLog)
  |           |
  |           +-> player-engine (PlayerEngine)
  |
  +-> event-model (GameEvent ~100+ подтипов, EventType)
  |     |
  |     +-> event-engine (InMemoryEventBus, EventStore)
  |
  +-> activity-model (Activity, Step, Condition, Action, Choice, StepPhase)
  |     |
  |     +-> activity-engine (ActivityEngine, FinaleResolver, QuestLogBuilder)
  |
  +-> stat-model (Stat, StatConfig, StatMapConverter) ✅
  |     |
  |     +-> stat-engine (StatEngine) ✅
  |
  +-> social-model (SocialAction, SocialResult, SocialConfig) ✅
  |     |
  |     +-> social-engine (SocialEngine, SocialApplier, SocialSessionOrchestrator) ✅
  |
  +-> multiplayer-model (MultiplayerState)
        |
        +-> multiplayer-engine (MultiplayerEngine)
```

**Slices layer (TD-6c, v8.0+):**
```
:slices-root
  ├── :slices-core → :core, :tick-model, :event-model, :event-engine
  ├── :slices-content → :slices-core + 17 model modules
  ├── :slices-registry → :slices-content + :content-validator
  ├── :slices-domain → :slices-registry + 8 engine modules
  ├── :slices-player → :slices-domain + :player-engine, :player-model
  ├── :slices-session → :slices-player + runtime modules + :session-api
  └── :session-api → :core, :entity-model, :system-state, :space-model, :tick-model, :flight-engine
```
core (OnCraftError, Result<T>, AssetRef)
  |
  +-> entity-model (Entity, LivingEntity, Ship, Character, Slot)
  |     |
  |     +-> template-model (Template, CharacterTemplate, ShipTemplate, ItemTemplate)
  |     |     |
  |     |     +-> item-model (ItemInstance, ItemFactory)
  |     |     |     |
  |     |     |     +-> inventory-model (Inventory)
  |     |     |
  |     |     +-> character-model (CharacterInstance, CharacterFactory)
  |     |     |
  |     |     +-> ship-model (ShipInstance, ShipFactory)
  |     |
  |     +-> player-model (PlayerState, ShipInstance)
  |           |
  |           +-> player-engine (PlayerEngine)
  |
  +-> quest-model (Quest, Location, Transition) [LEGACY, removed TD-110]
  |     |
  |     +-> parser-qm / parser-qmm [LEGACY, removed TD-110]
  |     |
  |     +-> formula (lexer, parser, evaluator)
  |           |
  |           +-> engine (QuestEngine) [LEGACY, removed TD-110]
  |
  +-> activity-model (Activity, Step, Condition, Choice, Action) ✅
  |     |
  |     +-> activity-engine (ActivityEngine, FinaleResolver) ✅
  |
  +-> stat-model (Stat, StatConfig) ✅
  |     |
  |     +-> stat-engine (StatEngine) ✅
  |
  +-> social-model (SocialAction, SocialResult) ✅
  |     |
  |     +-> social-engine (SocialEngine, SocialApplier) ✅
  |
  +-> galaxy-model (Galaxy, StarSystem, Planet, Facility)
  |     |
  |     +-> galaxy-engine (GalaxyEngine)
  |
  +-> event-model (GameEvent ~91 подтипов, EventType)
  |     |
  |     +-> event-engine (InMemoryEventBus, EventStore)
  |
  +-> multiplayer-model (MultiplayerState)
        |
        +-> multiplayer-engine (MultiplayerEngine)
```

**Slices layer (TD-6c, v8.0+):**
```
:slices-root
  ├── :slices-core → :core, :tick-model, :event-model, :event-engine
  ├── :slices-content → :slices-core + 17 model modules
  ├── :slices-registry → :slices-content + :content-validator
  ├── :slices-domain → :slices-registry + 8 engine modules
  ├── :slices-player → :slices-domain + :player-engine, :player-model
  ├── :slices-session → :slices-player + runtime modules + :session-api
  └── :session-api → :core, :entity-model, :system-state, :space-model, :tick-model, :flight-engine
```

**UI слой:**
```
ui-desktop (Compose Desktop)
  ├── MainMenu (galaxy bg + Ken Burns)
  ├── Galaxy (galaxy map, click systems)
  ├── System (star system, planets, NPCs, SystemSession)
  ├── Planet (planet surface, landing)
  ├── Facility (facility interior, dialogue)
  ├── Dialogue (NPC dialogue, choices, DialogueContext)
  ├── TasksList (quests + activities)
  ├── ActivityDetail (single activity steps + reward)
  ├── Ship (read-only ship info, TD-52 Фаза 1)
  └── Settings (audio volumes + language)
  
  Navigation: navigateTo(target) — crossfade (200ms fade → change → 400ms reveal)
  SoundButton вместо Button везде для кликов.

ui-cli (JLine, команды) -> engine, galaxy-engine, player-engine, event-engine, item-model
```

**Интеграция:**
```
Main.kt → RootSlices.bootstrap(args)
  → AppConfig.fromArgs → CoreSlices.load → ContentSlices.load →
    RegistrySlices.load → DomainSlices.load → PlayerSlices.load →
    SessionSlices.load → RootSlices

save-model → slices-session (GameSaveService, миграции)
```

## Потоки данных

### 1. Загрузка активити [LEGACY: quest-model/parser-qm/mission-model/mission-engine удалены TD-110]

```
FileActivitySource -> ActivityRegistry -> ActivitySlices -> ActivityEngine -> PlayerEngine/questStats
```

> **Было (удалено TD-110):** `FileQuestSource -> parser-qm -> Quest -> QuestEngine -> formula/engine/event-engine`.
> Весь legacy-квестовый стек (`:quest-model`, `:parser-qm`, `:parser-qmm`, `:mission-model`, `:mission-engine`, `:ui-cli`) удалён.

### 2. Перемещение по галактике

```
CLI: "goto 1" -> GalaxyEngine
         |
         +-> check fuel (formula)
         +-> spendFuel()
         +-> publish Event: SystemEntered
         +-> update ship (fuel, coordinates)
```

### 3. Сохранение

```
CLI: "save slot" -> SaveRegistry
         |
         +-> PlayerSaveSection -> PlayerState -> Inventory, Ship, flags, ActiveActivity
         +-> GalaxySaveSection -> GalaxyState
         +-> RngSaveSection -> gameSeed
         |
         v
    GameSaveService (atomic write: .tmp -> ATOMIC_MOVE)
         |
         v
    SaveRegistry (JSON sections)
         |
         v
    File (saves/slot.json)
```

> **QuestSaveSection удалён TD-110.** Активности сохраняются в `PlayerState.flags` и `ActiveActivity` (внутри PlayerSaveSection).

### 4. Загрузка с миграцией

```
File (saves/slot.json) -> GameSaveService
         |
         +-> SaveMigrator
         |     |
         |     +-> v1 -> v2 (inventory Map -> slots)
         |     +-> v2 -> v3 (shipId String -> ship ShipInstance)
         |
         v
     SaveRegistry (restore sections)
         |
         +-> PlayerSaveSection -> PlayerState.Active (включая ActiveActivity, flags)
         +-> GalaxySaveSection -> GalaxyState
         |
         v
    PlayerEngine.restore()
```

## Ключевые паттерны

### Result<T>

```kotlin
sealed interface Result<out T> {
    data class Success<out T>(val value: T) : Result<T>
    data class Failure(val error: OnCraftError) : Result<Nothing>
    
    fun isSuccess(): Boolean
    fun isFailure(): Boolean
    fun getOrThrow(): T
}
```

- Функции, не свойства (`isSuccess()`, `isFailure()`)
- No `get()` — только `getOrThrow()`

### EventBus

```kotlin
sealed interface GameEvent {
    val timestamp: String
    val type: EventType
}

// ~91 подтипов в 10 категориях:
// ACTIVITY: offered, started, step_completed, completed, failed, abandoned
// UI: button_clicked, screen_opened, screen_closed, selection_changed, hovered
// MOVEMENT: area_entered/exited, ship_approached/stopped,
//           planet_approached, landing started/completed, takeoff started/completed
// COMBAT: combat started/ended, weapon_fired, projectile_hit,
//         shield_broken, hull_low, ship_killed, module_destroyed, energy_low, overdrive_activated
// MARKET: opened, price_viewed, item_bought/sold, price_changed
// SHIP: fuel_low, fuel_purchased, repaired, upgraded, module_installed
// INVENTORY: full
// DIALOGUE: started, choice_made, completed, relation_changed
// NPC: spawned, despawned, greeted_player
// WORLD: time_hour_passed, time_day_passed, faction_control_changed, system_discovered, event_occurred

EventType enum: ACTIVITY, UI, MOVEMENT, COMBAT, MARKET, SHIP, INVENTORY, DIALOGUE, NPC, WORLD

InMemoryEventBus(store: EventStore?) {
    // store auto-append after subscriber loop
    // subscribers execute synchronously
    // ring buffer (maxSize=1000)
}
```

### Activities (TD-21 ✅, v8.0+) → TD-116..125 (v14.0)

```kotlin
data class Activity(
    id, kind, title, description,
    steps: List<Step>,
    reward: Reward,
    source: ActivitySource,    // DIALOGUE, STATION, PLANET, EVENT
    repeatable: Boolean,
    version: Int,
    tags: List<String>,
    giverFacilityId: String?,  // для STATION
    authorLines: Map<String, String>,  // TD-22: author text per day
    customerLines: Map<String, String>,
    compilerLines: Map<String, String>,
    statConfigId: String?,     // TD-117: stat thresholds
    socialConfigId: String?,   // TD-116: social actions
)

data class Step(
    id, condition: Condition,
    onComplete: List<Action>,
    choices: List<Choice>,     // TD-21: ветвления
    nextStepId: String?,       // null = terminal
    day: Int,                  // TD-22: for author-line
    sceneText: String?,        // TD-22: replaces describeCondition
)

data class ActiveActivity(
    activityId, currentStepId, progress, startedAtTick,
    tracked: Boolean,
    readyToTurnIn: Boolean,
    questStats: Map<String, Int>,   // TD-22: quest progress, energy, burnout
    questMode: String?,             // TD-22: lies/truth
    botStats: Map<String, Map<String, Int>>, // TD-125: bot progress
)

// TD-22-quest-corelib: AuthorLineResolver
// resolve(activity, day, mode, flag) → fallback chain:
// d{day}.{mode}.{flag} → d{day}.{mode} → d{day}.{flag} → d{day}.default → d{day}
// extractFlag(flags, day) — scans previous days for moral flags (honest/lied/silent)

// TD-117: StatEngine — d20 rolls, crits (19-20), fails (1-2), thresholds
// TD-116: SocialEngine — help (+15), lie (+5 self, risk caught), steal (-10..+15, risk)
// TD-121: FinaleResolver — 7 endings (burned, own, together, crack, almost, item, dead)
// TD-125: burnout system (max 200, forced finale >100), sleep stability rolls
```

| Компонент | Статус |
|---|---|
| Activity (model) | ✅ |
| Step + Condition + Action + Choice + Reward | ✅ |
| ActivityEngine (stateless) | ✅ |
| ActivitySlices (actor) | ✅ |
| ActivityRegistry + FileActivitySource | ✅ |
| TasksScreen + ActivityDetailScreen | ✅ |
| accept / abandon / progress / chooseStep | ✅ |
| CHOICE + Choice.onComplete | ✅ |
| AuthorLineResolver | ✅ |
| CustomerLineResolver | ✅ |
| CompilerLineResolver | ✅ |
| 6 condition-types | ✅ |
| Sources: STATION, DIALOGUE | ✅ |
| Save persist | ✅ |
| StatEngine (d20, thresholds) | ✅ TD-117 |
| SocialEngine (help/lie/steal/silent/witness) | ✅ TD-116 |
| FinaleResolver (7 endings) | ✅ TD-121 |
| Burnout system (max 200, forced finale) | ✅ TD-125 |
| Bot stats simulation | ✅ TD-125 |
| corelib.json (31 steps, 5 days, 7 endings) | ✅ v14.0 |

### Immutable Inventory

```kotlin
data class Inventory private constructor(
    private val slots: Map<String, ItemInstance>
) {
    companion object {
        val EMPTY = Inventory(emptyMap())
    }
    
    fun add(item: ItemInstance): Inventory  // stacking
    fun remove(instanceId: String, count: Int): Inventory
    fun reduce(instanceId: String, count: Int): Inventory
    fun clear(): Inventory
    
    // computed, @get:JsonIgnore
    val size: Int
    val isEmpty: Boolean
    val isNotEmpty: Boolean
    
    fun all(): List<ItemInstance>
}
```

### Save Migrations

Каждая миграция — `SaveMigration`:

```kotlin
interface SaveMigration {
    val fromVersion: Int
    val toVersion: Int
    fun migrate(save: GameSave): Result<GameSave>
}
```

**V1ToV2Migration** (inventory):
```json
// OLD: "inventory": {"sword": 1, "potion": 3}
// NEW: "inventory": {"slots": {"uuid": {templateId, count, customStats, durability}}}
```

**V2ToV3Migration** (ship):
```json
// OLD: "shipId": "starter_ship"
// NEW: "ship": {"id": "uuid", "templateId": "starter_ship", "name": "starter_ship",
//                "hullHp": 100, "maxHullHp": 100, "shieldHp": 50, "maxShieldHp": 50,
//                "fuel": 20.0, "maxFuel": 20.0, "cargoCapacity": 10, "speed": 5, "stats": {}}
```

### Jackson Serialization

- `@JsonProperty` на ВСЕХ полях (round-trip)
- `@get:JsonIgnore` на computed properties
- `@JsonTypeInfo(property = "kind")` + `@JsonSubTypes` для sealed interfaces
- Kotlin module для data classes
- **@JsonCreator + @JsonProperty — recommended.**
- **private constructor — @JsonCreator mandatory.**
- `FAIL_ON_UNKNOWN_PROPERTIES = false` в всех ObjectMappers
- Для сетевой совместимости: new field → default value, delete field → migration

### Ship Mechanics

```kotlin
data class ShipInstance(
    hullHp: Int, maxHullHp: Int,    // корпус
    shieldHp: Int, maxShieldHp: Int, // щиты (поглощают урон первыми)
    fuel: Double, maxFuel: Double    // топливо (Double)
) {
    fun takeDamage(amount: Int) {
        // 1. absorbed by shield
        // 2. remaining to hull
    }
    
    fun spendFuel(amount: Double): ShipInstance
    fun refuel(amount: Double): ShipInstance
    fun repairHull(amount: Int): ShipInstance
    fun rechargeShield(amount: Int): ShipInstance
}
```

### Character Mechanics

```kotlin
data class CharacterInstance(
    hp: Int, maxHp: Int,
    level: Int, xp: Long,
    attackPower: Int, attackRange: Int,
    coordinates: Coordinates,
    speed: Int,
    stats: Map<String, Int>
) : LivingEntity, Attacker, Movable, HasStats, Typed {
    fun takeDamage(amount: Int): CharacterInstance
    fun heal(amount: Int): CharacterInstance
    fun move(x: Int, y: Int): CharacterInstance
    fun gainXp(amount: Long): CharacterInstance
}
```

## Ошибки

```
OnCraftError (sealed)
  ├── ParseError, ValidationError, EngineError, SourceError
  ├── FormulaError
  ├── GalaxyError
  │     ├── NotEnoughFuel, RouteNotFound, SystemNotFound, PlanetNotFound
  │     ├── FacilityNotFound, WrongLocation
  ├── PlayerError
  │     ├── InsufficientFunds, InsufficientItems, InvalidAmount
  │     ├── PlayerNotFound, VersionMismatch
  ├── MultiplayerError
  │     ├── NotYourTurn, PlayerNotInGame, InvalidMode, NoActiveMultiplayer
  ├── TemplateError
  │     ├── TemplateNotFound, InvalidTemplate
  ├── EventError
  │     ├── EventDeliveryFailed, EventStoreFailed
  ├── ItemError
  │     ├── ItemNotFound, ItemStackOverflow, InvalidItemCount
  ├── InventoryError
  │     ├── InventoryFull, ItemStackNotFound, NotEnoughItems
  ├── CharacterError
  │     ├── CharacterNotFound, InvalidCharacterStats
  ├── ShipError
  │     ├── ShipNotFound, InvalidShipStats, InsufficientFuel
  └── SaveError
        ├── MigrationFailed, UnsupportedSaveVersion
```

## Тесты

- **JUnit 5** + **kotlin.test**
- Имена тестов БЕЗ точек и `>` (Gradle/Windows limitation)
- `testLogging { events("passed", "skipped", "failed") }`
- `--no-build-cache` при отладке

### Ключевые тестовые кейсы

| Модуль | Тестов | Ключевые сценарии |
|--------|--------|------------------|
| `:ship-model` | 41 | takeDamage (shield->hull), fuel mechanics, serialization |
| `:character-model` | 29 | takeDamage, heal, move, gainXp, level |
| `:inventory-model` | 24 | stacking, add/remove/reduce/clear, immutability |
| `:item-model` | 21 | ItemInstance, computed name, serialization |
| `:event-model` | 21 | publish/subscribers, EventStore ring buffer |
| `:event-engine` | 20 | InMemoryEventBus, LoggingEventListener |
| `:save-model` | 40 | atomic writes, migrations v1->v2->v3 |
| `:player-model` | 12 | withCredits/withInventory/withShip, serialization |
| `:player-engine` | 23 | credits, inventory, reputation, restore |
| `:slices-content` | 4 | FileActivitySource: empty dir, missing dir, single activity, broken JSON |
| `:core` | — | LayerRulesTest: 5 tests (no UI in slices/domain/session/registry/content) |

## CI/CD (локальный)

```powershell
# Полная сборка
.\gradlew.bat clean build

# Конкретный модуль
.\gradlew.bat :ship-model:test --rerun-tasks

# Сборка дистрибутива
.\gradlew.bat :app:installDist --rerun-tasks

# Запуск (из корня)
.\gradlew.bat :ui-desktop:run

# После JSON изменений
.\gradlew.bat :app:processResources :app:installDist
```

## UI Screens (TD-52 Фаза 1 ✅)

```
sealed interface Screen
  ├── MainMenu — galaxy background + Ken Burns
  ├── Galaxy — galaxy map, click systems
  ├── System — star system map, planets, NPCs
  ├── Planet — planet surface, landing
  ├── Facility — facility interior, dialogue
  ├── Dialogue — NPC dialogue with choices
  ├── TasksList — quests + activities (Story/History/Work)
  ├── ActivityDetail — single activity steps + reward
  ├── Ship — read-only ship info (TD-52 Фаза 1)
  └── Settings — audio volumes + language

Navigation:
  data class <ScreenName>(val returnTo: Screen = Galaxy) : Screen
  navigateTo(target) — crossfade (200ms fade → change → 400ms reveal)
  Animatable + drawWithContent on root Column
```
