# OnCraft — AI Context

Компактный контекст для новой рабочей сессии. Обновлять при изменении архитектурных инвариантов, а не после каждого TD. История — `docs/HISTORY.md`, статусы задач — `docs/TD-REGISTRY.md` и `docs/ROADMAP.md`. Полный индекс — `docs/INDEX.md`.

## Проект

- OnCraft: детерминированное игровое ядро и игра в духе Space Rangers 2 — галактика, полёт, Activity, рынок, бой, живой мир.
- Kotlin/JVM — игровая логика; Rust/wgpu — внешний рендер; Compose Desktop и web HUD — UI; LWJGL — альтернативный клиент.
- Kotlin 2.1.20, JVM 17, Gradle Wrapper, Jackson, Compose Desktop, LWJGL 3, OpenAL, Rust/cargo.
- Точная конфигурация: `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `render-client-rs/Cargo.toml`.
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
- `SessionSlices`: runtime, `AutoCloseable`; `GameLoop` находится здесь.
- `PlayerState` принадлежит `PlayerEngine`, а не slices-контейнеру.
- `:app` — не игровой CLI: bootstrap, save-секции и диагностика.

## Главные границы

### UI ↔ домен

- Compose использует `:session-api` и `FlightSession`, не кастует к `SystemSession`.
- `advanceTime(seconds)` меняет только игровое время. Не заменять на `tick(n)`.
- Доменные изменения, которые должен увидеть Compose, требуют события/observable-состояния; обычный `var` сам по себе recomposition не вызовет.
- UI-тесты есть в `ui-desktop/src/test`. Canvas-жесты тестируются через координаты и `waitForIdle()`.

### Ядро ↔ внешний рендер

- `:render-api`: DTO и `RENDER_SCHEMA_VERSION = 1`; binary schema v2 — opt-in.
- `:render-bridge`: headless GameLoop + loopback JSON Lines/TCP + `CommandGate`.
- `:render-lwjgl` - отдельный GL-процесс; `render-client-rs` - Rust/wgpu-клиент `oncraft-native.exe`, включая KTX2 upload, cell streaming с GPU leases, glTF import и OCPK cook.
- TCP не является сетевым multiplayer.
- Команды применяются на границе цикла, повтор `commandId` идемпотентен.
- Pending queue сервера: 1024; переполнение — `COMMAND_QUEUE_FULL`. Клиентский eviction — `COMMAND_QUEUE_OVERFLOW`.
- Другие важные коды: `DISCONNECTED`, `INCOMPATIBLE_SCHEMA`.
- GL/wgpu вызывается только в потоке, владеющем контекстом/device; Compose↔GL interop не добавлять.
- Skinned-сущности — additive `RenderSkinnedEntity` в JSON v1 и binary v2; skinned depth prepass/velocity используют общие targets.

### Жанровые фундаменты

- `:ecs-core` — generation-checked entities, typed components, stable queries, deferred commands, `EcsPlugin`.
- `:ecs-save` — versioned JSON v1 snapshot/restore ECS с exact id/generation.
- `:mode-runtime` — scoped runtime modes: per-mode `EcsWorld`/`EcsRunner`, mode-owned event subscriptions, active/background tick cadence, `RenderPolicy` gate и `ModeHost`/`ModeRuntimePlugin`.
- `:pathfinding`, `:procgen`, `:behavior-tree`, `:steering`, `:turn-scheduler`, `:card-core`, `:input-actions`, `:world-streaming`, `:race-rules` — чистые детерминированные модули без UI/платформы.
- `:world-streaming` — координатор ячеек/LOD/бюджетов; реальный OCPK/terrain IO подключается через `CellSource` позже.
- `:destruction-core` — чистая damage-модель; `:destruction-jolt` — fixed constraints и detached parts. Мешевой деформации нет.
- `:ai-core` — provider-neutral runtime; `:ai-openai` — HTTP adapter. Модели/ключи не в репозитории, реальная сеть не в тестах.
- `:ai-onnx` — CPU-only ONNX Runtime foundation: Path/byte[] models, FLOAT/INT64/INT32/BOOL tensors, metadata и serialized `run`; tokenizer, bundled models и сеть отсутствуют.
- `:lua-scripting` — sandbox на LuaJ: нет os/io/package/debug, deterministic RNG/tick, instruction budget; scripts только читают snapshot и submit-ят allowlisted команды.
- `:lua-game-bridge` — применяет Lua-команды `thrust/turn/brake` к `NetworkWorld` ровно один раз за тик; caller-owned loop и checksums.
- `:pocket-worlds` — SQLite + ECS-save: exact snapshots, cells, command journal; persistence only, не влияет на deterministic tick.
- В детерминированных путях запрещены wall clock, `Random.Default`/`kotlin.random`, hash-order и параллельные потоки.

### Сеть

- `:net-protocol` — schema v1; `:net-mode` — loopback TCP host-authoritative; `:net-render-demo` — `WorldSnapshot` → `RenderSnapshot`.
- Native input в net-render идёт через `SET_VEHICLE_INPUT` и coalescing.
- Нет prediction/reconciliation, NAT traversal, auth и dedicated server.

### Save ↔ replay

- Обычный `GameSave`: `formatVersion`, `savedAt`, `playerName`, `metadata`, `sections`.
- `SaveFormat.CURRENT_VERSION = 1`; production migrations list пуст. Не описывать несуществующие v2/v3/v4 как текущие.
- Секции: `player`, `galaxy`, `rng`, `multiplayer`, `instances`, `market`. Activity сохраняется в player state, отдельной quest-секции нет.
- Replay-autosave — отдельный формат v1: `autosave.json`, `.bak`, `commands.json`.
- Атомарная запись: `.tmp` → `ATOMIC_MOVE`, fallback `REPLACE_EXISTING`.
- ECS-мир сохраняется отдельным `:ecs-save`, а не секцией `GameSave`.

### Аудио

- Публичный API — `:audio-engine`; production backend — `:audio-openal`.
- Декодеры: SPI `AudioDecoderProvider`; default WAV/OGG + native MP3/FLAC (minimp3/claxon). JLayer/jFLAC — только optional `:audio-codecs-lgpl` (LGPL-2.1), не в публичном экспорте.
- `:audio-openal:buildNativeAudioCodecs` требует cargo; без Rust — `-Poncraft.audio.native.skip=true`, MP3/FLAC становятся unsupported без crash.
- `OpenAlBootstrap.install()` только в entry points UI/клиентов.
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

# Native wgpu-клиент
.\play-native.bat
.\play-native.bat -SmokeTest

# Гонки и сеть
.\play-race.bat -SmokeTest
.\play-net-render.bat -SmokeTest

# Точечные тесты
.\gradlew.bat :engine-core:test :ecs-core:test :ecs-save:test
.\gradlew.bat :pathfinding:test :procgen:test :behavior-tree:test
.\gradlew.bat :steering:test :turn-scheduler:test :card-core:test
.\gradlew.bat :input-actions:test :ai-core:test :ai-openai:test :ai-onnx:test
.\gradlew.bat :net-mode:test :net-render-demo:test :race-rules:test :race-demo:test
.\gradlew.bat :render-api:check :render-bridge:check :render-lwjgl:check

# Rust-рендер
cd render-client-rs
cargo test -p oncraft-wgpu-renderer
cargo test -p oncraft-native
cargo fmt --check
```

Не копировать старые счётчики тестов как текущий факт. После изменения data class использовать `--rerun-tasks` для затронутых тестов. GPU-пробы — `--ignored --nocapture` и только на реальном адаптере.
