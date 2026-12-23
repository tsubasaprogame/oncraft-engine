# Документация OnCraft

## С чего начать

1. [README.md](../README.md) — что уже есть, требования, быстрый старт и все лаунчеры.
2. [ARCHITECTURE.md](../ARCHITECTURE.md) — slices, runtime, render, network, ECS/AI и save/replay.
3. [AGENTS.md](../AGENTS.md) — правила изменений, детерминизм и проверки.
4. [MODULES.md](MODULES.md) — все Gradle-модули и их назначение.
5. [MODULE-CONSOLIDATION.md](MODULE-CONSOLIDATION.md) — аудит графа, convention-плагины, фазы слияния и план сокращения модулей.
6. [AI_CONTEXT.md](../AI_CONTEXT.md) — краткий контекст для AI-агента.
7. [CI.md](CI.md) — фильтры CI, PR/main-политика и бюджет hosted-runner'ов.

## Действующие справочники

### Ядро, ECS и жанровые фундаменты

| Документ | Содержание |
|---|---|
| [ENGINE-PLUGINS.md](ENGINE-PLUGINS.md) | EnginePlugin v2: descriptors, typed services, groups, diagnostics |
| [RUNTIME-MODES.md](RUNTIME-MODES.md) | Scoped runtime modes: per-mode ECS, event subscriptions, tick cadence, render policy |
| [ECS-CORE.md](ECS-CORE.md) | Сущности, typed components, запросы, deferred commands, ECS plugin |
| [ECS-SAVE.md](ECS-SAVE.md) | Versioned JSON v1 snapshot/restore ECS, codecs, exact id/generation |
| [WORLD-STREAMING.md](WORLD-STREAMING.md) | Ячейки/кольца, LOD и hysteresis, бюджеты, prediction, pinning, adapter boundary |
| [WORLD-STREAMING-OCPK.md](WORLD-STREAMING-OCPK.md) | OCPK v1 cell id/payload, pack writer, caller-driven source, бюджет и CLI demo |
| [WORLD-DB.md](WORLD-DB.md) | SQLite schema v2 для pocket-worlds, versioned snapshots, cells, entity records и command log; миграции, порядок и границы детерминизма |
| [POCKET-WORLDS.md](POCKET-WORLDS.md) | End-to-end repository: world metadata, versioned ECS snapshots, cells, command journal, checksums и CLI demo |
| [TEMPLATE.md](TEMPLATE.md) | Copyable template: deterministic ECS + seeded pickups, pocket-world save/load, RenderSnapshot, native launcher и smoke |
| [PATHFINDING.md](PATHFINDING.md) | Grid/hex/graph A*, Dijkstra, flow fields, smoothing, budgets |
| [NAVMESH.md](NAVMESH.md) | Recast/Detour navmesh: build, path/nearest/ray/random queries, crowd, determinism |
| [FPS.md](FPS.md) | First-person controller на Jolt `CharacterVirtual`, hitscan, `SET_FPS_INPUT`, first-person camera и viewmodel |
| [PROCGEN.md](PROCGEN.md) | SplitMix64 streams, seeded collections/tables, weighted rolls, dungeon generator |
| [BEHAVIOR-TREE.md](BEHAVIOR-TREE.md) | Tick-based behavior trees, blackboard, running/reset/abort, trace |
| [STEERING.md](STEERING.md) | Seek/arrive/pursue, boids, obstacle avoidance, path following, blending |
| [TURN-SCHEDULER.md](TURN-SCHEDULER.md) | Инициатива, раунды, фазы, action points, timed effects, event log |
| [CARD-CORE.md](CARD-CORE.md) | Card/deck/zone primitives, seeded shuffle/draw, visibility |
| [INPUT-ACTIONS.md](INPUT-ACTIONS.md) | Device-agnostic controls, physical keys, contexts, dead zones, ramp, buffering, chords |
| [INPUT-MAP.md](INPUT-MAP.md) | Versioned `config/input-map.json`, default bindings, runtime remapping, user profiles, atomic persistence |

