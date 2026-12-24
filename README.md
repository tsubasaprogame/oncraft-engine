# OnCraft

OnCraft — детерминированное игровое ядро и игра в духе Space Rangers 2: галактическая песочница, полёт, Activity/диалоги, рынок, бой, живой мир и внешний рендер. Игровая логика живёт в Kotlin/JVM, рендер — в отдельном Rust/wgpu-клиенте; ядро не зависит от GPU, Compose и LWJGL.

Это одновременно движок и игра: доменные модули, жанрово-нейтральные подсистемы и вертикальные срезы развиваются вместе. Детерминизм, версионированные контракты и сохранения — обязательные инварианты, а не опция.

## Что уже есть

### Ядро и игровая логика

- Детерминированные тики, seeded RNG, EventBus/EventStore, `WorldClock`, `TickConfig`.
- Bootstrap `RootSlices.bootstrap`: Core → Content → Registry → Domain → Player → Session → Root.
- `FlightSession` — граница между UI и сессией; UI не кастует сессию к `SystemSession`.
- Галактика, полёт, посадка, автопилот, NPC, репутация, фракции, рынок, инвентарь, бой, Activity, диалоги, статистики и социальные проверки.
- Save v1 и отдельный replay-autosave v1: атомарная запись, версии, детерминированные секции.
- `engine-core` v2: плагины, typed services, plugin groups, descriptors и диагностика; расписание неизменяемо после сборки.

### Жанрово-нейтральные подсистемы

- `ecs-core` — сущности с generation, typed components, стабильные запросы, deferred commands и plugin-интеграция.
- `ecs-save` — versioned JSON v1 для ECS: typed component codecs, точное восстановление index/generation, free slots и deterministic ordering.
- `mode-runtime` — scoped runtime modes: per-mode ECS и event subscriptions, явная active/background tick cadence, render-policy gate (`FULL`/`THROTTLED`/`HEADLESS`/`PAUSED`) и `ModeHost` plugin.
- `pathfinding` — grid/hex/graph A*, Dijkstra, flow fields, smoothing и search budgets.
- `procgen` — SplitMix64-стримы, seeded collections, weighted tables и dungeon generator с гарантированной связностью.
- `behavior-tree` — tick-based деревья решений с typed blackboard, running/reset/abort и trace.
- `steering` — seek/flee/arrive/pursue/evade, boids, obstacle avoidance и path following.
- `turn-scheduler` — инициатива, раунды, фазы, action points, тайминги эффектов и event log.
- `card-core` — зоны карт, seeded shuffle/draw/reshuffle, visibility и инвариант «карта в одной зоне».
- `input-actions` — контексты ввода со стеком и предикатами, приоритеты, dead zones, ramp, N-арные chords с primary trigger, physical key mapping, статическая детекция конфликтов, запросы привязок для UI/HUD; versioned `config/input-map.json` v4, runtime remapping и atomic user profiles.
- `world-streaming` — детерминированный координатор стриминга: ячейки/кольца, LOD и hysteresis, бюджеты, prediction, pinning, retry/cancel и `CellSource` для будущего OCPK/terrain IO.
- `world-db` — SQLite-хранилище pocket worlds: metadata, cells по `(x,z,lod)`, ECS snapshots и caller-owned command log; только persistence, не симуляция.
- `pocket-worlds` — end-to-end репозиторий: `:world-db` + `:ecs-save`, exact ECS round-trip, cells, command journal, logical checksums и CLI demo.
- `lua-scripting` — sandboxed LuaJ: детерминированный RNG/tick, instruction budget, read-only snapshot и allowlisted команды; движок не мутируется напрямую.
- `lua-game-bridge` — Lua → `NetworkWorld`: read-only snapshot, allowlist `thrust`/`turn`/`brake`, exactly-once apply за тик, checksums/versioning и demo.
- `render-import` (Rust) — детерминированный glTF/GLB import: meshes/materials/textures/skins/animations, PNG/JPEG/WebP, KTX2 passthrough, meshopt LOD, `oncraft-gltf-import` CLI; `--ocpk` cooks scene+textures в OCPK v1 через `render-pack`.
- `world-streaming-ocpk` — OCPK v1-адаптер: id `cell/<x>/<z>/lod<lod>`, канонический `CellPayload` v1, бюджетные чтения и детерминированный headless demo.
- `destruction-core` + `destruction-jolt` — детерминированная модель повреждений (граф частей, critical/cosmetic, распределение урона, detach, deformation proxy) и Jolt-мост: fixed constraints, contact relative speed, отлёт деталей и reset.

