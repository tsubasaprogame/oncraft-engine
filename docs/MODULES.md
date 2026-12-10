# Модули OnCraft

Фактический список задаётся в `settings.gradle.kts`. Сейчас в нём 71 уникальный Gradle-модуль. Ниже они сгруппированы по назначению; это не утверждение, что каждый модуль зависит от всех остальных в своей группе.

## Инфраструктура

| Модуль | Назначение |
|---|---|
| `:core` | `Result`, ошибки, JSON/общие утилиты, `AssetRef`, настройки и архитектурные проверки |
| `:i18n` | Локализация и ресурсы сообщений |
| `:event-model` | Типы игровых событий и фабрики |
| `:event-engine` | Синхронный `InMemoryEventBus`, EventStore и подписки |
| `:tick-model` | Игровое время, tick configuration, accumulator и TimeScale |
| `:formula` | Разбор и вычисление формул |
| `:content-validator` | Проверки ссылок, графов Activity, placeholders, mechanics и аудио |

## Физика

| Модуль | Назначение |
|---|---|
| `:physics` | Детерминированная 2D-физика на JVM: формы, контакты, CCD, broadphase и cross-machine determinism-тесты |
| `:physics-jolt` | Opt-in 3D-бэкенд Jolt Physics: тела, формы, слои, CCD, raycast, контакты и fixed-step accumulator |

## Модели данных

| Модуль | Назначение |
|---|---|
| `:entity-model` | Базовые сущности, координаты и слоты |
| `:template-model` | Шаблоны предметов, кораблей и персонажей, `TemplateRegistry` |
| `:item-model` | `ItemInstance`, создание и разрешение предметов |
| `:inventory-model` | Immutable inventory и операции со стеками |
| `:character-model` | Экземпляры персонажей |
| `:ship-model` | `ShipInstance`, состояние корабля и связанные операции |
| `:blueprint-model` | Ship/NPC blueprints, модули, корпуса и registries |
| `:space-model` | Системы, планеты, луны, станции, facilities и навигация |
| `:system-state` | Состояние активной системы, корабли в пространстве и loot |
| `:galaxy-model` | Галактика, направленные маршруты и `GalaxyState` |
| `:player-model` | `PlayerState`, Activity progress, флаги, инвентарь и корабль игрока |
| `:multiplayer-model` | Модели режимов и состояния multiplayer |
| `:dialogue-model` | Диалоги, узлы, выборы, условия и действия |
| `:world-model` | Persistent instances, NPC goals/state и модели живого мира |
| `:reputation-model` | Репутация, правила и пороги |
| `:faction-model` | Фракции и `FactionRegistry` |
| `:combat-model` | Combat state/plans, оружие, выстрелы и AI-профили |
| `:activity-model` | `Activity`, `Step`, `Choice`, действия, условия, финалы и экранные конфиги |
| `:stat-model` | Параметры, ресурсы, пороги и stat configs |
| `:social-model` | Социальные действия, эффекты, риски и конфиги |
| `:market-model` | Рынки и предложения |
| `:replay-model` | Autosave, snapshots, command log и replay contracts |
| `:scene-model` | Versioned scene document (v1), atomic loader/saver, reflection-дескрипторы и deterministic prefabs (`ScenePrefab` v1 + instantiator) |
| `:minigame-model` | Контракт мини-игр и их реализации без зависимости от Activity/UI |

## Движки предметной области

