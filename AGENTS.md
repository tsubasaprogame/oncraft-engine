# OnCraft — руководство для разработчика и AI-агента

Этот файл описывает текущий код. Датированные TD, ADR, specs и plans в `docs/` — исторические документы; перед изменением архитектуры сверяйся с исходниками. Полная карта модулей — в [docs/MODULES.md](docs/MODULES.md), потоки и протоколы — в [ARCHITECTURE.md](ARCHITECTURE.md), индекс документов — в [docs/INDEX.md](docs/INDEX.md). Перенос внешнего проекта с Godot — [docs/GODOT-MIGRATION.md](docs/GODOT-MIGRATION.md), список пробелов — [docs/GODOT-COMPATIBILITY.md](docs/GODOT-COMPATIBILITY.md), промпты для агентов — [docs/AI-GODOT-MIGRATION-PROMPTS.md](docs/AI-GODOT-MIGRATION-PROMPTS.md).

## 1. Архитектура

### Bootstrap

Точка входа — `RootSlices.bootstrap(args)`. Загрузка последовательная:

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

| Слой | Ответственность |
|---|---|
| `:slices-core` | `AppConfig`, EventBus/EventStore, WorldClock, RNG, TickConfig |
| `:slices-content` | 16 файловых источников JSON-контента |
| `:slices-registry` | typed registries, карты контента, image manifest, валидаторы |
| `:slices-domain` | dialogue, galaxy, itemResolver, blueprintSpawner, multiplayerEngine |
| `:slices-player` | фабрики PlayerEngine и dialogue action applier, SettingsStore |
| `:slices-session` | SystemSession, ActivitySlices, GameLoop, runtime-сессия; реализует `AutoCloseable` |
| `:slices-root` | составной `RootSlices` и единый bootstrap |
| `:session-api` | `FlightSession` — граница между UI и сессией |

Правила:

- UI работает через `FlightSession`, не кастует сессию к `SystemSession`.
- Доменные модули не импортируют Compose или LWJGL.
- `SessionCacheStore` — изменяемый край кэша системных сессий; не размножать такое состояние по другим slice-объектам.
- `RootSlicesFacade`, `QuestEngine`, `QuestLoader`, legacy mission/QM API и `:ui-cli` удалены. Не возвращать их по старым документам.
- `:app` не является игровым CLI: он выполняет bootstrap, регистрирует save-секции и печатает диагностику.
- Общие build-настройки — included build `build-logic` (`oncraft.kotlin-library`, `oncraft.jackson-library`, `oncraft.application`, `oncraft.junit5`, `oncraft.render-quality`). Новые модули подключают конвенцию, а не копируют `plugins`/JUnit/JaCoCo-блоки.
- Консолидированные модули: `:event` (event model + in-memory bus), `:reputation` (model + engine), `:stat` (model + d20 engine), `:primitive-catalog` (entry + `@PrimitiveDoc`), `:dialogue` (dialogue schema + engine), `:social` (social actions + checks), `:galaxy` (galaxy model + jumps/fuel), `:world` (world model + LOD/aggregate sim). Kotlin-пакеты не менялись; всего 103 модуля, 53 на convention-плагинах. Подробности и дальнейший план — в [docs/MODULE-CONSOLIDATION.md](docs/MODULE-CONSOLIDATION.md).

### Runtime и рендер

