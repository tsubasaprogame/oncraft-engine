# Документация OnCraft

## С чего начать

1. [README.md](../README.md) — возможности, запуск Compose UI и внешнего рендера.
2. [ARCHITECTURE.md](../ARCHITECTURE.md) — slices, runtime, потоки, render protocol, save/replay.
3. [AGENTS.md](../AGENTS.md) — правила изменений и ключевые контракты.
4. [MODULES.md](MODULES.md) — все 71 уникальный Gradle-модуль и их зависимости.
5. [AI_CONTEXT.md](../AI_CONTEXT.md) — краткий контекст для AI-агента.

## Действующие справочники

| Документ | Содержание |
|---|---|
| [QUESTS.md](QUESTS.md) | Текущая Activity/Step/Choice/Condition/Action-схема |
| [ENGINE-PLUGINS.md](ENGINE-PLUGINS.md) | EnginePlugin v2: descriptors, typed services, plugin groups, diagnostics и детерминизм |
| [ECS-CORE.md](ECS-CORE.md) | `:ecs-core`: детерминированные сущности, компоненты, запросы, команды, системы и plugin-интеграция |
| [ECS-SAVE.md](ECS-SAVE.md) | `:ecs-save`: versioned JSON-снимки ECS-мира, typed component codecs, точное восстановление entity id/generation и детерминированный порядок |
| [BEHAVIOR-TREE.md](BEHAVIOR-TREE.md) | `:behavior-tree`: детерминированные tick-based behavior trees, blackboard, running/reset/abort, диагностика и интеграция |
| [TURN-SCHEDULER.md](TURN-SCHEDULER.md) | `:turn-scheduler`: детерминированные порядок ходов, раунды, фазы, action points, тайминги эффектов и событийный лог |
| [GALAXY.md](GALAXY.md) | JSON галактики, систем, орбит, объектов и маршрутов |
| [PROCGEN.md](PROCGEN.md) | `:procgen`: SplitMix64 streams, deterministic collections/tables, weighted rolls и dungeon generator |
| [CARD-CORE.md](CARD-CORE.md) | `:card-core`: typed card/deck/zone primitives, seeded shuffle/draw/reshuffle, events и viewer-safe snapshots |
| [SAVE_FORMAT.md](SAVE_FORMAT.md) | GameSave v1, секции, version checks, replay-autosave |
| [AI-CORE.md](AI-CORE.md) | `:ai-core`: provider-neutral AI runtime, tools, orchestration, offline fallback и adapter roadmap |
| [PATHFINDING.md](PATHFINDING.md) | `:pathfinding`: детерминированный A*/Dijkstra для сеток, hex, взвешенных графов и flow fields |
| [STEERING.md](STEERING.md) | `:steering`: детерминированные локальные силы (seek/arrive/pursue/wander, separation/alignment/cohesion, obstacle avoidance, path following), блендинг и fixed-step интеграция |
| [INPUT-ACTIONS.md](INPUT-ACTIONS.md) | `:input-actions`: device-agnostic controls, action map, contexts/priority, dead zones, buffering, chords и tick-driven state |
| [PHYSICS-JOLT.md](PHYSICS-JOLT.md) | Opt-in 3D-бэкенд Jolt: API, загрузка нативной библиотеки, детерминизм, жизненный цикл и ограничения |
| [ASSET-PACK.md](ASSET-PACK.md) | Детерминированный cooked-пак OCPK v1: раскладка, Kotlin writer/reader, Rust reader/registry, handles, streaming, fixtures |
| [CLI.md](CLI.md) | Почему CLI удалён и какие entry points существуют |
| [content/README.md](../content/README.md) | Каталоги контента, загрузка и валидация |
| [render-acceptance.md](render-acceptance.md) | Render quality gates, ручной запуск и датированные benchmark-результаты |
| [PROJECT_DOCS.md](../PROJECT_DOCS.md) | Компактная карта документации |

## Планирование и предметные дорожные карты

Эти документы задают направление, но не заменяют проверку текущего кода.

