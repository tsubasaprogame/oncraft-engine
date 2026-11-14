# OnCraft Architecture

Документ описывает текущий код. Датированные ADR, TD и спецификации объясняют историю решений, но не заменяют эту схему.

## 1. Общая схема

```text
JSON content
    │
    ▼
ContentSlices ──► RegistrySlices ──► DomainSlices
                                        │
CoreSlices ─────────────────────────────┤
                                        ▼
                              PlayerSlices ──► SessionSlices
                                                    │
                         ┌──────────────────────────┴──────────────────────────┐
                         ▼                                                     ▼
                  :session-api                                      :render-bridge
                         │                                                     │
                  :ui-desktop                                     JSON Lines / loopback TCP
                                                                             │
                                                                      :render-lwjgl
```

Основные правила:

- модели и движки не зависят от UI;
- UI работает с сессией через `:session-api`, без каста к `SystemSession`;
- внешний клиент получает только DTO из `:render-api`, а не доменные типы;
- игровое время и тики принадлежат ядру, а не Compose или OpenGL;
- состояние сериализуется через Jackson, изменяемые данные отделены от blueprint-описаний.

## 2. Bootstrap и slices

Точка входа — `RootSlices.bootstrap(args)`:

```text
AppConfig.fromArgs
  → CoreSlices.load
  → ContentSlices.load
  → RegistrySlices.load
  → DomainSlices.load
  → PlayerSlices.load
  → SessionSlices.load
  → RootSlices
```

| Модуль | Ответственность |
|---|---|
| `:slices-core` | `AppConfig`, EventBus/EventStore, WorldClock, RNG, TickConfig |
| `:slices-content` | 16 файловых источников контента и player source |
| `:slices-registry` | Typed registries, карты market/stat/social, image manifest, дедупликация и валидаторы |
| `:slices-domain` | `DialogueEngine`, `GalaxyEngine`, `ItemResolver`, `BlueprintSpawner`, `MultiplayerEngine` |
| `:slices-player` | Настройки и фабрики player/dialogue-action объектов; не владеет player state |
| `:slices-session` | Runtime сессии, `SystemSession`, Activity, Market, Social, replay и `GameLoop` |

### Сервисы внутри `:slices-session`

`SystemSession` держит владение фазами, тик и команды игрока; отдельные заботы
вынесены рядом, в `org.oncraft.app.system`:

| Сервис | Ответственность |
|---|---|
| `LootService` | выпадение добычи с погибших и pull-цикл подбора |
| `ModuleWearService` | износ модулей от форсажа; событие, а не запись в инвентарь |
| `PilotSkills` | навыки пилота по блюпринту с кэшем |
| `NavigationSolver` | разрешение целей, упреждение, сид RNG по `systemId + tick + instanceId` |
| `CombatTurnCoordinator` | резолв одного тика боевого хода |
| `HangarTransitionService` | жизненный цикл NPC: ангар ↔ система |

Правило разбиения: сервис получает только то, что ему нужно. `CombatTurnCoordinator`
не знает о фазах мира, `HangarTransitionService` — о боевом состоянии,
`NavigationSolver` — о состоянии сессии вообще.
| `:slices-root` | Корневой контейнер всех slices и единый bootstrap |
| `:session-api` | `FlightSession`, `WorldPhase`, `SessionConstants` и связанные контракты |

`RootSlicesFacade` и старый монолитный `AppContext` отсутствуют. Slices — контейнеры зависимостей; изменяемое runtime-состояние находится внутри конкретных engines/session, а не в data class ссылки на них.

### Контент и реестры

`ContentSlices` создаёт источники: template, item, market, faction, blueprint, module, hull, AI profile, asset defaults, dialogue, player, galaxy, activity, stat config, social config и image manifest.

`RegistrySlices` загружает их один раз при bootstrap. Runtime использует registries, а не повторно читает JSON. Дубликаты отфильтровываются; ошибки источников и валидаторов диагностируются. Текущие проверки включают `AudioIdValidator`, `BlueprintValidator`, `PlaceholderValidator`, `GraphValidator` и `MechanicsValidator`.

### Сессия

`SessionSlices` владеет runtime-объектами и реализует `AutoCloseable`. Закрытие сессии освобождает подписки, включая `ReputationEngineAdapter`. `PlayerEngine` владеет `PlayerState`; `SessionCacheStore` является явной изменяемой границей для кэша систем.

`FlightSession` — внешний контракт системной сессии: состояние, команды, автопилот, посадка, бой, игровое время и NPC registry. `advanceTime(seconds)` меняет только `GameTime`; его нельзя заменять серией `tick(n)`, которая продвигает весь мир.

## 3. Игровой цикл и потоки

`GameLoop` находится в `:slices-session`. Логические тики не создаются `LaunchedEffect` и не зависят от FPS. В headless-режиме тот же цикл запускает `:render-bridge`.