- `GameLoop` находится в `:slices-session`; мир тикает без Compose.
- Основной UI — `:ui-desktop` (Compose Desktop).
- Внешний рендер разделён на `:render-api`, `:render-bridge`, `:render-lwjgl` и Rust/wgpu-клиент `render-client-rs`. Мост и клиенты — отдельные процессы, соединение по loopback TCP, порт по умолчанию `4747`.
- Рекомендуемый нативный клиент — `oncraft-native.exe` (`play-native.bat`, `play-race.bat`, `play-net-render.bat`); LWJGL остаётся альтернативой (`play.bat`).
- Rust-часть: `wgpu-renderer` (граф/проходы), `native` (окно/input), `render-assets` (OCPK/PNG/KTX2/GPU leases), `render-streaming` (cell entries + GPU leases), `render-import` (glTF/GLB + meshopt LOD), `render-pack` (OCPK writer), `render-report` (goldens).
- `:render-lwjgl` рисует через OpenGL 3.3; `render-client-rs` — через wgpu с PBR, CSM, HDR, terrain, vegetation, water, particles, TAA, GPU skinning и motion vectors.
- `RenderSnapshot` и команды версионируются схемой `1`; binary-транспорт — отдельная opt-in схема `2`. Доменные типы не проходят через render API.
- Skinned-сущности передаются additive-каналом `RenderSkinnedEntity` в JSON v1 и binary v2; skinned depth prepass и velocity используют общий depth/velocity target.
- Imported-модели: `--model-scene` принимает raw `.glb`/`.gltf`, cooked JSON и OCPK; additive `RenderSnapshot.modelInstances` в JSON v1 и binary v2; native `--model id=path` кэширует модель на GPU, инстансы группируются по `modelId`; glTF skins/clips идут через GPU skinning, `--model-clip` выбирает стартовый клип, `--attach <bone>=<file>` крепит модель к кости. LOD не поддерживается.
- GPU culling vegetation — opt-in; CPU-путь остаётся default и байт-совместимым.
- Сетевые команды применяются на границе прохода игрового цикла через `CommandGate`. Повтор `commandId` не должен применять команду повторно.
- Server pending queue ограничена 1024 командами. Переполнение сервера — `COMMAND_QUEUE_FULL`, eviction на клиенте — `COMMAND_QUEUE_OVERFLOW`; также используются `DISCONNECTED` и `INCOMPATIBLE_SCHEMA`.
- GL-вызовы выполняет только поток, владеющий контекстом. Compose↔OpenGL interop не добавлять.
- TCP-мост — локальный транспорт одного игрока, не реализация multiplayer.
- `ui-web/` — настраиваемый браузерный HUD и альтернативный клиент того же моста. `ui-web/server/runtime-server.mjs` только ретранслирует versioned render messages между loopback WebSocket и TCP; игровые правила в Node/React не дублировать.
- Live web HUD запускается через `play-web.bat`; `npm run dev` без `?runtime=live` остаётся демонстрационным режимом для разработки компоновки.
- Для render-модулей действуют quality gates LINE ≥ 80 %, BRANCH ≥ 75 %; GL-only классы `:render-lwjgl` исключены осознанно.

### Жанрово-нейтральные фундаменты и AI

Эти модули не входят в bootstrap slices и не зависят от UI/рендера. Они расширяют движок для любых жанров и должны оставаться детерминированными.

| Модуль | Граница |
|---|---|
| `:ecs-core` | Сущности с generation, typed components, стабильные запросы, deferred commands, `EcsPlugin` |
| `:ecs-save` | Versioned JSON v1 snapshot/restore: typed codecs, exact id/generation, free slots |
| `:mode-runtime` | Scoped runtime modes: per-mode `EcsWorld`/`EcsRunner`, mode-owned event subscriptions, explicit tick cadence, render-publication gate, `ModeHost`/`ModeRuntimePlugin`; без renderer и глобального ECS |
| `:pathfinding` | Grid/hex/graph A*, Dijkstra, flow fields, smoothing; без steering |
| `:navmesh` | Recast/Detour navmesh: build, path/nearest/ray/random queries, crowd; без renderer и IO |
| `:procgen` | SplitMix64 streams, seeded collections/tables, dungeon generator; без `kotlin.random` |
| `:behavior-tree` | Tick-based поведение NPC; blackboard, running/reset/abort, trace |
| `:steering` | Локальное движение и boids; без collision resolution |
| `:turn-scheduler` | Порядок ходов, раунды, фазы, action points, timed effects; без combat rules |
| `:card-core` | Зоны карт, seeded shuffle/draw, visibility; без правил карт |
| `:input-actions` | Абстрактный ввод, контексты со стеком и предикатами, dead zones, ramp, N-арные chords, physical keys, детекция конфликтов и запросы привязок; versioned input-map v4, runtime remapping и user profiles v2; без платформенного polling |
| `:world-streaming` | Ячейки/кольца, LOD/hysteresis, бюджеты, prediction, pinning, retry/cancel; без реального IO |
| `:world-streaming-ocpk` | OCPK-адаптер: `CellPayload` v1, caller-driven source, бюджеты и headless demo |
| `:world-db` | SQLite pocket-worlds: cells, ECS snapshots, command journal; ordered persistence |
| `:pocket-worlds` | World-db + ecs-save repository: exact ECS restore, cells, commands, checksums |
| `:lua-scripting` | Sandboxed LuaJ: deterministic RNG/tick, instruction budget, typed host snapshot и allowlisted commands |
| `:lua-game-bridge` | Lua → NetworkWorld: allowlist thrust/turn/brake, exactly-once tick apply, checksums |
| `:destruction-core` | Граф частей, урон/броня/criticality, detach, deformation proxy; без Jolt |
| `:destruction-jolt` | Fixed constraints, contact relative speed, detachment и reset на Jolt |
| `:ai-core` | Provider-neutral AI runtime, conversations, tool calling, offline fallback; без HTTP/модели |
| `:ai-openai` | OpenAI-compatible HTTP adapter; без ключей и реальной сети в тестах |
| `:ai-onnx` | CPU-only ONNX Runtime: Path/byte[] models, typed tensors, metadata, serialized run; без tokenizer и сети |
| `:race-rules` | Countdown/laps/standings/waypoint AI; без Jolt и рендера |
| `:fps-core` | First-person controller на Jolt `CharacterVirtual`, hitscan-оружие и арена; без UI и рендера |

