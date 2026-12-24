# Модули OnCraft

Фактический список задаётся в `settings.gradle.kts`. Сейчас в нём 103 уникальных Gradle-модуля. Ниже они сгруппированы по назначению; группа не означает, что каждый модуль зависит от всех остальных в ней. История сокращения и план дальнейшей консолидации — в [MODULE-CONSOLIDATION.md](MODULE-CONSOLIDATION.md).

## Инфраструктура

| Модуль | Назначение |
|---|---|
| `:core` | `Result`, ошибки, JSON/общие утилиты, `AssetRef`, настройки и архитектурные проверки |
| `:world-db` | SQLite-хранилище pocket-worlds: world metadata, versioned snapshots по `(world,tick)`, cells по `(x,z,lod)`, entity records и caller-owned command log; миграции v1→v2 и транзакции |
| `:pocket-worlds` | End-to-end репозиторий pocket-worlds над `:world-db` и `:ecs-save`: metadata, точные ECS snapshots, cells, command journal, logical checksums и CLI demo |
| `:template-demo` | Копируемый стартовый шаблон: deterministic ECS + seeded pickups, pocket-world save/load, schema-v1 `RenderSnapshot` и native launcher smoke |
| `:engine-core` | Plugin v2: descriptors, typed `ServiceKey`, plugin groups, phases, неизменяемый `Schedule` и диагностика |
| `:mode-runtime` | Scoped runtime modes: per-mode ECS, event subscriptions, explicit active/background tick cadence, render-publication gate, `ModeHost` и `ModeRuntimePlugin` |
| `:i18n` | Локализация и ресурсы сообщений |
| `:event` | Типы игровых событий, фабрики, `InMemoryEventBus`, EventStore и подписки |
| `:tick-model` | Игровое время, tick configuration, accumulator и TimeScale |
| `:formula` | Разбор и вычисление формул |
| `:content-validator` | Проверки ссылок, графов Activity, placeholders, mechanics и аудио |

## Детерминированные жанровые фундаменты

| Модуль | Назначение |
|---|---|
| `:physics` | Детерминированная 2D-физика на JVM: формы, контакты, CCD, broadphase и cross-machine determinism-тесты |
| `:physics-jolt` | Opt-in 3D-бэкенд Jolt: тела, формы, слои, CCD, raycast, контакты, fixed-step accumulator, колёсные машины и `CharacterVirtual` |
| `:navmesh` | Recast/Detour navmesh (Zlib): построение из triangle soup, path/nearest/ray/random queries, crowd |
| `:fps-core` | Детерминированный FPS-контроллер на `CharacterVirtual`, hitscan-оружие и арена; без UI и рендера |
| `:destruction-core` | Чистая модель повреждений: граф частей, здоровье/броня, critical/cosmetic, detach-каскады, deformation proxy и события |
| `:destruction-jolt` | Jolt-мост: breakable fixed constraints, contact relative speed, отлёт деталей, reset и proxy-визуалы |
| `:ecs-core` | Entity/component world с generation-checked `EntityId`, typed `ComponentKey`, стабильными запросами, deferred commands и ECS plugin |
| `:ecs-save` | Versioned JSON v1 snapshot/restore ECS: typed component codecs, exact index/generation, free slots |
| `:pathfinding` | Grid/hex/graph A* и Dijkstra, flow fields, supercover smoothing, search budgets |
| `:procgen` | SplitMix64 streams, `seedOf`/`fork`, seeded shuffle/sample, weighted tables и dungeon generator |
| `:behavior-tree` | Tick-based behavior trees: sequence/selector/parallel, decorators, typed blackboard, trace |
| `:steering` | Локальное движение: seek/flee/arrive/pursue/evade, boids, obstacle avoidance, path following |
| `:turn-scheduler` | Turn/round scheduler: initiative, фазы, action points, timed effects, skip/delay/stun, event log |
| `:card-core` | Карты, зоны, seeded shuffle/draw/reshuffle, visibility и события |
| `:input-actions` | Device-agnostic controls, action map, контексты со стеком и предикатами, dead zones, ramp, buffering, physical keys, N-арные chord specs, детекция конфликтов и запросы привязок; versioned `config/input-map.json` v4, runtime remapping и atomic user profiles v2 |
| `:lua-scripting` | Sandboxed LuaJ: deterministic RNG/tick, instruction budget, typed host snapshot и allowlisted commands |
| `:lua-game-bridge` | Детерминированный мост Lua → `NetworkWorld`: read-only snapshot, allowlist `thrust`/`turn`/`brake`, caller-owned tick loop, checksum/versioning и headless demo |
| `:world-streaming` | Детерминированный координатор ячеек: LOD/hysteresis, бюджеты, prediction, pinning, retry/cancel и `CellSource` |
| `:world-streaming-ocpk` | OCPK v1-адаптер `CellSource`: id `cell/<x>/<z>/lod<lod>`, `CellPayload` v1, бюджетные чтения и headless demo |
| `:race-rules` | Чистые tick-правила гонки: countdown, круги, лучший круг, standings и waypoint AI |