Для внешнего рендера порядок такой:

1. сетевой reader разбирает JSON Lines и проверяет сообщение;
2. `CommandGate` валидирует и ставит команду в очередь;
3. на границе игрового цикла `BridgeRuntime` извлекает команды и применяет их к сессии;
4. повтор `commandId` не выполняет команду повторно;
5. `SnapshotMapper` создаёт DTO текущего состояния;
6. writer отправляет снапшоты клиентам;
7. клиент интерполирует снапшоты, а OpenGL-вызовы выполняет только поток, владеющий GL-контекстом.

Writer использует блокирующую очередь вместо периодического polling. Неожиданные transport errors логируются; корректное закрытие не выдаётся за сбой.

## 4. Внешний render-протокол

| Модуль | Роль |
|---|---|
| `:render-api` | `RenderSnapshot`, `RenderCommand`, `CommandAck`, `RenderProtocolError`, `RenderJson`, лимитированный reader |
| `:render-bridge` | Headless-ядро, `GameLoop`, `CommandGate`, snapshot mapping и TCP server |
| `:render-lwjgl` | Отдельный процесс: TCP client, interpolation, GLFW, OpenGL 3.3 и UI взаимодействия |

`RENDER_SCHEMA_VERSION = 1`. Несовместимая версия отклоняется с `INCOMPATIBLE_SCHEMA`. Закрытие соединения отображается клиентом как `DISCONNECTED`.

Команды:

- мир и бой: `START_TURN`, `SET_AUTOPILOT`, `START_COMBAT`, `SET_WEAPON_TARGET`, `CLEAR_WEAPON_TARGET`;
- перемещение между состояниями: `REQUEST_LANDING`, `COMPLETE_LANDING`, `TAKEOFF`, `ENTER_FACILITY`, `LEAVE_FACILITY`;
- диалоги: `START_HUB_DIALOGUE`, `CHOOSE_DIALOGUE`, `CLOSE_DIALOGUE`;
- Activity: `ACCEPT_ACTIVITY`, `CHOOSE_ACTIVITY`, `TURN_IN_ACTIVITY`;
- рынок: `BUY_MARKET_ITEM(targetId=templateId, quantity>0)`, `SELL_MARKET_ITEM(targetId=instanceId, quantity>0)`.

`RenderMarketOffer` дополнительно содержит `stock` (`null` означает бесконечный остаток), `sellPrice` и `sellableInstanceIds`. `MarketSlices` владеет рыночными остатками и под одним mutex атомарно применяет успешную покупку или продажу к игроку и остатку; после сделки текущий снимок рынков заменяется новым неизменяемым снимком.

Очередь pending-команд сервера ограничена 1024 элементами. При переполнении новая команда отклоняется с `COMMAND_QUEUE_FULL`. Клиент ограничивает собственный список неподтверждённых команд; вытесненная команда завершается локальным отказом `COMMAND_QUEUE_OVERFLOW`, а не остаётся «вечно отправленной». При формировании снапшота durability модуля читается один раз на снапшот и используется согласованно для состояния слотов и оружия.

Это локальный транспорт ядро ↔ визуальный клиент, **не** сетевой multiplayer. Подробная приёмка — [docs/render-acceptance.md](docs/render-acceptance.md).

### Кооперативная сеть

Отдельный канал того же уровня, но другая задача: не кадры, а действия игроков.

#### Два канала и правило выбора

Целевая архитектура — **два транспорта с разными ролями**. Выбор определяется
ценой потери сообщения, а не типом игры:

| Канал | Транспорт | Что несёт | Цена потери |
|---|---|---|---|
| Сервер ↔ тонкий клиент | **TCP** | лобби, состав, старт матча, приказы хода, результаты, сохранения, чат | ломает состояние |
| Между игроками в матче | **UDP** | позиция, курс, скорость, ввод в реальном времени | допустима, сглаживается |

Правило: **TCP — то, что нельзя потерять; UDP — то, что можно потерять.**

Приказ хода идёт по TCP, потому что потерянная команда не выполнится
и игрок не поймёт почему. Позиция машины в заезде идёт по UDP, потому что
пропущенный кадр восстанавливается интерполяцией, а следующее сообщение
придёт через 16 мс.

Состояние на 2026-11-13: реализован **только TCP**, UDP отсутствует
(ни `DatagramSocket`, ни `DatagramChannel` в коде нет). UDP вводится после
офлайн-прототипа гонки или шутера: формат пакета должен диктоваться полями
симуляции, которых пока нет.

Критерий ввода UDP: непрерывное движение с частотой ≥ 20 Гц, где потеря
отдельного пакета не ломает игру. Пошаговые ходы под него не попадают.
Оба канала живут за общим `NetworkTransport` — правила не должны знать,
какой транспорт под ними.

#### Реализованный TCP-канал