Правила:

- В детерминированных путях запрещены wall clock, `Random.Default`/`kotlin.random`, hash-order и параллельные потоки.
- Публичные API не должны тянуть Compose, LWJGL, Jackson или platform-зависимости без необходимости.
- Новые жанровые модули подключаются отдельным `include(...)` и документируются в `docs/INDEX.md`.
- AI-адаптеры не поставляют модель и не выполняют реальных сетевых вызовов в тестах.

### Сеть

- `:net-protocol` — transport-agnostic schema v1.
- `:net-mode` — TCP host-authoritative режим и deterministic `NetworkWorld`; bind по умолчанию loopback, LAN-адрес задаётся явно, есть reconnect grace и opt-in rate limit.
- `:net-tls` — optional JDK TLS и shared-secret auth поверх framed transport.
- `:net-discovery` — необязательные UDP-объявления LAN-комнат; не передаёт секреты и не заменяет TLS/auth.
- `:net-prediction` — client-side prediction/reconciliation: bounded history, replay, error metrics и socket-free demo.
- `:net-render-demo` — мост `WorldSnapshot` → `RenderSnapshot` → render TCP; native-окно играбельно через `SET_VEHICLE_INPUT`.
- Director-эффекты (`NetCommand.type="effect"`) принимаются только целыми кадрами (≤8 команд, без смеси с мировыми) при включённом `DirectorControl` и применённом capability-токене; кадр ставится в очередь и исполняется на границе тика в порядке `(principalId, sequence)`. Отказы `not_permitted`/`unknown_effect`/`bad_params`/`budget_exceeded`/`stale_tick` и идемпотентные повторы `Replayed` остаются в append-only аудите хоста. Spectator не может слать input (`SPECTATOR_READ_ONLY`). Контракт — `docs/AGENT-AGENCY.md`.
- Это LAN/demo-транспорт, а не production multiplayer: нет NAT traversal, relay, matchmaking и dedicated server; prediction foundation есть и включается в native demo опционально (`play-net-render.bat -Prediction`, `-PredictionDelayTicks`, `-InterpolationDelayTicks`); discovery/TLS/auth — тоже opt-in через `-Announce`/`-RoomName`, `-Tls*` и `-AuthToken` (значения с пробелами идут через `ORG_GRADLE_PROJECT_*`, не через `-P`).

Запуск и команды описаны в [README.md](README.md), приёмка — в [docs/render-acceptance.md](docs/render-acceptance.md).

## 2. Ключевые API

### Состояние системы и корабля

- `SystemState.findShip(id): ShipInSpace?`
- `ShipInSpace.shipId` — не `id`.
- `ShipInSpace.ship: ShipInstance`
- Для интерполяции использовать float-path (`positionFloat`, `positionAtFloat`), не округлять координаты заранее.
- `ShipInstance` хранит hull/shield/fuel, слоты, имя и `templateId`.
- `Slot` содержит `type`, `moduleId`, `locked`, `enabled`, `energyAllocation`; вычисляемое `isEmpty`.

### FlightSession

UI использует контракт `FlightSession`: карта и состояние системы, игровое время, `playerShip()`, команды корабля, автопилот, проверка посадки, `tick`, масштаб времени и `replaceState`. Не расширять UI прямым доступом к внутренностям `SystemSession`.

### Activity

Активная система заданий — Activity, а не legacy Quest/Mission:

- `Activity`: обязательные `id`, `kind`, `title`, `steps`, `source`.
- `kind`: `STORY`, `LORE`, `WORK`, `EVENT`; `source`: `DIALOGUE`, `STATION`, `PLANET`, `EVENT`.
- `Step` содержит condition/action/rewards, choices и переходы. Поле названия Activity — `title`, не `name`.
- `SET_FLAG` использует `key/value`, `ADD_REPUTATION` — `delta`, `WAIT` — `ticks`, `compilerLines` — массив строк.
- Глобальные флаги — `PlayerState.flags`; числовые и строковые параметры активности — `questStats` и `stringStats`.
- Состояние и обработка событий — `ActivityState` и `ActivitySlices`; диалоги запускают Activity через действия диалога.

Схема JSON и ограничения валидаторов — в [docs/QUESTS.md](docs/QUESTS.md) и [content/README.md](content/README.md). Примеры `.qm` и `mission_template.json` в `docs/modding/examples/` относятся к удалённой системе.

### Прочие границы

- `AssetRef` находится в `:core` (`org.oncraft.core.asset.AssetRef`).
- `ModuleWeaponResolver` собирает оружие из слотов через ModuleRegistry; выключенные, обесточенные и сломанные модули не дают рабочего оружия.
- Корпус — источник базового hull HP и занимает центральный `HULL`-слот; реактор — отдельный модуль.
- `GridNavigator` отвечает за навигацию внутри системы; `GalaxyEngine` — за маршруты и прыжки между системами.
- `:destruction-demo` — исполняемая сцена разрушения: Jolt breakable assembly → `RenderSnapshot` entities → native window; не входит в bootstrap slices и не меняет render contract.
- `:iron-yard-demo` — исполняемый демолишн-дерби Derby Six: детерминированная 2D-симуляция и сцена IYS1 → аддитивные каналы `ironYardScene`/`ironYardHud` (только JSON Lines v1) → native `--iron-yard` (3D-сцена IYS1 через model instances + `upsert_model_asset` динамических мешей тюнинга/смятия); не входит в bootstrap slices. Запуск `play-iron-yard.bat` (`-SmokeTest`), контракт — `docs/IRON-YARD.md`.

## 3. Сохранения и детерминизм

- `SaveFormat.CURRENT_VERSION = 1`; production `SaveMigrator` создан с пустым списком миграций. Миграций старых версий сейчас нет.
- GameSave v1 содержит секции `player`, `galaxy`, `rng`, `multiplayer`, `instances`, `market`. Отдельной quest-секции нет: Activity входит в player state.
- При загрузке версия проверяется. Несовместимое изменение формата требует новой версии и миграции; не утверждать, что v1 мигрируется автоматически.
- Обычный save пишется через `<slot>.json.tmp`, затем `ATOMIC_MOVE + REPLACE_EXISTING`, с fallback на `REPLACE_EXISTING`. `player.json` не является именем слота.
- Replay-autosave — отдельный формат v1: `autosave.json`, `autosave.json.bak`, `commands.json`; вложенные system/player state хранятся как JSON-строки.
- Игровая логика использует seeded RNG и стабильный порядок итерации. Wall clock, `Random.Default`, `HashMap`-порядок и параллельные потоки нельзя вводить в детерминированные расчёты.
- Save и replay — разные контракты; не подменять один другим.

Подробности — в [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md).

## 4. Сериализация и контент

- Jackson: поля data class помечать `@JsonProperty`, задавать безопасные defaults; рекомендуется `@JsonCreator`.
- `FAIL_ON_UNKNOWN_PROPERTIES = false` в ObjectMapper.
- Вычисляемые свойства, которые не должны сериализоваться, помечать `@get:JsonIgnore` или эквивалентной аннотацией.
- Для enum-полей JSON использовать `enum class`; sealed-иерархии требуют явной полиморфной настройки.
- Не hardcode'ить пути: использовать `AppConfig`/system properties и рабочий каталог проекта.
- Blueprint — шаблон без runtime-состояния; save — изменяемое состояние экземпляра.
- После изменения JSON проверять загрузку контента и соответствующие валидаторы. Не все ссылки `Step.imageId`/`locationId` проверяются автоматически.

## 5. UI, аудио и тесты

### UI