### AI

- `ai-core` — provider-neutral `AiRuntime`, conversations, tool calling, allowlist и deterministic offline fallback.
- `ai-openai` — OpenAI-compatible Chat Completions adapter: tools, SSE streaming, таймауты, bounded response body и redacted errors. Модели и ключи не входят в репозиторий.
- `ai-onnx` — CPU-only ONNX Runtime foundation: загрузка caller-supplied моделей из Path/byte[], typed tensors и metadata, serialized `run` и stable error codes. Без tokenizer, bundled models и сети.

### Рендер

Внешний Rust/wgpu-клиент `render-client-rs`:

- PBR, 4-каскадный CSM с per-cascade culling, HDR/ACES, bloom, SSAO, TAA/FXAA.
- Terrain 16 км, vegetation с LOD и opt-in GPU culling + indirect draw, water, sky, clouds, particles.
- Opt-in Hi-Z occlusion для vegetation и PBR: previous-frame depth pyramid, консервативный box-тест, optional camera reprojection, fallback на frustum-only.
- PBR поддерживает opt-in GPU culling для cube/sphere-батчей (compute compact + indexed-indirect, CPU fallback).
- GPU skinning, shared CSM для skinned-моделей, skinned depth prepass и motion vectors.
- Imported glTF/GLB/OCPK-модели: `--model-scene` принимает cooked JSON, OCPK и сырой `.glb`/`.gltf`; dynamic `RenderSnapshot.modelInstances` (`--model id=path`), GPU-кэш по id, группировка по модели, tint/emissive; glTF alpha modes, `KHR_materials_transmission` как alpha-приближение и `--material-overrides`; skins/clips через GPU skinning, `--model-clip` для стартового клипа и `--attach` для оборудования на костях; камера model-scene кадрирует и миллиметровые CAD-детали, и крупные сцены; выбор, панель/гизмо трансформации и сохранение правок в `oncraft.scene-edit` v2 с SHA-256 базы; `--bake-scene` запекает правки в самостоятельный JSON/OCPK; LOD не поддерживается.
- Deterministic render report, same-adapter golden frames, scene preview CLI, GPU timings и acceptance scenes.
- JSON Lines schema v1 и opt-in binary schema v2; additive `RenderSkinnedEntity` в обоих каналах.
- OCPK asset pack, GPU residency/leases, hot reload и `oncraft-asset-gpu` CLI.
- KTX2 upload: RGBA8, BC7, BC5, BC3, BC4, BC6H; mips/layers/cubemap, BC feature gating, без runtime-энкодера.
- Headless-скриншот `--screenshot <FILE>`: один offscreen-кадр из demo-сцены или JSON-снапшота в PNG, без окна и захвата экрана; камера задаётся `--camera-distance`/`--camera-yaw`.

### Сеть

- `net-protocol` — версионированные envelope/messages, checksums и deterministic `NetSession`.
- `net-mode` — TCP host-authoritative режим на 8 игроков (loopback по умолчанию, LAN bind), fixed-step world, reconnect grace, opt-in rate limit, exact state export/restore и headless demo.
- `net-tls` — opt-in JDK TLS и shared-secret auth поверх framed transport.
- `net-discovery` — UDP-объявления LAN-комнат и bounded listener; не передаёт секреты и не заменяет TLS/auth.
- `net-prediction` — детерминированный client-side prediction/reconciliation поверх `NetworkWorld`: bounded history, replay, error metrics и socket-free demo; протокол и render contract не меняет.
- `net-render-demo` — `WorldSnapshot` → `RenderSnapshot` → render TCP → native-клиент; окно играбельно через `SET_VEHICLE_INPUT`.
- Пока это LAN/demo-транспорт одного хоста: без NAT traversal, relay, matchmaking и dedicated server; prediction foundation ещё не подключён к native launcher.