- Контракт живёт в `:multiplayer-model`: `NetworkTransport`, `NetworkMessage` (JSON Lines,
  `schemaVersion = 1`), `NetworkCodec`, `MultiplayerInbox`, `CoopStatus`.
- Реализация — в `:multiplayer-engine`: `TcpCoopHost` и `TcpCoopClient`. Рукопожатие
  (`hello`/`welcome`) синхронное в конструкторе клиента: объект либо подключён
  и знает свой `playerId`, либо конструктор бросил.
- Доставка **at-least-once**: каждое действие несёт `messageId`, повтор гасится
  `MultiplayerInbox` по паре `senderId + messageId` — то же правило идемпотентности,
  что у `CommandGate` в рендер-мосте.
- `RemoteActionApplier` переводит `activity.choose`, `activity.input`, `activity.minigame`,
  `activity.accept`, `activity.abandon` в вызовы `ActivitySlices`. Неизвестное действие
  учитывается в отчёте, а не бросает: сторона могла обновиться раньше.
- `GameLoop` дренит сеть в `loop()` **до** пачки тиков, но не в `runOnce()`: шаг симуляции
  не должен зависеть от сокета, иначе реплей перестанет быть детерминированным.
- Пачка ограничена `MAX_BATCH = 1024` — то же число, что у `CommandGate`.
- `CoopStatus` отдаёт интерфейсу `canAct` и `blockedReason`: решение «можно ли действовать»
  считается в одном месте, чтобы панели не разошлись.

Хост только маршрутизирует. Чей ход и какая инициатива — правила в `:multiplayer-engine`
и `PlayerState.group`, а не в транспорте.

## 5. Сохранения и replay

### Обычный save

`:save-model` хранит `GameSave`:

```text
formatVersion + savedAt + playerName + metadata + sections
```

`SaveFormat.CURRENT_VERSION = 1`. Production регистрирует секции `player`, `galaxy`, `rng`, `multiplayer`, `instances`, `market`. Отдельной `quest`/`mission` секции нет: прогресс Activity находится внутри player state.

Запись выполняется в `<slot>.json.tmp`, затем `ATOMIC_MOVE` с `REPLACE_EXISTING`; при отсутствии atomic move используется обычный `REPLACE_EXISTING`. В production `SaveMigrator` создан с пустым списком миграций и текущей версией 1 — миграций v1→v2→v3 в активном коде нет.

### Replay-autosave

Это отдельный формат `:replay-model`, также версии 1:

- `autosave.json` — tick, seed, systemId, JSON-строки system/player state и createdAtUtc;
- `autosave.json.bak` — предыдущий снапшот;
- `commands.json` — команды после снапшота.

Autosave и обычный `GameSave` нельзя смешивать или версионировать как один формат. Подробности — [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md).

## 6. Аудио

```text
:ui-desktop ───┐
               ├──► :audio-openal ──► :audio-engine ──► :core
:render-lwjgl ─┘             │
                             └──► LWJGL OpenAL/stb + JLayer + jFLAC
```

`AudioEngine` и `AudioBackend` не содержат нативных зависимостей. `OpenAlBootstrap.install()` вызывается только в точках входа UI. До установки backend работает безопасный `NoopAudioBackend`.

Один daemon-поток владеет device/context и всеми AL-вызовами. Остальные потоки отправляют команды в очередь. Общий пул — 32 source; короткие эффекты кэшируются, музыка и потоки декодируются порциями. WAV, MP3, OGG и FLAC читаются без JavaSound и `mp3spi`.

## 7. UI и тестируемость

- `:ui-desktop` — Compose Desktop; доменные сессии доступны через контракты, а не через implementation casts.
- `:render-lwjgl` — отдельный процесс и отдельный GL-контекст; Compose↔OpenGL interop не используется.
- `ui-desktop/src/test` содержит JVM, Compose/UI и навигационные тесты. Утверждение «UI не тестируется» устарело.
- Для `render-api`, `render-bridge`, `render-lwjgl` включены JaCoCo gates: LINE ≥ 80%, BRANCH ≥ 75%.
- GL-only `GlRenderer` и `LwjglMain` исключены из coverage, поэтому ручная визуальная приёмка остаётся необходимой.

## 8. Инварианты при изменениях

1. Не добавлять зависимости доменных модулей на Compose, LWJGL или OpenAL.
2. Не передавать доменные типы через render TCP — расширять версионированные DTO.
3. Новые поля JSON получают default; несовместимое изменение save требует явного версионирования и миграции.
4. Не продвигать мир из render/UI-кадра; команды применяются на границе игрового цикла.
5. Повторная доставка `commandId` не должна повторять эффект.
6. Не использовать wall clock и глобальный `Random` там, где результат попадает в симуляцию или replay.
7. Все GL-вызовы — только в GL-потоке, все AL-вызовы — только в audio-потоке.
8. После изменения сериализуемых data classes выполнить соответствующие тесты с `--rerun-tasks`.