### AI

| Документ | Содержание |
|---|---|
| [AI-CORE.md](AI-CORE.md) | Provider-neutral runtime, conversations, tools, orchestration, offline fallback |
| [AI-OPENAI.md](AI-OPENAI.md) | OpenAI-compatible Chat Completions adapter, SSE streaming, errors |
| [AI-ONNX.md](AI-ONNX.md) | CPU-only ONNX Runtime tensor/session foundation, model lifecycle, tensors, errors |

### Скриптинг

| Документ | Описание |
|---|---|
| [LUA-SCRIPTING.md](LUA-SCRIPTING.md) | Sandboxed deterministic Lua: libs, host boundary, commands, budget/errors, replay |
| [LUA-GAME-BRIDGE.md](LUA-GAME-BRIDGE.md) | Lua → `NetworkWorld`: host snapshot, allowlist `thrust`/`turn`/`brake`, tick/apply semantics, replay versions, demo |

### Игровая логика и контент

| Документ | Содержание |
|---|---|
| [QUESTS.md](QUESTS.md) | Activity/Step/Choice/Condition/Action-схема |
| [GALAXY.md](GALAXY.md) | JSON галактики, систем, орбит, объектов и маршрутов |
| [NETWORK.md](NETWORK.md) | История и границы сетевой модели |
| [SAVE_FORMAT.md](SAVE_FORMAT.md) | GameSave v1, секции, version checks, replay-autosave |
| [SCENE_FORMAT.md](SCENE_FORMAT.md) | SceneDocument v1, atomic loader/saver и reflection-дескрипторы |
| [PREFAB_FORMAT.md](PREFAB_FORMAT.md) | ScenePrefab v1 и deterministic instantiator |
| [ASSET-PACK.md](ASSET-PACK.md) | OCPK v1: layout, Kotlin writer/reader, Rust reader/registry, handles, streaming |
| [RENDER-STREAMING.md](RENDER-STREAMING.md) | Rust OCPK cells → GPU residency: cell id/payload v1, leases, rings, budgets, retries, CLI |
| [KTX2.md](KTX2.md) | KTX2 parser: RGBA8/BC7/BC5/BC3/BC4/BC6H, limits, feature gating, upload, cook-time BC7 encoder |
| [GLTF-IMPORT.md](GLTF-IMPORT.md) | Deterministic glTF/GLB import v1: schema, ordering, limits, CLI, meshopt LODs, KTX2 pass-through and `--ktx2` BC7 cooking |
| [MODEL-SCENE-RUNTIME.md](MODEL-SCENE-RUNTIME.md) | Imported glTF/GLB scene runtime: `--model-scene` (JSON, OCPK, raw glTF/GLB), dynamic `--model` assets and `RenderSnapshot.modelInstances`, TRS hierarchy, GPU skinning/clips, `--model-clip`, `--attach`, alpha modes/material overrides, mouse picking/selection panel, limits |
| [ANIMATION.md](ANIMATION.md) | Skeleton/clip conventions, FSM, units и JSON format |
| [content/README.md](../content/README.md) | Каталоги контента, загрузка и валидация |

### Физика и гонки

| Документ | Содержание |
|---|---|
| [PHYSICS-JOLT.md](PHYSICS-JOLT.md) | Jolt backend: API, native library, determinism, lifecycle |
| [DESTRUCTION.md](DESTRUCTION.md) | `:destruction-core` и `:destruction-jolt`: повреждения, detach, deformation proxy, fixed constraints |
| [DESTRUCTION-DEMO.md](DESTRUCTION-DEMO.md) | `play-destruction.bat`, автоматический impact-скрипт, entity mapping, smoke и ограничения |
| [RACE-PHYSICS.md](RACE-PHYSICS.md) | Машина, трасса, wheel controller и fixed-step race simulation |
| [RACE-RULES.md](RACE-RULES.md) | Countdown, laps, best lap, standings, waypoint AI |
| [RUNNING-RACE.md](RUNNING-RACE.md) | `play-race.bat`, `play-skinned.bat`, `play-forza.bat`, smoke и ограничения |
| [FORZA-TELEMETRY.md](FORZA-TELEMETRY.md) | Forza Data Out, recorder, estimator и preset mapper |
| [RPG.md](RPG.md) | `play-rpg.bat`, оригинальный RPG-срез, `SET_RPG_INPUT`/`rpgHud`, управление и проверки |
| [IRON-YARD.md](IRON-YARD.md) | `play-iron-yard.bat`, демолишн-дерби Derby Six, `SET_IRON_YARD_INPUT`/`ironYardHud`/`ironYardScene`, 3D-сцена IYS1 и управление |