Все модули этой группы не используют wall clock, `Random.Default` или hash-order в детерминированных путях. Platform/UI/network-адаптеры подключаются отдельно.

## AI

| Модуль | Назначение |
|---|---|
| `:ai-core` | Provider-neutral `AiRuntime`, conversations, tool definitions/registry, orchestrator и deterministic offline fallback |
| `:ai-openai` | OpenAI-compatible Chat Completions adapter: tools, SSE streaming, timeouts, bounded body и redacted errors |
| `:ai-onnx` | CPU-only ONNX Runtime foundation: загрузка caller-supplied моделей из Path/byte[], typed tensors, metadata, serialized `run`, stable error codes |

`:ai-core` не содержит HTTP-клиента и модели. `:ai-openai` использует JDK `HttpClient`; тесты работают только с loopback HTTP server. `:ai-onnx` не реализует `AiRuntime`, не содержит tokenizer и не скачивает модели: это tensor/session-инфраструктура для будущего локального text-адаптера.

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
| `:galaxy` | Галактика, направленные маршруты и `GalaxyState` (`model`) вместе с прыжками/топливом (`engine`) |
| `:player-model` | `PlayerState`, Activity progress, флаги, инвентарь и корабль игрока |
| `:multiplayer-model` | Модели режимов и состояния multiplayer |
| `:dialogue` | Диалоги, узлы, выборы, условия и действия (`model`) вместе с сессиями и реестром (`engine`) |
| `:world` | Persistent instances, NPC goals/state и модели живого мира (`model`) вместе с LOD и агрегатной симуляцией (`engine`) |
| `:faction-model` | Фракции и `FactionRegistry` |
| `:combat-model` | Combat state/plans, оружие, выстрелы и AI-профили |
| `:activity-model` | `Activity`, `Step`, `Choice`, действия, условия, финалы и экранные конфиги |
| `:social` | Социальные действия, эффекты, риски и конфиги (`model`) вместе с проверками и свидетелями (`engine`) |
| `:market-model` | Рынки и предложения |
| `:replay-model` | Autosave, snapshots, command log и replay contracts |
| `:save-model` | `GameSave` v1, секции, atomic save service и version checks |
| `:scene-model` | Versioned scene document v1, atomic loader/saver, reflection-дескрипторы и deterministic prefabs |
| `:minigame-model` | Контракт мини-игр без зависимости от Activity/UI |

## Движки предметной области

| Модуль | Назначение |
|---|---|
| `:flight-engine` | Движение, инерция, команды и автопилот |
| `:blueprint-engine` | Спавн по blueprints, loot и asset defaults |
| `:player-engine` | Изменение и восстановление `PlayerState` |
| `:multiplayer-engine` | Offline-заглушка multiplayer; реальный сетевой режим живёт в `:net-mode` |
| `:reputation` | Репутация: пороги/правила (`model`) и вычисление/затухание (`engine`) |
| `:combat-engine` | Разрешение боя, урон, выстрелы и боевые задачи |
| `:activity-engine` | Переходы Activity, действия, статы, логи и финалы |
| `:stat` | Параметры/ресурсы (`model`) и d20-разрешение (`engine`) |
| `:market-engine` | Покупка и продажа |

## Bootstrap и runtime

| Модуль | Назначение |
|---|---|
| `:app` | Минимальный entry point, регистрация save-секций и прикладные адаптеры; не игровой CLI |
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
| `:primitive-catalog` | `PrimitiveEntry`, аннотация `@PrimitiveDoc` и тесты каталога |
| `:primitive-catalog-ksp` | KSP-процессор каталога |

## Инструменты миграции

| Модуль | Назначение |
|---|---|
| `:godot-migrate` | One-command Godot 3.x/4.x `project.godot`: `[input]` → `oncraft.input-map`, bounded `.tscn` scene inventory, optional default merge, deterministic migration report и CLI `oncraft-godot-migrate` |

## Контент, ассеты и анимация

| Модуль | Назначение |
|---|---|
| `:asset-pipeline` | Content manifest, PNG import, cache, OCPK v1 writer/reader |
| `:animation-core` | Детерминированная CPU-анимация: скелеты, клипы, blending, FSM |
| `:animation-format` | Versioned JSON v1 для скелетов и клипов |
| `:scene-model` | SceneDocument v1 и prefabs (см. также модели данных) |

Rust-часть OCPK reader/registry, GPU residency, KTX2 upload и cell streaming живёт в `render-client-rs/crates/{render-assets,render-streaming}`; `:asset-pipeline` отвечает за cook/import на JVM.

## UI, аудио и внешний рендер

