# OnCraft Quest Manager

Модульный Kotlin/Gradle проект для создания текстовых RPG-квестов с элементами Space Rangers.

## Возможности

- **Квесты** в формате .qm (JSON) с локациями, переходами, условиями и действиями
- **Галактическая карта**: системы, маршруты, топливо, планеты
- **Планеты** с заведениями (космопорт, рынок, бар, верфь, больница, банк, правительство)
- **Язык формул** для условий переходов и действий
- **Персонажи и корабли** с характеристиками, здоровьем, щитами, топливом
- **Инвентарь** с предметами, стеками, статистикой
- **Система событий** (EventBus) для связи модулей
- **Сохранение/загрузка** с миграцией форматов и атомарными записями
- **Мультиплеер** (заглушка для offline-режима)
- **CLI-интерфейс** (JLine, UTF-8) с цветным выводом
- **i18n**: en, ru, zh, es, de, fr, pt-BR, ja, ko, it
- **200+ тестов**

## Быстрый старт

**Требования:**
- JDK 17+
- Gradle 8.13+

**Windows (PowerShell):**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat build
.\gradlew.bat :app:installDist --rerun-tasks
chcp 65001
.\app\build\install\app\bin\app.bat
```

**Linux/macOS:**
```bash
./gradlew build
./gradlew :app:installDist --rerun-tasks
./app/build/install/app/bin/app
```

## Первая игра

```
> help
> map
> goto 1
> system
> land 1
> visit 1
> leave
> takeoff
> start example.qm
> choose 1
> status
> exit
```

## Структура проекта

### Ядро

| Модуль | Назначение | Зависит от |
|--------|-----------|------------|
| `:core` | Ошибки (OnCraftError, Result<T>), JSON-утилиты | — |
| `:i18n` | Многоязычность (MessagesRegistry, 10 языков) | `:core` |

### Модели данных

| Модуль | Назначение | Зависит от |
|--------|-----------|------------|
| `:entity-model` | Базовые сущности (Entity, LivingEntity, Ship, Character) | `:core` |
| `:template-model` | Шаблоны (Template, CharacterTemplate, ShipTemplate, ItemTemplate) | `:core`, `:entity-model` |
| `:item-model` | Предметы (ItemInstance, ItemFactory) | `:core`, `:template-model` |
| `:inventory-model` | Инвентарь (Inventory, immutable stacking) | `:core`, `:item-model` |
| `:quest-model` | Квесты (Quest, Location, Transition, Parameter) | `:core` |
| `:formula` | Язык формул (lexer, parser, evaluator) | `:core` |
| `:galaxy-model` | Галактика (Galaxy, StarSystem, Planet, Facility) | `:core` |
| `:player-model` | Состояние игрока (PlayerState, Inventory, Ship) | `:core`, `:inventory-model`, `:ship-model` |
| `:multiplayer-model` | Мультиплеер (MultiplayerState) | `:core` |

### Движки

| Модуль | Назначение | Зависит от |
|--------|-----------|------------|
| `:event-model` | События (GameEvent, 18 подтипов, EventBus) | `:core` |
| `:event-engine` | EventBus реализация (InMemoryEventBus, EventStore) | `:event-model` |
| `:parser-qm` | Парсер .qm файлов | `:core`, `:quest-model` |
| `:parser-qmm` | Парсер .qmm файлов | `:core`, `:quest-model` |
| `:engine` | QuestEngine, действия, условия | `:core`, `:quest-model`, `:formula` |
| `:galaxy-engine` | GalaxyEngine (перемещение, топливо, планеты) | `:core`, `:galaxy-model`, `:event-engine` |
| `:player-engine` | PlayerEngine (credits, inventory, reputation) | `:core`, `:player-model`, `:event-engine` |
| `:multiplayer-engine` | MultiplayerEngine (offline stub) | `:core`, `:multiplayer-model` |
| `:character-model` | Персонажи (CharacterInstance, Factory, Resolver) | `:core`, `:entity-model`, `:template-model` |
| `:ship-model` | Корабли (ShipInstance, Factory, Resolver) | `:core`, `:entity-model`, `:template-model` |

### Сохранение и UI

| Модуль | Назначение | Зависит от |
|--------|-----------|------------|
| `:save-model` | Save system (GameSaveService, миграции v1->v2->v3, атомарные записи) | `:core` |
| `:ui-cli` | CLI-интерфейс (JLine, команды, рендеринг) | `:core`, `:engine`, `:quest-model`, `:galaxy-engine`, `:player-engine`, `:event-engine`, `:item-model` |
| `:app` | Точка входа (Main.kt, FileSources, интеграция) | все модули |

## Архитектура

### Модульность

Проект строго модулярен. Каждый модуль зависит только от нижестоящих:

```
core -> entity-model -> template-model -> item-model -> inventory-model -> player-model
                                                        -> ship-model
core -> quest-model -> parser-qm/parser-qmm -> engine -> ui-cli -> app
core -> galaxy-model -> galaxy-engine -> app
core -> player-model -> player-engine -> ui-cli
core -> event-model -> event-engine -> player-engine, galaxy-engine, engine
core -> save-model -> app
```

**Запрещённые зависимости:**
- Верхние модули не зависят от нижних
- :app не зависит напрямую от :engine, :formula, :parser-*, :quest-model, :galaxy-*, :player-*, :multiplayer-*, :entity-model, :template-model, :item-model, :inventory-model, :character-model, :ship-model, :event-*, :ui-cli
- :save-model не знает про конкретные модели (миграции через JsonNode)

### Save Format Migrations

| Версия | Изменение |
|--------|----------|
| v1 | Базовый формат |
| v2 | Inventory: `Map<String, Int>` -> `{"slots": {...}}` |
| v3 | Ship: `shipId: String` -> `ship: ShipInstance?` |

Миграции применяются автоматически при загрузке save.

### События

EventBus с 18 типами событий в 4 категориях:
- **Quest**: QuestStarted, QuestCompleted, QuestFailed, LocationVisited
- **Player**: PlayerDamaged, PlayerHealed, CreditsChanged, ItemAdded, ItemRemoved
- **Galaxy**: SystemEntered, PlanetLanded, FuelSpent
- **System**: GameStarted, GamePaused, GameResumed

## Зависимости

| Библиотека | Версия | Назначение |
|-----------|--------|-----------|
| Kotlin | 2.1.20 | Язык |
| Gradle | 8.13 | Сборка |
| Jackson | 2.18.2 | JSON сериализация |
| JLine | 3.29.0 | CLI терминал |
| JUnit 5 | 5.11.4 | Тесты |
| Kotlin Coroutines | 1.10.1 | Асинхронность |

## Тесты

```powershell
# Все тесты
.\gradlew.bat test

# Конкретный модуль
.\gradlew.bat :ship-model:test --rerun-tasks
.\gradlew.bat :save-model:test --rerun-tasks
.\gradlew.bat :player-model:test --rerun-tasks

# Сборка всех модулей
.\gradlew.bat build
```

## Документация

- [ARCHITECTURE.md](ARCHITECTURE.md) — архитектура и потоки данных
- [docs/QUESTS.md](docs/QUESTS.md) — создание квестов
- [docs/GALAXY.md](docs/GALAXY.md) — создание галактики
- [docs/CLI.md](docs/CLI.md) — справочник команд
- [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md) — формат сохранений и миграции

## Лицензия

Уточняется.

## Статус

Активный проект. Ядро готово, идёт разработка миссий.