### Инструменты

- `:ui-desktop` — Compose Desktop UI, sandbox/model editor и UI-тесты.
- `:editor` и scene-preview — редактирование сцен и headless-превью.
- `:asset-pipeline` — content manifest, PNG import, cache и OCPK writer/reader.
- `:world-streaming-ocpk` — OCPK-адаптер стриминга ячеек и CLI demo (`:world-streaming-ocpk:run`).
- `:audio-engine` / `:audio-openal` — фасад аудио, OpenAL backend с no-op fallback, WAV/OGG и permissive native MP3/FLAC (minimp3/claxon). Опциональный `:audio-codecs-lgpl` (JLayer/jFLAC, LGPL-2.1) не входит в default/публичный экспорт.
- `:packaging` — переносимый Windows-архив race demo.
- `:forza-telemetry` — Forza Data Out, запись сессий и офлайн-пресеты автомобиля.

## Требования

- JDK 17+.
- Gradle wrapper из репозитория (Gradle 8.13+).
- Windows x86-64 для Jolt и OpenAL native-библиотек; остальная JVM-часть кроссплатформенна.
- Rust toolchain (`cargo`) и C-компилятор (MSVC build tools на Windows) для `render-client-rs` и permissive MP3/FLAC cdylib (`:audio-openal:buildNativeAudioCodecs`; `minimp3-sys` собирает C-исходники через `cc`). Без Rust передайте `-Poncraft.audio.native.skip=true`: WAV/OGG останутся, MP3/FLAC станут unsupported без crash.
- Node.js LTS — только для web HUD (`ui-web/`).

## Быстрый старт

Все команды выполняются из корня репозитория.

```powershell
# Сборка JVM-части
.\gradlew.bat build

# Compose Desktop UI
.\gradlew.bat :ui-desktop:run

# Диагностический bootstrap без игрового CLI
.\gradlew.bat :app:run
```

### Native wgpu-клиент

```powershell
.\play-native.bat
.\play-native.bat -SmokeTest
.\play-native.bat -DebugUi
```

`play-native.bat` запускает render bridge и release `oncraft-native.exe`. Подробности, флаги `-Backend`, `-Adapter`, `-Port`, `-BridgeOnly`, `-ClientOnly` — в [docs/RUNNING-NATIVE.md](docs/RUNNING-NATIVE.md).

Старый LWJGL-клиент остаётся альтернативой:

```powershell
.\play.bat
```

### Web HUD

```powershell
.\play-web.bat
```

Нужны JDK 17+ и Node.js LTS. HUD открывается на `http://127.0.0.1:4780` и работает как альтернативный клиент того же render bridge; подробности — [ui-web/README.md](ui-web/README.md).

### Гонки и вертикальные срезы

```powershell
.\play-race.bat
.\play-race.bat -SmokeTest

.\play-skinned.bat
.\play-skinned.bat -SmokeTest

.\play-forza.bat
.\play-forza.bat -SmokeTest
```

