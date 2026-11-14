# Документация OnCraft

## С чего начать

1. [README.md](../README.md) — возможности, запуск Compose UI и внешнего рендера.
2. [ARCHITECTURE.md](../ARCHITECTURE.md) — slices, runtime, потоки, render protocol, кооп-транспорт, save/replay.
3. [AGENTS.md](../AGENTS.md) — правила изменений и ключевые контракты.
4. [MODULES.md](MODULES.md) — все 67 уникальных Gradle-модуля и их зависимости.
5. [AI_CONTEXT.md](../AI_CONTEXT.md) — краткий контекст для AI-агента.

## Действующие справочники

| Документ | Содержание |
|---|---|
| [QUESTS.md](QUESTS.md) | Текущая Activity/Step/Choice/Condition/Action-схема |
| [GALAXY.md](GALAXY.md) | JSON галактики, систем, орбит, объектов и маршрутов |
| [SAVE_FORMAT.md](SAVE_FORMAT.md) | GameSave v1, секции, version checks, replay-autosave |
| [CLI.md](CLI.md) | Почему CLI удалён и какие entry points существуют |
| [content/README.md](../content/README.md) | Каталоги контента, загрузка и валидация |
| [render-acceptance.md](render-acceptance.md) | Render quality gates, ручной запуск и датированные benchmark-результаты |
| [render-backends.md](render-backends.md) | Статус бэкендов рендера: OpenGL/DX12 эталоны, Rust+wgpu в работе, DX11 вне линии |
| [PROJECT_DOCS.md](../PROJECT_DOCS.md) | Компактная карта документации |

## Планирование и предметные дорожные карты

Эти документы задают направление, но не заменяют проверку текущего кода.

| Документ | Роль |
|---|---|
| [RELEASE-SCOPE.md](RELEASE-SCOPE.md) | Объём 1.0 и Playable Slice |
| [ROADMAP.md](ROADMAP.md) | Общие приоритеты; датированные аудиты сохранены внутри |
| [TD-REGISTRY.md](TD-REGISTRY.md) | Реестр технических задач и их статусов |
| [WORK-BREAKDOWN.md](WORK-BREAKDOWN.md) | Фазы квестовой работы |
| [COMBAT-ROADMAP.md](COMBAT-ROADMAP.md) | Боевая модель и дальнейшие шаги |
| [INVENTORY-ROADMAP.md](INVENTORY-ROADMAP.md) | Слоты, модули и лоадаут |
| [ACTIVITY-ROADMAP.md](ACTIVITY-ROADMAP.md) | Развитие Activity и narrative-инструментов |
| [LIVING-WORLD-ROADMAP.md](LIVING-WORLD-ROADMAP.md) | LOD, агрегатная симуляция и события мира |
| [3D-ROADMAP.md](3D-ROADMAP.md) | Визуальные эффекты и развитие рендера; §5.13 — три режима (космос, гонки, шутер) и общий 3D-слой |
| [RACING-PROCEDURAL-PLANETS.md](RACING-PROCEDURAL-PLANETS.md) | Гоночные архетипы планет: генерация трасс из seed, валидация проходимости |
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
