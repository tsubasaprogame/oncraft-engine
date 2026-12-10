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
                         +----------------------------+----------------------------+
                         |                            |                            |
                  :session-api              :render-bridge          :net-mode / :net-prediction / :net-render-demo
                         |                            |                            |
                  :ui-desktop          JSON v1 / binary v2                 loopback TCP
                                                      |
                                     +----------------+----------------+
                                     |                                 |
                              :render-lwjgl                 render-client-rs (wgpu)
                                                                         |
                                                                oncraft-native.exe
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
7. клиенты интерполируют снапшоты; GL-вызовы выполняет только поток, владеющий GL-контекстом, а wgpu-вызовы — только поток, владеющий device/queue.

Writer использует блокирующую очередь вместо периодического polling. Неожиданные transport errors логируются; корректное закрытие не выдаётся за сбой.

## 4. Внешний render-протокол

| Модуль | Роль |
|---|---|
| `:render-api` | `RenderSnapshot`, `RenderCommand`, `CommandAck`, `RenderProtocolError`, `RenderJson`, лимитированный reader |
| `:render-bridge` | Headless-ядро, `GameLoop`, `CommandGate`, snapshot mapping и TCP server |
| `:render-lwjgl` | Отдельный процесс: TCP client, interpolation, GLFW, OpenGL 3.3 и UI взаимодействия |
| `render-client-rs` | Rust/wgpu-клиент `oncraft-native.exe`: окно, interpolation, PBR/CSM/terrain/skinning, GPU probes и render report |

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

### 4.1 Rust/wgpu-клиент

`render-client-rs` — отдельный Cargo workspace, который подключается к тому же loopback TCP и не разделяет доменные типы с Kotlin:

| Crate | Роль |
|---|---|
| `wgpu-renderer` | Render graph, PBR, CSM, HDR, terrain, vegetation, water, sky, particles, TAA, GPU skinning, motion vectors |
| `native` | `oncraft-native.exe`: wgpu window, snapshot interpolation, input и CLI |
| `render-assets` | OCPK reader/registry, GPU residency, leases, hot reload, PNG/KTX2 texture upload |
| `render-streaming` | OCPK cell loading, GPU asset leases, deterministic unload and cell CLI |
| `render-import` | Deterministic glTF/GLB import, image decode, meshopt LOD and CLI |
| `render-pack` | OCPK v1 writer, atomic deterministic pack cook and glTF bridge |
| `render-report` | Headless acceptance report и same-adapter golden frames |

Правила:

- JSON v1 остаётся базовым контрактом; binary v2 — opt-in и не заменяет v1.
- GPU-вызовы выполняет только поток, владеющий device/queue; Compose↔wgpu interop не добавлять.
- Skinned-сущности идут additive-каналом; skinned depth prepass и velocity используют общие depth/velocity targets.
- Golden frames сравниваются только на одном адаптере; кросс-адаптерный CI-гейт не используется.
- GPU-пробы (`--ignored --nocapture`) требуют реального адаптера и не входят в обычный CI.

### 4.2 Сетевой режим

Сетевой режим не использует render TCP как игровой транспорт:

```text
:net-protocol (schema v1) ──► :net-mode (loopback TCP, host-authoritative)
                                      │  canonical WorldSnapshot
                    ┌─────────────────┴─────────────────┐
                    ▼                                   ▼
   :net-render-demo (RenderSnapshot)      :net-prediction (opt-in prediction/replay)
                    │                                   │
                    ▼                                   ▼
      :render-bridge / native client          predicted WorldSnapshot (not wired yet)
```

- `:net-mode` применяет input в стабильном порядке player/sequence и рассылает канонические snapshots.
- `:net-prediction` — детерминированный client-side prediction/reconciliation foundation: bounded history, replay, error metrics; протокол и render contract не меняет.
- `:net-render-demo` — demo-слой; native-окно read-only для мира, кроме `SET_VEHICLE_INPUT`, который маппится в `thrust`/`turn`/`brake`.
- В транспорте нет rollback, interpolation, NAT traversal, auth и dedicated server; prediction foundation ещё не подключён к render demo.

### 4.3 Жанрово-нейтральные фундаменты

Эти модули не входят в bootstrap и не зависят от UI/рендера:

- `:ecs-core` — entity/component world с generation и deferred commands;
- `:pathfinding` — grid/hex/graph A*, flow fields;
- `:procgen` — SplitMix64, seeded collections/tables, dungeon generator;
- `:behavior-tree`, `:steering` — NPC decision/movement;
- `:turn-scheduler`, `:card-core` — turn-based/card genres;
- `:input-actions` — абстрактный ввод и контексты;
- `:race-rules` — чистые правила гонки.

Общее правило: детерминизм, отсутствие wall clock/RNG/hash-order, отсутствие платформенных зависимостей.

### 4.4 AI runtime

`:ai-core` задаёт provider-neutral `AiRuntime`, conversations, tool definitions/registry и orchestrator. `:ai-openai` реализует Chat Completions через JDK `HttpClient`, включая SSE streaming и tools. `:ai-onnx` даёт CPU-only ONNX Runtime tensor/session-фундамент для будущего локального text-адаптера; он не реализует `AiRuntime` и не содержит tokenizer. Модели, ключи и реальная сеть в тесты не входят; offline fallback остаётся обязательным.

### 4.5 ECS persistence