| Модуль | Назначение |
|---|---|
| `:ui-desktop` | Compose Desktop, экраны игры, sandbox/model editor и JVM/Compose UI tests |
| `:editor` | Редактор сцен/контента и связанные JVM-инструменты |
| `:audio-engine` | Нативно-независимый `AudioEngine`, backend contract, streams, playlists и SPI PCM-декодеров |
| `:audio-openal` | OpenAL backend, audio thread, source pool, WAV/OGG и нативные MP3/FLAC-провайдеры |
| `:audio-codecs-lgpl` | Опциональный, не-default модуль MP3/FLAC на JLayer/jFLAC (LGPL-2.1); в публичный экспорт не входит |
| `:render-api` | Версионированные DTO, `RenderSnapshot`/`RenderCommand` и JSON Lines primitives |
| `:render-protocol-v2` | Opt-in binary envelope/frame codec schema v2 |
| `:render-snapshot-client` | JVM-клиент снапшотов для тестов и инструментов |
| `:demo-bot` | Детерминированный бот для demo/нагрузочных сценариев |
| `:render-bridge` | Headless GameLoop, command gate, snapshot mapper и loopback TCP server |
| `:render-lwjgl` | Отдельный GLFW/OpenGL-клиент, interpolation, камера и benchmark |
| `:race-demo` | Запускаемая Jolt-симуляция гонки и публикация render snapshot |
| `:fps-demo` | Запускаемая FPS-арена: Jolt `CharacterVirtual` → `RenderSnapshot` → native first-person client |
| `:rpg-demo` | Запускаемый оригинальный RPG-срез: Jolt `CharacterVirtual`, квест и `rpgHud` → native first-person client |
| `:destruction-demo` | Запускаемая Jolt-сцена разрушения: breakable assembly → render entities → native window |
| `:iron-yard-demo` | Запускаемый демолишн-дерби IRON YARD: 2D-симуляция Derby Six + сцена IYS1 → `ironYardScene`/`ironYardHud` → native wgpu-клиент |
| `:forza-telemetry` | Парсер Forza data-out и офлайн-оценка пресета автомобиля |
| `:packaging` | Детерминированный переносимый Windows-архив race demo |

Rust/wgpu-клиент и его crates (`wgpu-renderer`, `native`, `render-assets`, `render-streaming`, `render-import`, `render-pack`, `render-report`, `basis-encode`, scene preview) не являются Gradle-модулями; они собираются через `cargo` из `render-client-rs/`.

`render-schema/` — каталог protobuf/codegen-артефактов, а не Gradle-модуль.

## Сеть

| Модуль | Назначение |
|---|---|
| `:net-protocol` | Transport-agnostic schema v1: envelopes, hello/welcome, input, snapshots, acks, checksums и shared-secret `NetAuth` |
| `:net-mode` | TCP host-authoritative режим (loopback по умолчанию, LAN bind), framed transport, deterministic generic world, reconnect grace, client heartbeat/auto-reconnect, opt-in inbound rate limit и host idle expiry, exact state export/restore и headless demo |
| `:net-tls` | Optional JDK TLS transport (`javax.net.ssl`), PKCS12/JKS keystores, TLS 1.2/1.3 policy, hostname verification и shared-secret auth; no runtime dependency |
| `:net-discovery` | Unauthenticated UDP room announcements: versioned datagram codec, beacon, bounded listener и headless CLI; secrets/world state не передаются |
| `:net-prediction` | Детерминированный client-side prediction/reconciliation: bounded history, replay необработанного input, error metrics и socket-free demo |
| `:net-render-demo` | Мост `WorldSnapshot` → `RenderSnapshot`, render TCP server, solo host/client и native input |

`net-render-demo` — демонстрационный слой, а не замена игровому сетевому циклу. TCP-мост рендера и сетевой транспорт — разные протоколы.

## Направление зависимостей

```text
core / models
      ↓
engines / content-validator / жанровые фундаменты
      ↓
slices / session-api
      ↓
app / render-bridge / ui-desktop / net-mode
      ↓
render-lwjgl / render-client-rs (внешние клиенты)
```

Фактические зависимости каждого модуля нужно смотреть в его `build.gradle.kts`. Доменные модели, engines и жанровые фундаменты не должны зависеть от `ui-desktop`, `render-lwjgl`, `audio-openal` или Rust-крейтов.

## Удалённые и слитые модули

`:quest-model`, `:parser-qm`, `:parser-qmm`, `:mission-model`, `:mission-engine`, старый `:engine`, `:ui-cli` и `:grid-model` удалены. Activity заменяет старые quest/mission-системы; пространственная модель находится в `:space-model` и `:system-state`.

В ходе консолидации (см. [MODULE-CONSOLIDATION.md](MODULE-CONSOLIDATION.md)) удалены как отдельные Gradle-модули: `:event-model` + `:event-engine` → `:event`, `:reputation-model` + `:reputation-engine` → `:reputation`, `:stat-model` + `:stat-engine` → `:stat`, `:primitive-annotation` → `:primitive-catalog`, `:dialogue-model` + `:dialogue-engine` → `:dialogue`, `:social-model` + `:social-engine` → `:social`, `:galaxy-model` + `:galaxy-engine` → `:galaxy`, `:world-model` + `:world-engine` → `:world`. Kotlin-пакеты этих модулей не переименовывались.