| Модуль | Назначение |
|---|---|
| `:flight-engine` | Движение, инерция, команды и автопилот |
| `:blueprint-engine` | Спавн по blueprints, loot и asset defaults |
| `:galaxy-engine` | Маршруты, прыжки, топливо и состояние галактики |
| `:player-engine` | Изменение и восстановление `PlayerState` |
| `:multiplayer-engine` | Offline-заглушка multiplayer; сетевой игры нет |
| `:dialogue-engine` | Dialogue sessions, условия и реестр диалогов |
| `:world-engine` | Persistent instances, LOD, агрегатная симуляция и NPC world logic |
| `:reputation-engine` | Правила изменения и затухания репутации |
| `:combat-engine` | Разрешение боя, урон, выстрелы и боевые задачи |
| `:activity-engine` | Переходы Activity, действия, статы, логи и финалы |
| `:stat-engine` | d20, критические исходы и изменения статов |
| `:social-engine` | Социальные проверки, эффекты и свидетели |
| `:market-engine` | Покупка и продажа |

## Bootstrap и runtime

| Модуль | Назначение |
|---|---|
| `:app` | Минимальный entry point, регистрация save-секций и прикладные адаптеры |
| `:session-api` | `FlightSession`, `WorldPhase`, `SessionConstants`, quest/session contracts |
| `:slices-core` | `AppConfig`, CoreSlices, EventBus, WorldClock, RNG и TickConfig |
| `:slices-content` | 16 источников JSON/player content |
| `:slices-registry` | Typed registries, дедупликация, image manifest и запуск валидаторов |
| `:slices-domain` | Сборка dialogue/galaxy/item/blueprint/multiplayer engines |
| `:slices-player` | Настройки и фабрики player/dialogue-action объектов |
| `:slices-session` | Runtime session, `SystemSession`, Activity/Market/Social, replay и `GameLoop` |
| `:slices-root` | `RootSlices.bootstrap(args)` и корневой контейнер зависимостей |

Последовательность сборки:

```text
Core → Content → Registry → Domain → Player → Session → Root
```

## Activity tooling

| Модуль | Назначение |
|---|---|
| `:primitive-annotation` | Аннотация `@PrimitiveDoc` для каталога квестовых примитивов |
| `:primitive-catalog` | Модель и тесты каталога примитивов |
| `:primitive-catalog-ksp` | KSP-процессор каталога |

## UI, аудио и внешний рендер

| Модуль | Назначение |
|---|---|
| `:ui-desktop` | Compose Desktop, экраны игры, sandbox/model editor и JVM/Compose UI tests |
| `:audio-engine` | Нативно-независимый `AudioEngine`, backend contract, streams и playlists |
| `:audio-openal` | OpenAL backend, audio thread, source pool и PCM-декодеры |
| `:render-api` | Версионированные DTO и JSON Lines protocol primitives |
| `:render-bridge` | Headless GameLoop, command gate, snapshot mapper и loopback TCP server |
| `:render-lwjgl` | Отдельный GLFW/OpenGL-клиент, interpolation, камера и benchmark |
| `:race-demo` | Запускаемая Jolt-симуляция гонки и публикация render snapshot для нативного клиента |
| `:race-rules` | Чистые tick-правила гонки: countdown, круги, лучший круг, standings и waypoint AI |
| `:forza-telemetry` | Парсер Forza data-out и офлайн-оценка пресета автомобиля |
| `:packaging` | Детерминированный переносимый Windows-архив race demo: layout, manifest и тесты без GPU |

Render TCP не относится к `:multiplayer-engine`: это локальный транспорт между ядром и визуальным клиентом.

## Направление зависимостей

```text
core / models
      ↓
engines / content-validator
      ↓
slices / session-api
      ↓
app / render-bridge / ui-desktop
      ↓
render-lwjgl (клиент внешнего процесса)
```

Фактические зависимости каждого модуля нужно смотреть в его `build.gradle.kts`. Доменные модели и engines не должны зависеть от `ui-desktop`, `render-lwjgl` или `audio-openal`.

## Удалённые модули

`:quest-model`, `:parser-qm`, `:parser-qmm`, `:mission-model`, `:mission-engine`, старый `:engine`, `:ui-cli` и `:grid-model` удалены. Activity заменяет старые quest/mission-системы; пространственная модель находится в `:space-model` и `:system-state`.