- `play-race.bat` — Jolt-машина, трасса, checkpoints, lap timing, standings.
- `-Doncraft.race.bots=0..3` — ghost-AI-соперники без car-vs-car коллизий.
- `play-race.bat -TruckBody <path> -TruckWheel <path>` (и опционально `-TruckWheelFront` / `-TruckWheelFrontRight` / `-TruckWheelRear` / `-TruckWheelRearRight` / `-TruckManifest <path>`) — опциональные локальные GLB/GLTF/JSON/OCPK-модели грузовика через `RenderSnapshot.modelInstances` и локальный JSON-манифест размещения колёс; `-TruckCar <race-car.json>` (`-TruckLivery`, `-TruckHealth`) подключает пакет `oncraft.race-car` v1, включая оригинальные `race-assets/cars/derby_banger` и `vandal_coupe`; без моделей остаётся прежний placeholder `car`. Пути, схема манифеста и контракт координат — в [docs/RUNNING-RACE.md](docs/RUNNING-RACE.md#optional-imported-truck-models).
- `play-race.bat -WorldModel <path>` / `-WorldManifest <path>` (`-WorldPosition`, `-WorldYaw`, `-WorldScale`) — опциональное локальное окружение мира как статический `world` model instance вместо placeholder-арены; Jolt-физика, чекпоинты и гоночные правила не меняются. Формат манифеста и размещение — в [docs/RUNNING-RACE.md](docs/RUNNING-RACE.md#optional-local-world-environment).
- `play-skinned.bat` — opt-in анимированный skinned `BAR`.
- `play-forza.bat` — пресет из Forza telemetry.
- Документация: [docs/RUNNING-RACE.md](docs/RUNNING-RACE.md), [docs/RACE-PHYSICS.md](docs/RACE-PHYSICS.md), [docs/RACE-RULES.md](docs/RACE-RULES.md).

### Модели и анимация

```powershell
.\play-model.bat render-client-rs\fixtures\model-scene\skinned-hero.glb
.\play-model.bat render-client-rs\fixtures\model-scene\skinned-hero.glb -Clip wave
.\play-model.bat render-client-rs\fixtures\model-scene\skinned-hero.glb -Clip wave -Attach hand=render-client-rs\fixtures\model-scene\scene.json
.\play-model.bat render-client-rs\fixtures\model-scene\multi-clip-hero.glb -Ui render-client-rs\fixtures\ui\animation-demo.json
.\play-model.bat render-client-rs\fixtures\model-scene\multi-clip-hero.glb -Materials render-client-rs\fixtures\model-scene\animation-demo.materials.json
.\play-model.bat render-client-rs\fixtures\model-scene\skinned-hero.glb -SmokeTest
```

- `play-model.bat` — bridge-free просмотр импортированной сцены; принимает `.glb`,
  `.gltf`, cooked JSON и OCPK.
- `-Clip <name|N|none>` — стартовый клип; `[`/`]` переключают клипы, Space ставит
  на паузу, R перезапускает (в режиме `--model-scene`).
- `-Attach <bone>=<file>` — модель на именованной кости; можно повторять.
- `-Materials <file>` — JSON `oncraft.model-material-overrides` v1: baseColor,
  metallic, roughness, emissive, alphaMode/alphaCutoff для материала или объекта.
- ЛКМ выбирает импортированную деталь/инстанс в 3D, `Esc` или `Close` в панели
  снимает выбор; ПКМ — орбита (yaw/pitch), СКМ — панорама, колесо — зум,
  `F` — кадрировать выбор, `Home` — исходный вид. У выбранной статической
  детали стрелки двигают X/Z, `PageUp`/`PageDown` — Y (`Shift` ×10, `Alt` ×0.1),
  `1`/`2`/`3` переключают translate/rotate/scale, а перетаскивание цветной оси
  или кольца гизмо левой кнопкой двигает, вращает или масштабирует деталь. `Ctrl+S`
  сохраняет `oncraft.scene-edit` v2 с SHA-256 базового ассета (цель —
  `--export-scene`/`-Export` или файл рядом с исходной сценой). `-IgnoreHash`
  открывает устаревший edit с предупреждением, `-Bake <file>` запекает правки в
  самостоятельный `.json`/`.ocpk`. Привязки `select`/`context_menu` лежат в
  `config/input-map.json`.
- `-Ui <file> -Screen <id>` — версионированный `oncraft.ui-document` v1:
  окна, вложенные панели, списки, кнопки, tooltips, PNG-картинки,
  кликабельные image-регионы и data bindings. Экран может управлять
  анимацией: `anim-prev`/`anim-next`/`anim-pause`/`anim-restart`/`anim-loop`/
  `anim-speed` и биндинги `{{anim-clip}}`, `{{anim-status}}`, `{{anim-looping}}`.
  Готовый экран — `fixtures/ui/animation-demo.json` для `multi-clip-hero.glb`
  с клипами `wave`, `jump`, `spin`. Схема — [docs/UI-DOCUMENT.md](docs/UI-DOCUMENT.md).
- Подробности и ограничения — [docs/MODEL-SCENE-RUNTIME.md](docs/MODEL-SCENE-RUNTIME.md).

### Шутер от первого лица

```powershell
.\play-fps.bat
.\play-fps.bat -SmokeTest
```

`play-fps.bat` — детерминированная Jolt-арена с `CharacterVirtual`, hitscan-оружием и
first-person камерой. Управление: WASD, мышь, Space (прыжок), Shift (спринт),
Ctrl (присед), LMB (огонь), F (перезарядка), R (респавн).
Документация: [docs/FPS.md](docs/FPS.md), [docs/NAVMESH.md](docs/NAVMESH.md).

### RPG-срез

```powershell
.\play-rpg.bat
.\play-rpg.bat -SmokeTest
```

`play-rpg.bat` — оригинальный first-person RPG-срез: побег из Cinderwatch, дорога
долины Thornvale с засадой Gloamfang и ворота города Alderwatch. Управление: WASD,
мышь, Space (прыжок), Shift (спринт), LMB (меч), RMB/Q (заклинание), E
(взаимодействие), R (сброс). Документация: [docs/RPG.md](docs/RPG.md).

### Разрушения

```powershell
.\play-destruction.bat
.\play-destruction.bat -SmokeTest
```

`play-destruction.bat` — детерминированная Jolt-сборка из 10 частей: автоматические удары по
фиксированному скрипту, отрыв деталей в стабильном порядке, сброс цикла и native-окно.
Документация: [docs/DESTRUCTION-DEMO.md](docs/DESTRUCTION-DEMO.md).

### IRON YARD (demolition derby)

```powershell
.\play-iron-yard.bat
.\play-iron-yard.bat -SmokeTest
```

`play-iron-yard.bat` — детерминированное демолишн-дерби Derby Six с 3D-сценой арены и
гаражом/тюнингом: 9 машин, сменные детали, зоны повреждений, N₂O, радар и таблица очков.
Управление: WASD/стрелки, Space (ручник), Shift (N₂O), R (сброс), P (пауза), T (краш-тест), Q/E (категории), мышь (кнопки, колесо, перетаскивание). Документация: [docs/IRON-YARD.md](docs/IRON-YARD.md).

### Стартовый шаблон игры

```powershell
.\play-template.bat
.\play-template.bat -SmokeTest

# headless-проверка save/load без native-окна
.\gradlew.bat :template-demo:run --args="--smoke --ticks 240" --console=plain
```

`play-template.bat` запускает копируемый шаблон `:template-demo`: детерминированная ECS-сцена,
seeded pickups, SQLite pocket-world save/load, schema-v1 `RenderSnapshot` и native-клиент.
Документация: [docs/TEMPLATE.md](docs/TEMPLATE.md).

### Сетевой режим

```powershell
.\play-net.bat
.\play-net-render.bat
.\play-net-render.bat -SmokeTest
```

- `play-net.bat` — headless host/client demo.
- `play-net-render.bat` — host + local client + render server + native window; W/S/A/D/Space/R отправляются как `SET_VEHICLE_INPUT`.
- `.\gradlew.bat :net-prediction:run` — headless host + predicting client с scripted latency/loss, без сокетов.
- Документация: [docs/NETWORK-MODE.md](docs/NETWORK-MODE.md), [docs/NET-TLS.md](docs/NET-TLS.md), [docs/NET-DISCOVERY.md](docs/NET-DISCOVERY.md), [docs/NET-PREDICTION.md](docs/NET-PREDICTION.md), [docs/NET-RENDER.md](docs/NET-RENDER.md).

## Проверки

Запускать узкие проверки затронутых модулей, затем интеграционные. Полный `build` перед крупными изменениями.

Общие настройки модулей живут в included build `build-logic/`: `oncraft.kotlin-library`, `oncraft.jackson-library`, `oncraft.application`, `oncraft.junit5`, `oncraft.render-quality`. Новые модули подключают конвенцию вместо копирования `plugins`/`testImplementation`/JaCoCo-блоков. Сейчас 49 модулей используют convention-плагины; история миграции — в [docs/MODULE-CONSOLIDATION.md](docs/MODULE-CONSOLIDATION.md).

```powershell
# Ядро и сессия
.\gradlew.bat :engine-core:test :slices-session:test :ui-desktop:test

# Новые жанровые фундаменты
.\gradlew.bat :ecs-core:test :ecs-save:test :pathfinding:test :procgen:test
.\gradlew.bat :behavior-tree:test :steering:test :turn-scheduler:test :card-core:test
.\gradlew.bat :input-actions:test :world-streaming:test :world-streaming-ocpk:test :ai-core:test :ai-openai:test
.\gradlew.bat :lua-scripting:test :lua-game-bridge:test :world-db:test :pocket-worlds:test
.\gradlew.bat :destruction-core:test :destruction-jolt:test :physics-jolt:test

# Сеть и race
.\gradlew.bat :net-mode:test :net-tls:test :net-discovery:test :net-prediction:test :net-render-demo:test :race-rules:test :race-demo:test

# Рендер
cd render-client-rs
cargo test -p oncraft-wgpu-renderer
cargo test -p oncraft-native
cargo test -p oncraft-render-import
cargo test -p oncraft-audio-codecs-native
cargo fmt --check
```

```powershell
# Аудио: WAV/OGG + native MP3/FLAC, изоляция optional LGPL
.\gradlew.bat :audio-engine:test :audio-openal:test :audio-codecs-lgpl:test
.\gradlew.bat :audio-openal:verifyPermissiveRuntimeClasspath
```

Если Windows-сборка `meshopt` падает на `cl.exe` из-за sandbox, укажите writable `TEMP`/`TMP` (например, `.run/temp`) перед `cargo`.

GPU-пробы запускаются с `--ignored --nocapture`; они требуют адаптер и не входят в обычный CI-гейт. Golden frames сравниваются только на одном адаптере.

## Структура репозитория

Сейчас 99 Gradle-модулей; 49 из них используют convention-плагины `build-logic`.

| Группа | Модули |
|---|---|
| Ядро | `core`, `engine-core`, `i18n`, `event`, `tick-model`, `formula` |
| Домен | `*-model`/`*-engine` (ship, combat, activity, market, inventory, player); консолидированные `dialogue`, `social`, `galaxy`, `world`, `event`, `reputation`, `stat` |
| Slices | `slices-core`, `slices-content`, `slices-registry`, `slices-domain`, `slices-player`, `slices-session`, `slices-root` |
| Жанровые фундаменты | `ecs-core`, `ecs-save`, `pathfinding`, `procgen`, `behavior-tree`, `steering`, `turn-scheduler`, `card-core`, `input-actions`, `world-streaming`, `world-streaming-ocpk` |
| Скриптинг | `lua-scripting`, `lua-game-bridge` |
| AI | `ai-core`, `ai-openai`, `ai-onnx` |
| Физика | `physics`, `physics-jolt`, `race-rules`, `destruction-core`, `destruction-jolt` |
| Рендер (JVM) | `render-api`, `render-protocol-v2`, `render-snapshot-client`, `render-bridge`, `render-lwjgl` |
| Рендер (Rust) | `render-client-rs` (`wgpu-renderer`, `native`, `render-assets`, `render-streaming`, `render-import`, `render-pack`, `render-report`, scene preview) |
| Сеть | `net-protocol`, `net-mode`, `net-tls`, `net-discovery`, `net-prediction`, `net-render-demo` |
| Контент и ассеты | `asset-pipeline`, `animation-core`/`animation-format`, `scene-model`, `minigame-model` |
| Инструменты | `ui-desktop`, `editor`, `audio-engine`/`audio-openal`/`audio-codecs-lgpl` (optional), `packaging`, `forza-telemetry`, `session-api`, `app` |
| Хранение | `save-model`, `replay-model`, `ecs-save`, `world-db`, `pocket-worlds` |

Полная карта — [docs/MODULES.md](docs/MODULES.md); аудит и план консолидации — [docs/MODULE-CONSOLIDATION.md](docs/MODULE-CONSOLIDATION.md). Архитектурные границы — [ARCHITECTURE.md](ARCHITECTURE.md). Правила разработки и AI-агентов — [AGENTS.md](AGENTS.md).

## Сохранения и детерминизм

- `SaveFormat.CURRENT_VERSION = 1`; production `SaveMigrator` пока без миграций.
- Обычный save: `<slot>.json.tmp` → `ATOMIC_MOVE + REPLACE_EXISTING`, fallback на `REPLACE_EXISTING`.
- Replay-autosave — отдельный формат v1 (`autosave.json`, `autosave.json.bak`, `commands.json`).
- Игровая логика использует seeded RNG, stable iteration order и caller-driven clocks.
- Wall clock, `Random.Default`, hash-order и параллельные потоки недопустимы в детерминированных путях.

Подробности — [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md).

## Документация

- [docs/INDEX.md](docs/INDEX.md) — индекс актуальных документов.
- [ARCHITECTURE.md](ARCHITECTURE.md) — схема модулей, потоков и протоколов.
- [docs/MODULES.md](docs/MODULES.md) — карта всех Gradle-модулей.
- [docs/GODOT-MIGRATION.md](docs/GODOT-MIGRATION.md) — перенос Godot-игры: совместимость, маппинг, план на день.
- [docs/GODOT-COMPATIBILITY.md](docs/GODOT-COMPATIBILITY.md) — пробелы по фичам Godot и обходные пути.
- [docs/AI-GODOT-MIGRATION-PROMPTS.md](docs/AI-GODOT-MIGRATION-PROMPTS.md) — промпты миграции для Claude/Codex/Kimi.
- [docs/ENGINE-PLUGINS.md](docs/ENGINE-PLUGINS.md) — plugin v2 и typed services.
- [docs/ECS-CORE.md](docs/ECS-CORE.md) — ECS.
- [docs/ECS-SAVE.md](docs/ECS-SAVE.md) — versioned snapshot/restore для ECS.
- [docs/WORLD-DB.md](docs/WORLD-DB.md) — SQLite pocket worlds, cells, ECS snapshots и command journal.
- [docs/POCKET-WORLDS.md](docs/POCKET-WORLDS.md) — end-to-end pocket-world repository, exact ECS restore и CLI.
- [docs/LUA-SCRIPTING.md](docs/LUA-SCRIPTING.md) — sandboxed Lua и host command boundary.
- [docs/LUA-GAME-BRIDGE.md](docs/LUA-GAME-BRIDGE.md) — Lua → NetworkWorld: allowlist, tick apply и checksums.
- [docs/GLTF-IMPORT.md](docs/GLTF-IMPORT.md) — glTF/GLB import, meshopt LOD и CLI.
- [docs/WORLD-STREAMING.md](docs/WORLD-STREAMING.md) — координатор стриминга мира.
- [docs/WORLD-STREAMING-OCPK.md](docs/WORLD-STREAMING-OCPK.md) — OCPK cell id/payload, source, бюджет и CLI demo.
- [docs/DESTRUCTION.md](docs/DESTRUCTION.md) — damage core и Jolt breakable parts.
- [docs/PATHFINDING.md](docs/PATHFINDING.md), [docs/PROCGEN.md](docs/PROCGEN.md), [docs/BEHAVIOR-TREE.md](docs/BEHAVIOR-TREE.md), [docs/STEERING.md](docs/STEERING.md) — AI/navigation foundations.
- [docs/TURN-SCHEDULER.md](docs/TURN-SCHEDULER.md), [docs/CARD-CORE.md](docs/CARD-CORE.md) — turn-based/card genres.
- [docs/AI-CORE.md](docs/AI-CORE.md), [docs/AI-OPENAI.md](docs/AI-OPENAI.md), [docs/AI-ONNX.md](docs/AI-ONNX.md) — AI runtime и адаптеры.
- [docs/NETWORK-MODE.md](docs/NETWORK-MODE.md), [docs/NET-TLS.md](docs/NET-TLS.md), [docs/NET-DISCOVERY.md](docs/NET-DISCOVERY.md), [docs/NET-PREDICTION.md](docs/NET-PREDICTION.md), [docs/NET-RENDER.md](docs/NET-RENDER.md) — сетевой режим, TLS/auth, LAN discovery и prediction foundation.
- [docs/RENDER-HIGH-END-PLAN.md](docs/RENDER-HIGH-END-PLAN.md), [docs/RENDER-TERRAIN.md](docs/RENDER-TERRAIN.md), [docs/RENDER-MOTION.md](docs/RENDER-MOTION.md), [docs/RENDER-HIZ-OCCLUSION.md](docs/RENDER-HIZ-OCCLUSION.md), [docs/RENDER-AUDIT-2026-12-10.md](docs/RENDER-AUDIT-2026-12-10.md) — рендер.
- [docs/KTX2.md](docs/KTX2.md), [docs/ASSET-PACK.md](docs/ASSET-PACK.md) — текстуры и OCPK.
- [docs/DEBUG-UI.md](docs/DEBUG-UI.md) — нативный egui-инспектор и hot reload.
- [docs/QUESTS.md](docs/QUESTS.md), [docs/GALAXY.md](docs/GALAXY.md), [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md) — контент и сохранения.
- [docs/THIRD-PARTY.md](docs/THIRD-PARTY.md), [docs/LICENSING.md](docs/LICENSING.md) — инвентаризация зависимостей и лицензионная политика.

## Лицензия

OnCraft распространяется под [Apache License 2.0](LICENSE). Обязательные
атрибуции сторонних компонентов собраны в [NOTICE](NOTICE), полный инвентарь
Rust/Gradle-зависимостей — в [docs/THIRD-PARTY.md](docs/THIRD-PARTY.md), правила
добавления зависимостей — в [docs/LICENSING.md](docs/LICENSING.md). Ресурсы
(модели, текстуры, шрифты) лицензируются отдельно; см.
[docs/ASSET-LICENSES.md](docs/ASSET-LICENSES.md).

Лицензионный гейт:

```powershell
cargo deny --manifest-path render-client-rs/Cargo.toml check licenses advisories bans sources
.\gradlew.bat checkLicense --no-parallel
```

## Текущие ограничения

- Тонкая настройка Jolt (масса, CdA, руль, длинная трасса) отложена.
- Сетевой режим — loopback, без NAT traversal и auth; `net-prediction` подключён к demo через `--prediction`, но remote prediction/interpolation нет.
- AI-адаптеры не поставляют модель и не ходят в сеть из тестов.
- `world-streaming` + `world-streaming-ocpk` читают OCPK-ячейки, Rust `render-streaming` держит GPU leases; интеграция с terrain/frame graph ещё впереди.
- KTX2 загружается в GPU, но материалы рендера ещё не используют его как источник текстур.
- Destruction — честный слой «детали отваливаются по урону» с deformation proxy; мешевой деформации/сварки пока нет.
- GPU culling, skinning и motion vectors покрыты пробами, но кросс-адаптерные golden-гейты сознательно не используются.