`:ecs-save` — отдельный versioned JSON v1 snapshot/restore для `:ecs-core`:

- `ComponentCodec<T>` и неизменяемый `EcsCodecRegistry`;
- exact entity index/generation, empty entities и free slots;
- deterministic field/key/entry order; `save → load → save` даёт идентичный JSON;
- unknown component policy (`FAIL` по умолчанию, `SKIP` явно);
- systems, schedules, command buffers и reserved spawn ids не сериализуются.

Это не замена `GameSave`: доменные секции сохраняются через `:save-model`, а ECS-мир — отдельным контрактом.

### 4.6 World streaming

`:world-streaming` — детерминированный координатор загрузки мира:

- `CellCoord` и `StreamingConfig` с load/retain rings, LOD bands, hysteresis и бюджетами;
- prediction по скорости камеры, pin/unpin, retry и cancel stale-запросов;
- `CellSource` — единственная граница с реальным IO/OCPK/terrain; поток загрузки принадлежит вызывающему коду;
- события и stats стабильно упорядочены, wall clock/RNG/потоки внутри координатора отсутствуют;
- реальная интеграция с OCPK/terrain/GPU пока не входит в модуль.

### 4.7 Destruction

Разрушение разделено на чистую модель и Jolt-мост:

- `:destruction-core` — граф частей, здоровье/броня, critical/cosmetic-множители, распределение урона, detach-каскады, bounded plastic deformation proxy и события;
- `:destruction-jolt` — один dynamic body на часть, fixed constraints, преобразование contact relative speed в `Impact`, немедленное удаление constraint при detach и `reset` сборки;
- constraints и тела принадлежат `JoltPhysicsWorld`; при уничтожении body constraint снимается автоматически;
- это не soft-body mesh deformation: визуал — detached rigid parts плюс scale/offset proxy.

### 4.8 Scripting

`:lua-scripting` — sandboxed LuaJ:

- нет `os`, `io`, `package`, `debug`, `loadfile`, `require`; `math.random` заменён deterministic stream от `(seed, tick)`;
- instruction budget через LuaJ debug hook, bounded log/strings/result;
- scripts читают `host.snapshot()` и submit-ят `ScriptCommand` только из allowlist; движок не мутируется напрямую;
- caller применяет команды и версионирует script/config/seed/tick/args для replay.

Lua не входит в deterministic tick сам по себе: вызовы должны быть сериализованы и зафиксированы caller-ом.

### 4.9 Pocket worlds

`:pocket-worlds` связывает SQLite и ECS persistence:

- `:world-db` schema v2: `world_snapshots(world,tick)` рядом с cells/entities/commands; v1 мигрирует в v2;
- `EcsSnapshotCodec` сериализует ECS-мир, `PocketWorldRepository` сохраняет/загружает exact index/generation, free slots и components;
- `createWithSnapshot` коммитит world + snapshot одной транзакцией; cells и command journal остаются ordered SQL;
- CLI создаёт мир, пишет snapshots/cells/commands, переоткрывает БД и печатает checksums;
- это persistence-слой: тик, replay и command log остаются каноническими.

### 4.10 Lua game bridge

`:lua-game-bridge` замыкает sandbox на реальный tick:

- `LuaWorldHost` отдаёт read-only snapshot `{tick, players[]}` и собирает команды;
- allowlist строго `thrust`/`turn`/`brake` с finite numeric `amount`;
- `LuaWorldRunner` применяет команды ровно один раз перед `NetworkWorld.step()`;
- `LuaWorldVersions` и `LuaWorldCommandRecord` фиксируют версии/тик/эффективное значение для replay;
- CLI `:lua-game-bridge:run --ticks N --smoke` печатает deterministic checksums.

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
                             ├──► LWJGL OpenAL/stb (WAV/OGG)
                             └──► bundled JNI cdylib: minimp3 + claxon (MP3/FLAC)

:audio-codecs-lgpl ──► :audio-engine     (optional, non-default, LGPL-2.1, not exported)
```

`AudioEngine` и `AudioBackend` не содержат нативных зависимостей. `OpenAlBootstrap.install()` вызывается только в точках входа UI. До установки backend работает безопасный `NoopAudioBackend`.

Один daemon-поток владеет device/context и всеми AL-вызовами. Остальные потоки отправляют команды в очередь. Общий пул — 32 source; короткие эффекты кэшируются, музыка и потоки декодируются порциями. WAV/OGG декодируются in-module, MP3/FLAC — permissive native cdylib; JavaSound и `mp3spi` не используются. Провайдеры находятся через `ServiceLoader`, а LGPL-модуль JLayer/jFLAC подключается только явно для private-сборок. Подробности — [docs/AUDIO-CODECS.md](docs/AUDIO-CODECS.md).

## 7. UI и тестируемость

- `:ui-desktop` — Compose Desktop; доменные сессии доступны через контракты, а не через implementation casts.
- `:render-lwjgl` — отдельный процесс и отдельный GL-контекст; `render-client-rs` — отдельный wgpu-процесс. Compose↔GL/wgpu interop не используется.
- `ui-web/` — браузерный HUD, который получает те же versioned render messages через loopback WebSocket/TCP relay.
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
7. Все GL-вызовы — только в GL-потоке, все wgpu-вызовы — только в потоке, владеющем device/queue, все AL-вызовы — только в audio-потоке.
8. После изменения сериализуемых data classes выполнить соответствующие тесты с `--rerun-tasks`.