- Новые компоновки и визуальные решения сначала собираем в автономном HTML-макете, показываем владельцу и только после подтверждения переносим в живой UI с тестами. **Основной и единственный эталон UI — `ui-web/prototypes/city-command-center-v8.html` (B8).** Все визуальные правки сначала выполняются в нём; параллельные новые макеты не создаём. Остальные макеты, временные копии в `.superpowers/brainstorm/` и живые клиенты не являются источником визуальной истины. Правило зафиксировано в `docs/TD-B8-UI-REFERENCE.md`. Палитра, шрифты, состояния hover/нажатия, клавиатура и семантические id описаны в [docs/UI-STYLE.md](docs/UI-STYLE.md).
- Bridge-free native overlay использует версионированный `oncraft.ui-document` (v1–v3, текущая запись — v3; `docs/UI-DOCUMENT.md`) для selection/панелей; модель документа, layout и ввод жанрово-нейтральны, а B8 остаётся визуальным эталоном/одной темой для Compose/web UI. Не хардкодить новые панели в Rust, если их можно описать документом.
- Локальное управление thin client для агентов и автотестов — opt-in `--ui-control` (loopback `127.0.0.1`, обязательный токен, line-JSON v1: `auth`/`list`/`overlay`/`state`/`invoke`/`ping`/`quit`). Контур отдаёт только действия UI-документа и `close-selection`; игровые действия и сетевые команды через него не проходят. Контракт и модель угроз — `docs/UI-CONTROL.md`.
- Три агентские плоскости разделены и не смешиваются: spectator (read-only снапшоты), UI-контур и director-эффекты. Роль назначает только сервер (`RoleCapabilities`), клиентское поле `role` игнорируется; spectator не может слать input (`SPECTATOR_READ_ONLY`), director-эффекты применяются лишь по capability-токену хоста, по allowlist, с бюджетом и append-only аудитом. Контракт, коды отказов и античит-ревью — `docs/AGENT-AGENCY.md`.
- Play-in-editor импортированной сцены: `selection-edit`, translate/rotate/scale gizmo, keyboard nudge и сохранение в `oncraft.scene-edit` v2 с SHA-256 базового ассета. Правка идёт через `WgpuRenderer::update_model_scene_draw` (один instance block), не через полную перезагрузку сцены; edit-файл хранит матрицы всех draw и относительную ссылку на базовый ассет. `--bake-scene` запекает только изменённые draw в самостоятельный cooked JSON/OCPK: геометрия статических узлов переводится в pivot-relative пространство, скины/анимации/материалы сохраняются, изменённые draw на skinned/animated узлах и узлах под skin joint отклоняются.
- Макет содержит только демонстрационное UI-состояние и не дублирует игровые правила. При переносе данные берутся из `FlightSession`/versioned render contract; неизвестные значения показываем честно, не подставляем макетные числа в live-режим.
- Навигация идёт через `navigateTo(...)`; для кликов используется `SoundButton`.
- Изменения доменного состояния, видимые Compose, должны публиковать соответствующее событие или проходить через observable UI-state. Обычный `var` сам не вызывает recomposition.
- Не вызывать `playerEngine.updateActive` рекурсивно внутри его лямбды: повторный захват mutex приведёт к deadlock.
- В `ui-desktop/src/test` есть JVM и headless Compose UI-тесты, включая навигацию и взаимодействия. Утверждение «у UI нет тестов» устарело.
- Canvas-элементы не всегда видны semantics; в UI-тестах использовать существующие test hosts, `contentDescription`, координатные жесты и `waitForIdle()`.

### Аудио

- `AudioEngine` — публичный фасад; домен не импортирует OpenAL.
- `OpenAlBootstrap.install()` вызывается в entry points `:ui-desktop` и `:render-lwjgl`; `NoopAudioBackend` безопасен при отсутствии устройства.
- Один daemon-поток владеет OpenAL device/context. Пул содержит 32 source; музыка и независимые потоки не вытесняются короткими эффектами.
- Декодеры подключаются через SPI `AudioDecoderProvider` (`:audio-engine`) и `ServiceLoader`. Default-путь permissive: WAV/OGG in-module + native MP3/FLAC cdylib из `render-client-rs/crates/audio-codecs-native` (minimp3 MIT, claxon Apache-2.0). JLayer/jFLAC живут только в optional `:audio-codecs-lgpl` (LGPL-2.1), не входят в публичный экспорт и не имеют приоритета над native.
- `:audio-openal:buildNativeAudioCodecs` требует Rust/cargo и пакует DLL/SO/DYLIB в ресурсы; без toolchain используйте `-Poncraft.audio.native.skip=true` (MP3/FLAC станут unsupported, не crash). Детали — `docs/AUDIO-CODECS.md`.
- Исходные файлы не перекодировать, JavaSound/`mp3spi` не возвращать.
- Нативная opt-in проверка — `:audio-openal:openAlSmoke`.

### Проверки

Запускать узкие проверки затронутых модулей, затем необходимые интеграционные:

```bash
# Ядро, сессия и UI
./gradlew :engine-core:test :slices-session:test :ui-desktop:test

# Жанровые фундаменты
./gradlew :ecs-core:test :ecs-save:test :mode-runtime:test :pathfinding:test :procgen:test
./gradlew :navmesh:test :fps-core:test :fps-demo:test
./gradlew :behavior-tree:test :steering:test :turn-scheduler:test
./gradlew :card-core:test :input-actions:test :world-streaming:test :world-streaming-ocpk:test
./gradlew :world-db:test
./gradlew :pocket-worlds:test
./gradlew :lua-scripting:test
./gradlew :lua-game-bridge:test

# Destruction и физика
./gradlew :destruction-core:test :destruction-jolt:test :physics-jolt:test

# AI
./gradlew :ai-core:test :ai-openai:test :ai-onnx:test

# Сеть, race, рендер-мост
./gradlew :net-mode:test :net-prediction:test :net-render-demo:test :net-tls:test :net-discovery:test :race-rules:test :race-demo:test
./gradlew :fps-core:test :fps-demo:test :render-api:check :render-bridge:check :render-lwjgl:check

# Аудио
./gradlew :audio-engine:test :audio-openal:test :audio-codecs-lgpl:test
./gradlew :audio-openal:verifyPermissiveRuntimeClasspath

# Native MP3/FLAC cdylib
cd render-client-rs
cargo test -p oncraft-audio-codecs-native

# Лицензии сторонних компонентов
cargo deny --manifest-path render-client-rs/Cargo.toml check licenses advisories bans sources
./gradlew checkLicense --no-parallel
```

Rust-рендер:

```bash
cd render-client-rs
cargo test -p oncraft-wgpu-renderer
cargo test -p oncraft-native
cargo fmt --check
cargo clippy -p oncraft-wgpu-renderer --all-targets --no-deps -- -D warnings
```

GPU-пробы запускаются с `--ignored --nocapture` и требуют реальный адаптер; они не входят в обычный CI-гейт. Golden frames сравниваются только на одном адаптере.

Ручная приёмка:

- UI — `./gradlew :ui-desktop:run`;
- native wgpu — `play-native.bat`, `-DebugUi` для egui-инспектора, `play-race.bat` / `play-net-render.bat`;
- LWJGL — `play.bat` (bridge + `:render-lwjgl:run`);
- web HUD — `play-web.bat`.

После ручной приёмки остановить запущенные процессы. `clean` и `--rerun-tasks` использовать только при необходимости. Не копировать старые количества тестов или «0 failures» в документацию без свежего прогона.

## 6. Правила изменений

1. Сначала прочитать текущий код и ближайшие тесты, затем датированный design-документ.
2. Не менять домен ради удобства отрисовки: расширять `FlightSession` или версионированный render contract.
3. Сохранять детерминизм, обратную совместимость JSON и существующие save-проверки.
4. Для сложного рефакторинга сначала записать ограничения и план; не смешивать независимые изменения.
5. Не возвращать удалённые модули и API из исторических документов.
6. Новые модули подключать через convention-плагины `build-logic`; не дублировать JUnit/JaCoCo/Jackson-блоки в `build.gradle.kts`.
6. Перед завершением проверить diff, ссылки/запуск и тесты, относящиеся к изменению. Явно сообщать, что проверено, а что нет.

## 7. Лицензии сторонних компонентов

- Проект распространяется под Apache-2.0 (`LICENSE`), атрибуции — в `NOTICE`. Инвентарь зависимостей — `docs/THIRD-PARTY.md`, политика — `docs/LICENSING.md`, ресурсы — `docs/ASSET-LICENSES.md`.
- Новые зависимости — только permissive (MIT, Apache-2.0, BSD, ISC, Zlib, CC0, BSL-1.0, Unlicense, 0BSD, Unicode-3.0). GPL/LGPL/AGPL/SSPL в ядро и поставляемые модули не добавлять.
- MPL-2.0 допускается только как scoped-исключение в `deny.toml` с обоснованием; не расширять глобальный allow-list без аудита.
- Перед добавлением зависимости прогнать `cargo deny check licenses advisories bans sources` и `./gradlew checkLicense --no-parallel`, обновить `docs/THIRD-PARTY.md` и, если требуется, `NOTICE`.
- Не удалять upstream-заметки и лицензионные файлы из vendored-пакетов; не переописывать MPL/LGPL-компоненты как Apache-2.0.
