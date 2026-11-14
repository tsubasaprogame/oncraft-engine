# OnCraft — AI Context

Компактный контекст для новой рабочей сессии. Обновлять при изменении архитектурных инвариантов, а не после каждого TD. История — `docs/HISTORY.md`, статусы задач — `docs/TD-REGISTRY.md` и `docs/ROADMAP.md`.

## Проект

- OnCraft: одиночная космическая RPG, Activity-квесты, полёт, пошаговый бой, корабль и живой мир.
- Kotlin 2.1.20, JVM 17, Gradle Wrapper, Jackson, Compose Desktop, LWJGL 3, OpenAL.
- Точная конфигурация: `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`.
- Старые `:quest-model`, `:parser-qm`, `:parser-qmm`, `:mission-*`, `:ui-cli`, `QuestEngine`, `QuestLoader`, `RootSlicesFacade` и `:grid-model` удалены. Не использовать их в новом коде и не восстанавливать из старых документов.

## Bootstrap

```text
RootSlices.bootstrap(args)
  → AppConfig
  → CoreSlices
  → ContentSlices
  → RegistrySlices
  → DomainSlices
  → PlayerSlices
  → SessionSlices
```

- `ContentSlices`: 16 источников — template, item, market, faction, blueprint, module, hull, AI profile, asset, dialogue, player, galaxy, activity, stat, social, image manifest.
- `RegistrySlices`: typed registries + market/stat/social maps + image manifest; дедупликация и валидаторы.
- `DomainSlices`: только `dialogueEngine`, `galaxyEngine`, `itemResolver`, `blueprintSpawner`, `multiplayerEngine`.
- `SessionSlices`: runtime, `AutoCloseable`; `GameLoop` находится здесь. Содержит `coopStatus()` и опциональный `remoteActions`; в одиночной игре он `null`.
- `PlayerState` принадлежит `PlayerEngine`, а не slices-контейнеру.

## Главные границы

### UI ↔ домен

- Compose использует `:session-api` и `FlightSession`, не кастует к `SystemSession`.
- `advanceTime(seconds)` меняет только игровое время. Не заменять на `tick(n)`.
- Доменные изменения, которые должен увидеть Compose, требуют события/observable-состояния; обычный `var` сам по себе recomposition не вызовет.
- UI-тесты есть в `ui-desktop/src/test`. Canvas-жесты тестируются через координаты и `waitForIdle()`, а не только `performClick()` на семантическом узле.

### Ядро ↔ внешний рендер

- `:render-api`: DTO и `RENDER_SCHEMA_VERSION = 1`.
- `:render-bridge`: headless GameLoop + loopback JSON Lines/TCP + `CommandGate`.
- `:render-lwjgl`: отдельный процесс и GL-контекст.
- TCP не является сетевым multiplayer.
- Команды применяются на границе цикла, повтор `commandId` идемпотентен.
- Pending queue сервера: 1024; переполнение — `COMMAND_QUEUE_FULL`. Клиентский eviction — `COMMAND_QUEUE_OVERFLOW`.
- Другие важные коды: `DISCONNECTED`, `INCOMPATIBLE_SCHEMA`.
- Writer работает через blocking queue; transport errors диагностируются.
- GL вызывается только в GL-потоке. Сетевой reader не трогает GL.

### Кооперативная сеть

Целевая архитектура — **два канала с разными ролями**. Канал выбирается по цене потери
сообщения, а не по типу игры.

| Канал | Транспорт | Что несёт | Почему |
|---|---|---|---|
| Сервер ↔ тонкий клиент | **TCP** | лобби, состав, старт матча, приказы хода, результаты, сохранения, чат | потеря ломает состояние: ход не выполнен, матч не начался, прогресс расходится |
| Между игроками в матче | **UDP** | позиция, курс, скорость, ввод в реальном времени | потеря допустима: пропущенный кадр сглаживается интерполяцией, а следующее сообщение придёт |

Правило: **TCP — то, что нельзя потерять; UDP — то, что можно потерять.**

Текущее состояние на 2026-11-13:

- Реализован **только TCP** — `TcpCoopHost` / `TcpCoopClient`, JSON Lines, `schemaVersion = 1`.
  Это канал сервер ↔ клиент: хост выдаёт `playerId`, знает `participants()` и маршрутизирует.