### Сеть

| Документ | Содержание |
|---|---|
| [NETWORK-MODE.md](NETWORK-MODE.md) | TCP framing, host/client, reconnect grace, heartbeat/auto-reconnect, rate limit, deterministic world, demo и ограничения |
| [NET-TLS.md](NET-TLS.md) | Optional JDK TLS, keystore/cert setup, shared-secret auth, trust model, demo flags и ограничения |
| [NET-DISCOVERY.md](NET-DISCOVERY.md) | UDP-объявления LAN-комнат, версионированный датаграм, beacon/listener, CLI и ограничения |
| [NET-PREDICTION.md](NET-PREDICTION.md) | Client-side prediction/reconciliation, state export/restore, replay, error metrics и headless demo |
| [NET-RENDER.md](NET-RENDER.md) | `WorldSnapshot` → `RenderSnapshot`, render TCP, solo-режим и native input |

### Рендер

| Документ | Содержание |
|---|---|
| [RUNNING-NATIVE.md](RUNNING-NATIVE.md) | `play-native.bat`, native wgpu client, backend/port/smoke (native distribution: dist.ps1) |
| [DEBUG-UI.md](DEBUG-UI.md) | Opt-in native egui inspector: panels, F1, hot reload, event routing |
| [UI-DOCUMENT.md](UI-DOCUMENT.md) | Versioned `oncraft.ui-document` v2: anchored windows, nested panels, labels, lists, buttons, tooltips, clickable image placeholders, data bindings, actions, palette themes, native runtime and limits |
| [UI-STYLE.md](UI-STYLE.md) | Как сделан UI: палитра B8 и Compose, шрифты, срез углов, состояния hover/нажатия, клавиатура, звук, семантические id для автоматизации |
| [UI-CONTROL.md](UI-CONTROL.md) | Локальный loopback-контур управления Rust thin client: `--ui-control`, line-JSON v1 (`auth`/`list`/`overlay`/`state`/`invoke`), модель угроз, лимиты и границы (только действия UI-документа, без игровых команд) |
| [AGENT-AGENCY.md](AGENT-AGENCY.md) | Контракт трёх агентских плоскостей: spectator (read-only снапшоты), UI-автоматизация thin client, director-эффекты по capability-токену; роли/права, allowlist, бюджеты, аудит, античит-ревью и чек-лист приёмки |
| [PLAN-UI-AGENCY.md](PLAN-UI-AGENCY.md) | План фронта «агентское управление UI, наблюдение, director-эффекты»: этапы A0–A8, инварианты, проверки, блокеры и порядок работ |
| [render-acceptance.md](render-acceptance.md) | Render quality gates, ручной запуск и benchmark-результаты |
| [RENDER-HIGH-END-PLAN.md](RENDER-HIGH-END-PLAN.md) | PBR, CSM, HDR/post, terrain, vegetation, water, streaming, acceptance |
| [RENDER-POST.md](RENDER-POST.md) | SSAO, bloom, HDR-проходы и ограничения post-цепочки |
| [RENDER-HIZ-OCCLUSION.md](RENDER-HIZ-OCCLUSION.md) | Opt-in Hi-Z occlusion culling for vegetation and PBR, camera reprojection, fallback, probes |
| [RENDER-AUDIT-2026-12-10.md](RENDER-AUDIT-2026-12-10.md) | Clippy-долг Rust-рендерера и аудит горячего пути: находки, safe wins, deferred |
| [RENDER-PARTICLES.md](RENDER-PARTICLES.md) | Opt-in GPU-частицы, blending, depth fade |
| [RENDER-TERRAIN.md](RENDER-TERRAIN.md) | Terrain chunks, LOD, camera-relative метры, кэш |
| [RENDER-MOTION.md](RENDER-MOTION.md) | Depth prepass, PBR/skinned motion vectors, TAA-конвенции |
| [RENDER-TAA.md](RENDER-TAA.md) | Camera-only TAA, history, neighborhood clamp, reset rules |
| [PBR-BASELINE.md](PBR-BASELINE.md) | PBR baseline и сравнение |
| [WORLD-UNITS.md](WORLD-UNITS.md) | Метры, f64-мир, camera-relative f32 и floating origin |
| [SCENE_PREVIEW.md](SCENE_PREVIEW.md) | Headless scene preview CLI и persistent session protocol |
| [render-backends.md](render-backends.md) | Backend choices и ограничения |
| [render-backend-contract.md](render-backend-contract.md) | Контракт render backend |
| [render-earth-import.md](render-earth-import.md) | Импорт Земли, GLB и ассеты |
| [render-layered-sky.md](render-layered-sky.md) | Слои неба и атмосферы |

