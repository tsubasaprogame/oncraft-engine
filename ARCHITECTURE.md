# OnCraft Architecture

## Обзор

OnCraft — модульный Kotlin-проект для создания текстовых RPG-квестов с элементами Space Rangers.

### Ключевые принципы

1. **Строгая модульность** — каждый модуль зависит только от нижестоящих
2. **Модель-драйвен** — данные отделены от логики
3. **Event-driven** — модули общаются через EventBus
4. **Immutable** — инвентарь, PlayerState, Inventory — immutable
5. **Migration-first** — save-файлы мигрируют автоматически
6. **Test-driven** — 200+ тестов покрывают ядро

## Зависимости модулей

```
core (OnCraftError, Result<T>)
  |
  +-> entity-model (Entity, LivingEntity, Ship, Character)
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
  +-> quest-model (Quest, Location, Transition)
  |     |
  |     +-> parser-qm / parser-qmm
  |     |
  |     +-> formula (lexer, parser, evaluator)
  |           |
  |           +-> engine (QuestEngine)
  |
  +-> galaxy-model (Galaxy, StarSystem, Planet, Facility)
  |     |
  |     +-> galaxy-engine (GalaxyEngine)
  |
  +-> event-model (GameEvent, 18 подтипов)
  |     |
  |     +-> event-engine (InMemoryEventBus, EventStore)
  |
  +-> multiplayer-model (MultiplayerState)
        |
        +-> multiplayer-engine (MultiplayerEngine)
```

**UI слой:**
```
ui-cli (JLine, команды) -> engine, galaxy-engine, player-engine, event-engine, item-model
```

**Интеграция:**
```
app (Main.kt) -> все модули
save-model -> app (GameSaveService, миграции)
```

## Потоки данных

### 1. Загрузка квеста

```
FileQuestSource -> parser-qm -> Quest (model)
                                        |
                                        v
                                   QuestEngine
                                        |
                                        +-> formula (условия)
                                        +-> engine (действия)
                                        +-> event-engine (события)
                                        |
                                        v
                                   PlayerEngine (credits, inventory)
                                        |
                                        v
                                   ui-cli (рендеринг)
```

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
         +-> PlayerSaveSection -> PlayerState -> Inventory, Ship
         +-> QuestSaveSection -> QuestState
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
         +-> PlayerSaveSection -> PlayerState.Active
         +-> QuestSaveSection -> QuestState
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

// 18 подтипов в 4 категориях:
// Quest: QuestStarted, QuestCompleted, QuestFailed, LocationVisited
// Player: PlayerDamaged, PlayerHealed, CreditsChanged, ItemAdded, ItemRemoved
// Galaxy: SystemEntered, PlanetLanded, FuelSpent
// System: GameStarted, GamePaused, GameResumed

InMemoryEventBus(store: EventStore?) {
    // store auto-append after subscriber loop
    // subscribers execute synchronously
}
```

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
- NO `@JsonCreator` — используем default values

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
| `:app` | 12 | save/load round-trip, sections |

## CI/CD (локальный)

```powershell
# Полная сборка
.\gradlew.bat clean build

# Конкретный модуль
.\gradlew.bat :ship-model:test --rerun-tasks

# Сборка дистрибутива
.\gradlew.bat :app:installDist --rerun-tasks

# Запуск
chcp 65001
.\app\build\install\app\bin\app.bat
```