- **UDP не реализован.** `DatagramSocket` / `DatagramChannel` в проекте отсутствуют.
- UDP берётся в работу **после офлайн-прототипа гонки или шутера**: формат пакета
  диктуется полями симуляции, которых сейчас нет.

Критерий, по которому UDP вводится: непрерывное движение с частотой ≥ 20 Гц,
где потеря отдельного пакета не ломает игру. Пошаговые ходы под этот критерий не попадают.

Оба канала живут за общим `NetworkTransport` — правила активности не должны знать,
TCP там или UDP. Конкретика реализации TCP-канала:

- Контракт: `:multiplayer-model` (`NetworkTransport`, `NetworkCodec`, `MultiplayerInbox`, `CoopStatus`).
- Доставка at-least-once; повтор гасится по `senderId + messageId`.
- `RemoteActionApplier` — единственный вход сетевых действий в `ActivitySlices`.
- Дренаж — в `GameLoop.loop()` до тиков, **не** в `runOnce()`.
- Пачка ограничена `MAX_BATCH = 1024` — симметрично `CommandGate`.
- Решение «чей ход» живёт в правилах, не в транспорте.

### Save ↔ replay

- Обычный `GameSave`: `formatVersion`, `savedAt`, `playerName`, `metadata`, `sections`.
- `SaveFormat.CURRENT_VERSION = 1`; production migrations list пуст. Не описывать несуществующие v2/v3/v4 как текущие.
- Секции: `player`, `galaxy`, `rng`, `multiplayer`, `instances`. Activity сохраняется в player state, отдельной quest-секции нет.
- Replay-autosave — отдельный формат v1: `autosave.json`, `.bak`, `commands.json`.
- Атомарная запись: `.tmp` → `ATOMIC_MOVE`, fallback `REPLACE_EXISTING`.

### Аудио

- Публичный API — `:audio-engine`; production backend — `:audio-openal`.
- `OpenAlBootstrap.install()` только в `:ui-desktop` и `:render-lwjgl`.
- Все AL-вызовы — один audio daemon thread. Домен не импортирует OpenAL.
- До установки backend безопасно работает no-op.

## Activity: быстрые ориентиры

- Один JSON в `content/activities/` = одна `Activity`.
- Обязательные поля: `id`, `kind`, `title`, `steps`, `source`.
- `kind`: `STORY`, `LORE`, `WORK`, `EVENT`; `source`: `DIALOGUE`, `STATION`, `PLANET`, `EVENT`.
- `Step`: `condition`, `onComplete`, `choices`, `nextStepId`, плюс scene/day/input/image/location/minigame и conditional transitions.
- `Choice` находится внутри step, не на верхнем уровне Activity.
- `SET_FLAG` использует `key` и `value`; глобальные флаги — `PlayerState.flags`.
- Числовые локальные статы — `ActiveActivity.questStats`; строковые — `stringStats`.
- `compilerLines` — массив строк, `authorLines`/`customerLines` — map.
- Формат и пример: `docs/QUESTS.md`.

## Частые инварианты

1. JSON: `@JsonCreator` + `@JsonProperty`, default values, `@get:JsonIgnore` для computed, unknown properties игнорируются.
2. Blueprint описывает шаблон; изменяемое состояние живёт отдельно.
3. Float-path используется для интерполяции (`positionFloat`), не округлять позицию ради рендера.
4. Симуляция и replay не должны зависеть от wall clock, порядка `HashMap` или `Random.Default`.
5. Боевой расчёт — resolve-then-render: урон применяется синхронно, выстрелы затем воспроизводятся по `delayTicks`.
6. Не возвращать legacy CLI/QM/mission API ради старых инструкций.
7. Не считать старые TD/ADR/spec текущим статусом: сначала сверить код.

## Команды

```powershell
# Основной UI
.\gradlew.bat :ui-desktop:run --console=plain

# Внешний рендер, два терминала
.\gradlew.bat :render-bridge:run --console=plain
.\gradlew.bat :render-lwjgl:run --console=plain

# Точечные тесты
.\gradlew.bat :activity-engine:test :save-model:test :ui-desktop:test
.\gradlew.bat :render-api:check :render-bridge:check :render-lwjgl:check

# Полный прогон — только когда нужен его фактический результат
.\gradlew.bat test --console=plain
```

Не копировать старые счётчики тестов как текущий факт. После изменения data class использовать `--rerun-tasks` для затронутых тестов. Проверки render и известный нативный сбой зафиксированы в `docs/render-acceptance.md`.