### Инструменты и эксплуатация

| Документ | Содержание |
|---|---|
| [CLI.md](CLI.md) | Почему игровой CLI удалён и какие entry points существуют |
| [GODOT-MIGRATION-TOOL.md](GODOT-MIGRATION-TOOL.md) | One-command Godot 3.x/4.x `project.godot` → `oncraft.input-map` plus bounded `.tscn` scene inventory, deterministic report, space RPG action suggestions |
| [PERFORMANCE.md](PERFORMANCE.md) | Методика измерений и оптимизации |
| [ASSET-LICENSES.md](ASSET-LICENSES.md) | Происхождение и лицензии ресурсов |
| [THIRD-PARTY.md](THIRD-PARTY.md) | Инвентарь сторонних Rust/Gradle-зависимостей: версии, лицензии, совместимость |
| [LICENSING.md](LICENSING.md) | Лицензионная политика, allowed-list, порядок добавления зависимостей |
| [AUDIO-CODECS.md](AUDIO-CODECS.md) | PCM decoder SPI, default WAV/OGG/MP3/FLAC, native JNI codecs и optional LGPL module |
| [PROJECT_DOCS.md](../PROJECT_DOCS.md) | Компактная карта документации |

## Миграция с Godot

Практические документы для переноса существующей Godot 4.x игры (3D space RPG в духе
Space Rangers 2) на OnCraft: что совпадает, что требует переписывания и чего нет.

| Документ | Содержание |
|---|---|
| [GODOT-MIGRATION.md](GODOT-MIGRATION.md) | Матрица совместимости, таблица маппинга (сцены/сигналы/GDScript/InputMap/ресурсы/анимация/физика/UI/save), пошаговый план на день, 2D/3D-ограничения и подводные камни детерминизма |
| [GODOT-COMPATIBILITY.md](GODOT-COMPATIBILITY.md) | Детальный список пробелов по фичам Godot (Sprite2D, TileMap, Control UI, GDScript, ShaderMaterial, AnimationTree, NavigationAgent, Particles, export templates) с обходными путями и статусом |
| [AI-GODOT-MIGRATION-PROMPTS.md](AI-GODOT-MIGRATION-PROMPTS.md) | Готовые промпты для Claude/Codex/Kimi: общий контекст репозитория, задачи (инвентаризация, input map, ассеты, gameplay loop, render/camera, save, приёмка), формат отчёта |
| [GODOT-PORT-DAY-CHECKLIST.md](GODOT-PORT-DAY-CHECKLIST.md) | Короткий русский чеклист на первый день: input, ассеты, `play-model`, вертикальный срез и ограничения |

## Планирование и дорожные карты