| Документ | Роль |
|---|---|
| [ENGINE-PROGRAM.md](ENGINE-PROGRAM.md) | Программа движка: Crysis/FlatOut 2/Morrowind/Space Rangers/Battlefield, workstreams и бюджеты |
| [RENDER-HIGH-END-PLAN.md](RENDER-HIGH-END-PLAN.md) | PBR, CSM, HDR/post, terrain, растительность, вода, стриминг и приёмочные сцены |
| [RENDER-POST.md](RENDER-POST.md) | SSAO, bloom, порядок HDR-проходов и ограничения post-цепочки |
| [RENDER-PARTICLES.md](RENDER-PARTICLES.md) | Opt-in GPU-частицы: данные, блендинг, depth-fade и порядок в графе |
| [RENDER-TERRAIN.md](RENDER-TERRAIN.md) | GPU terrain, чанки, LOD, camera-relative метры и кэш |
| [WORLD-UNITS.md](WORLD-UNITS.md) | Метры, f64-мир, camera-relative f32 и floating origin |
| [ENGINE-REFERENCE-BEVY-GODOT.md](ENGINE-REFERENCE-BEVY-GODOT.md) | Референс уровня движка: Bevy/Godot → Kotlin + Rust, границы и дорожная карта |
| [RELEASE-SCOPE.md](RELEASE-SCOPE.md) | Объём 1.0 и Playable Slice |
| [ROADMAP.md](ROADMAP.md) | Общие приоритеты; датированные аудиты сохранены внутри |
| [TD-REGISTRY.md](TD-REGISTRY.md) | Реестр технических задач и их статусов |
| [WORK-BREAKDOWN.md](WORK-BREAKDOWN.md) | Фазы квестовой работы |
| [COMBAT-ROADMAP.md](COMBAT-ROADMAP.md) | Боевая модель и дальнейшие шаги |
| [INVENTORY-ROADMAP.md](INVENTORY-ROADMAP.md) | Слоты, модули и лоадаут |
| [ACTIVITY-ROADMAP.md](ACTIVITY-ROADMAP.md) | Развитие Activity и narrative-инструментов |
| [LIVING-WORLD-ROADMAP.md](LIVING-WORLD-ROADMAP.md) | LOD, агрегатная симуляция и события мира |
| [3D-ROADMAP.md](3D-ROADMAP.md) | Визуальные эффекты и развитие рендера |
| [PROCEDURAL-SCENES.md](PROCEDURAL-SCENES.md) | Контракт взаимозаменяемых планет, интерьеров, NPC и seed-композиций |
| [PROCEDURAL-SCENES-ROADMAP.md](PROCEDURAL-SCENES-ROADMAP.md) | Дорожная карта процедурных сцен; первый вертикальный срез — Земля |
| [PERFORMANCE.md](PERFORMANCE.md) | Методика измерений и оптимизации |
| [AI-QA-RESEARCH.md](AI-QA-RESEARCH.md) | Исследование автоматического QA |
| [WORLD-BIBLE.md](WORLD-BIBLE.md) | Канон мира, расы, тон и ограничения сценариев |
| [LESSONS.md](LESSONS.md) | Уроки прежних дефектов |
| [HISTORY.md](HISTORY.md) | История проекта, не текущий план |

## Исследования и датированные материалы

Следующие документы описывают состояние или решение на конкретную дату. Ссылки на удалённые QM/Mission/CLI, старые счётчики и прежние API внутри них — часть истории, а не руководство к текущему коду.

- [QUEST-PRIMITIVES-ANALYSIS.md](QUEST-PRIMITIVES-ANALYSIS.md) — анализ квестовых примитивов.
- [TD-236-monaco-ai-world-editor-research.md](TD-236-monaco-ai-world-editor-research.md) — исследование Monaco, безопасного editor API и AI World Builder.
- [TD-235-npc-comm.md](TD-235-npc-comm.md) — дизайн NPC-связи.
- [TD-200-chat-message-format.md](TD-200-chat-message-format.md) — формат игрового лога.
- [REPORT-2026-10-19-chat.md](REPORT-2026-10-19-chat.md) — отчёт серии изменений чата.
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
- **Render bridge:** версионированные DTO, headless GameLoop, loopback TCP и отдельный LWJGL-клиент.
- **GameSave v1:** секционный save с проверкой версии; replay-autosave является отдельным форматом.
- **Data-driven content:** JSON в `content/`, typed registries и validators.
- **Детерминизм:** seeded RNG, стабильный порядок обработки и игровые тики вместо wall clock.
- **UI-тесты:** JVM и headless Compose-тесты находятся в `ui-desktop/src/test`.

## Для контрибьюторов

1. Прочитать [AGENTS.md](../AGENTS.md) и найти модуль в [MODULES.md](MODULES.md).
2. Сверить датированный дизайн с текущим кодом и тестами.
3. Запустить узкие проверки затронутых модулей, затем необходимые интеграционные.
4. Не записывать количество тестов или успешность полного build без фактического свежего запуска.
