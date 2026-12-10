# OnCraft — Project Documentation

Это короткий стабильный обзор проекта. Подробности не дублируются здесь: у каждой подсистемы есть отдельный действующий документ.

## Назначение и стек

OnCraft — детерминированное игровое ядро и одиночная космическая RPG с Activity-квестами, полётом, пошаговым боем, корабельными модулями и симуляцией NPC. Движок развивается как самостоятельная платформа: жанрово-нейтральные модули (ECS, pathfinding, procgen, behavior trees, steering, turn scheduler, card core, input actions, AI runtime) не зависят от космической темы.

- Kotlin 2.1.20, JVM 17;
- Gradle Wrapper, Jackson, Kotlin Coroutines;
- Compose Desktop для desktop UI; web HUD как альтернативный клиент;
- Rust/wgpu для внешнего рендера (`render-client-rs`, `oncraft-native.exe`);
- LWJGL/OpenGL для альтернативного клиента;
- OpenAL через общий аудио-backend;
- JUnit 5, Compose UI Test, Rust probes.

Актуальные версии библиотек находятся в `gradle/libs.versions.toml`, список модулей — в `settings.gradle.kts`.

## Архитектура в двух абзацах

`RootSlices.bootstrap(args)` последовательно создаёт Core → Content → Registry → Domain → Player → Session. Источники JSON превращаются в registries, движки получают registries, а runtime сессия владеет изменяемым состоянием. UI обращается к системной сессии через `FlightSession`.

Внешний рендер работает отдельным процессом. `:render-bridge` запускает тот же доменный `GameLoop`, принимает версионированные команды и публикует снапшоты по loopback JSON Lines/TCP; `render-client-rs` (wgpu) и `:render-lwjgl` — альтернативные клиенты. Это не multiplayer и не второй игровой движок. Сетевой режим `:net-protocol`/`:net-mode`/`:net-render-demo` также остаётся loopback demo-слоем.

## Карта подсистем

| Подсистема | Основные модули | Документ |
|---|---|---|
| Bootstrap | `:slices-*`, `:app` | [ARCHITECTURE.md](ARCHITECTURE.md) |
| Сессия | `:session-api`, `:slices-session` | [ARCHITECTURE.md](ARCHITECTURE.md) |
| Activity | `:activity-model`, `:activity-engine`, `:stat-*`, `:social-*`, `:minigame-model` | [docs/QUESTS.md](docs/QUESTS.md) |
| Галактика и полёт | `:galaxy-*`, `:space-model`, `:system-state`, `:flight-engine` | [docs/GALAXY.md](docs/GALAXY.md) |
| Корабль и бой | `:ship-model`, `:blueprint-*`, `:combat-*` | [docs/COMBAT-ROADMAP.md](docs/COMBAT-ROADMAP.md), [docs/INVENTORY-ROADMAP.md](docs/INVENTORY-ROADMAP.md) |
| Мир и репутация | `:world-*`, `:reputation-*`, `:faction-model` | [docs/LIVING-WORLD-ROADMAP.md](docs/LIVING-WORLD-ROADMAP.md) |
| Жанровые фундаменты | `:ecs-*`, `:pathfinding`, `:procgen`, `:behavior-tree`, `:steering`, `:turn-scheduler`, `:card-core`, `:input-actions`, `:world-streaming` | [docs/INDEX.md](docs/INDEX.md) |
| Destruction | `:destruction-core`, `:destruction-jolt`, `:physics-jolt` | [docs/DESTRUCTION.md](docs/DESTRUCTION.md) |
| AI | `:ai-core`, `:ai-openai` | [docs/AI-CORE.md](docs/AI-CORE.md), [docs/AI-OPENAI.md](docs/AI-OPENAI.md) |
| Скриптинг | `:lua-scripting`, `:lua-game-bridge` | [docs/LUA-SCRIPTING.md](docs/LUA-SCRIPTING.md), [docs/LUA-GAME-BRIDGE.md](docs/LUA-GAME-BRIDGE.md) |
| Сохранения | `:save-model`, `:replay-model`, `:ecs-save` | [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md), [docs/ECS-SAVE.md](docs/ECS-SAVE.md) |
| Pocket worlds | `:world-db`, `:pocket-worlds` | [docs/WORLD-DB.md](docs/WORLD-DB.md), [docs/POCKET-WORLDS.md](docs/POCKET-WORLDS.md) |
| Внешний рендер | `:render-api`, `:render-bridge`, `:render-lwjgl`, `render-client-rs` | [docs/RUNNING-NATIVE.md](docs/RUNNING-NATIVE.md), [docs/render-acceptance.md](docs/render-acceptance.md) |
| Сеть | `:net-protocol`, `:net-mode`, `:net-render-demo` | [docs/NETWORK-MODE.md](docs/NETWORK-MODE.md), [docs/NET-RENDER.md](docs/NET-RENDER.md) |
| Аудио | `:audio-engine`, `:audio-openal` | [ARCHITECTURE.md](ARCHITECTURE.md#6-аудио) |
| Контент | `content/`, `:slices-content`, `:slices-registry`, `:content-validator` | [content/README.md](content/README.md) |
| Ассеты | `:asset-pipeline`, `render-import`, `render-assets` | [docs/ASSET-PACK.md](docs/ASSET-PACK.md), [docs/GLTF-IMPORT.md](docs/GLTF-IMPORT.md) |

Полный перечень — [docs/MODULES.md](docs/MODULES.md).

## Запуск

```powershell
# Compose Desktop
.\gradlew.bat :ui-desktop:run

# Native wgpu-клиент (рекомендуется)
.\play-native.bat
.\play-native.bat -SmokeTest

# Гонки и сеть
.\play-race.bat -SmokeTest
.\play-net-render.bat -SmokeTest

# Тесты: узкие модули, затем интеграционные
.\gradlew.bat :engine-core:test :ecs-core:test :ecs-save:test
.\gradlew.bat :net-mode:test :net-render-demo:test :race-rules:test :race-demo:test
cd render-client-rs
cargo test -p oncraft-wgpu-renderer
```

`:app` только выполняет bootstrap и настройку save system; интерактивного CLI нет.

## Правила документации

- `README.md`, `ARCHITECTURE.md`, `AGENTS.md`, `AI_CONTEXT.md`, `PROJECT_DOCS.md`, `docs/MODULES.md`, `docs/SAVE_FORMAT.md`, `docs/QUESTS.md`, `docs/GALAXY.md` и `content/README.md` описывают текущее состояние и должны обновляться вместе с кодом.
- `docs/ROADMAP.md` содержит приоритеты; `docs/HISTORY.md` и `CHANGELOG.md` — историю.
- `docs/TD-*`, `docs/adr/`, `docs/superpowers/specs/`, `docs/superpowers/plans/` и датированные reports — исторические материалы. Их не нужно переписывать так, будто они описывают сегодняшний код.
- Счётчики тестов, строк и коммитов не являются стабильной документацией. Свежий статус получают прогоном, а не копированием старого числа.

Полный навигатор — [docs/INDEX.md](docs/INDEX.md).