Эти документы задают направление, но не заменяют проверку текущего кода.

| Документ | Роль |
|---|---|
| [ENGINE-PROGRAM.md](ENGINE-PROGRAM.md) | Программа движка: workstreams и бюджеты |
| [ENGINE-REFERENCE-BEVY-GODOT.md](ENGINE-REFERENCE-BEVY-GODOT.md) | Референс Bevy/Godot → Kotlin + Rust |
| [RELEASE-SCOPE.md](RELEASE-SCOPE.md) | Объём 1.0 и Playable Slice |
| [ROADMAP.md](ROADMAP.md) | Общие приоритеты и датированные аудиты |
| [TD-REGISTRY.md](TD-REGISTRY.md) | Реестр технических задач |
| [TD-BACKLOG-IMPORT-ROBUSTNESS.md](TD-BACKLOG-IMPORT-ROBUSTNESS.md) | Бэклог: валидация вершин при импорте glTF/GLB, публикация лимитов импортёра, blend материалов дороги, нагрузочный тест большой статической сцены |
| [WORK-BREAKDOWN.md](WORK-BREAKDOWN.md) | Фазы квестовой работы |
| [COMBAT-ROADMAP.md](COMBAT-ROADMAP.md) | Боевая модель и следующие шаги |
| [INVENTORY-ROADMAP.md](INVENTORY-ROADMAP.md) | Слоты, модули и лоадаут |
| [ACTIVITY-ROADMAP.md](ACTIVITY-ROADMAP.md) | Activity и narrative-инструменты |
| [LIVING-WORLD-ROADMAP.md](LIVING-WORLD-ROADMAP.md) | LOD, агрегатная симуляция и события мира |
| [3D-ROADMAP.md](3D-ROADMAP.md) | Визуальные эффекты и развитие рендера |
| [PROCEDURAL-SCENES.md](PROCEDURAL-SCENES.md) | Контракт процедурных планет/интерьеров/NPC |
| [PROCEDURAL-SCENES-ROADMAP.md](PROCEDURAL-SCENES-ROADMAP.md) | Дорожная карта процедурных сцен |
| [AI-QA-RESEARCH.md](AI-QA-RESEARCH.md) | Исследование автоматического QA |
| [WORLD-BIBLE.md](WORLD-BIBLE.md) | Канон мира, расы, тон и ограничения |
| [LESSONS.md](LESSONS.md) | Уроки прежних дефектов |
| [HISTORY.md](HISTORY.md) | История проекта, не текущий план |

## Исследования и датированные материалы

Эти документы описывают состояние или решение на конкретную дату. Ссылки на удалённые QM/Mission/CLI, старые счётчики и прежние API внутри них — история, а не руководство к текущему коду.

- [QUEST-PRIMITIVES-ANALYSIS.md](QUEST-PRIMITIVES-ANALYSIS.md) — анализ квестовых примитивов.
- [GITHUB-RESEARCH-UI-INPUT.md](GITHUB-RESEARCH-UI-INPUT.md) — исследование open-source игр и движков: UI и управление, 19 проектов. Sci-fi (Limit Theory Redux, Endless Sky, Destination Sol, Monohud, Elodin, Ore Infinium, Space Station 14/RobustToolbox, thetawave, leafwing-input-manager) + жанры (RTS: OpenRA, Warzone 2100; FPS: Daemon; гонки: SuperTuxKart; top-down: Hypersomnia; city builder: Egregoria; авиасим: FlightGear; space sim движок: ETEngine; движок: Bevy input; dxx-rebirth — исключён). Лицензии и применимость к OnCraft.
- [GITHUB-RESEARCH-GAME-UI.md](GITHUB-RESEARCH-GAME-UI.md) — UI-стек открытых игр разных жанров и библиотек: космос/4X, RTS, city builder, RPG/MMO, roguelike, FPS, гонки, авиасим, песочницы, visual novel/rhythm/JRPG. 30+ игр и 25+ UI-библиотек, звёзды/лицензии на 2026-12-14; top-5 permissive-референсов (RobustToolbox/SS14, Godot Theme, libGDX scene2d, osu!framework, RmlUi) и план для `ui-document` v3.
- [TD-238-input-actions-research-plan.md](TD-238-input-actions-research-plan.md) — план развития `:input-actions` и `ui-document` (T1–T8) по итогам GITHUB-RESEARCH-UI-INPUT; сверено с текущим кодом.
- [TD-236-monaco-ai-world-editor-research.md](TD-236-monaco-ai-world-editor-research.md) — Monaco, безопасный editor API и AI World Builder.
- [TD-235-npc-comm.md](TD-235-npc-comm.md) — дизайн NPC-связи.
- [TD-200-chat-message-format.md](TD-200-chat-message-format.md) — формат игрового лога.
- [REPORT-2026-10-19-chat.md](REPORT-2026-10-19-chat.md) — отчёт серии изменений чата.
- [AUDIT-2026-12-10-FOUNDATIONS.md](AUDIT-2026-12-10-FOUNDATIONS.md) — аудит и оптимизация gameplay-фундаментов (streaming, ECS, pathfinding, procgen, behavior/steering, turn/card/input/destruction).
- [RENDER-AUDIT-2026-12-10.md](RENDER-AUDIT-2026-12-10.md) — clippy-cleanup и аудит горячего пути Rust/wgpu-рендерера.
- [TD-20-design.md](TD-20-design.md), [TD-20.1-design.md](TD-20.1-design.md) — ранние боевые дизайны.
- [TD-21-activities-design.md](TD-21-activities-design.md) — ранняя Activity-модель.
- [TD-50-blueprint-composition.md](TD-50-blueprint-composition.md) — композиция blueprint-контента.
- [TD-6-design.md](TD-6-design.md) — исторический рефакторинг bootstrap.
- [TD-15-design.md](TD-15-design.md) — разделение tick/FPS.
- [TD-18-design.md](TD-18-design.md) — валидация контента.
- [TD-audio-design.md](TD-audio-design.md) — звуковой дизайн.

### ADR, specs и plans

- [adr/001-custom-physics.md](adr/001-custom-physics.md) — решение по собственной физике.
- [adr/002-render-bridge-and-llm.md](adr/002-render-bridge-and-llm.md) — решение о render bridge.
- `docs/superpowers/specs/` — датированные спецификации.
- `docs/superpowers/plans/` — датированные планы выполнения.

## Основные понятия текущего кода

- **Slices bootstrap:** Core → Content → Registry → Domain → Player → Session → Root.
- **FlightSession:** граница UI и системной сессии.
- **Activity:** единственная актуальная система заданий; legacy Quest/Mission удалены.
- **Render bridge:** versioned DTO, headless GameLoop, loopback TCP; native wgpu и LWJGL — альтернативные клиенты.
- **Network mode:** loopback host-authoritative demo, не production multiplayer.
- **Net prediction:** deterministic client-side prediction/replay поверх `NetworkWorld`; не меняет протокол и render contract.
- **GameSave v1:** секционный save с проверкой версии; replay-autosave — отдельный формат.
- **ECS:** deterministic entities/components; `ecs-save` — отдельный snapshot-контракт.
- **Runtime modes:** scoped per-mode ECS/events и render gate; `ModeHost` не меняет глобальный `EventBus`.
- **Data-driven content:** JSON в `content/`, typed registries и validators.
- **Детерминизм:** seeded RNG, стабильный порядок обработки и тики вместо wall clock.
- **UI-тесты:** JVM и headless Compose-тесты находятся в `ui-desktop/src/test`.

## Для контрибьюторов

1. Прочитать [AGENTS.md](../AGENTS.md) и найти модуль в [MODULES.md](MODULES.md).
2. Сверить датированный дизайн с текущим кодом и тестами.
3. Запустить узкие проверки затронутых модулей, затем необходимые интеграционные.
4. Не записывать количество тестов или успешность полного build без фактического свежего запуска.
