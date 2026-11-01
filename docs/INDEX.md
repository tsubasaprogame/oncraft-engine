# OnCraft Documentation

## Index

| Document | Description |
|----------|-------------|
| [README.md](../README.md) | Overview, quick start, features |
| [ARCHITECTURE.md](../ARCHITECTURE.md) | Architecture, data flows, patterns |
| [MODULES.md](MODULES.md) | Detailed module descriptions (incl. slices) |
| [AGENTS.md](../AGENTS.md) | Agent guide — slices architecture, Key APIs, Rules |
| [QUESTS.md](QUESTS.md) | Activity system (JSON format, d20, social, burnout) |
| [WORLD-BIBLE.md](WORLD-BIBLE.md) | **Канон мира** — шесть рас (регланы, кси, морн, тихие, люди, кованые), тон, имена, ограничения, угроза «Тень». Источник правды для сценаристов и LLM |
| [GALAXY.md](GALAXY.md) | Creating galaxies |
| [CLI.md](CLI.md) | CLI commands reference (LEGACY) |
| [SAVE_FORMAT.md](SAVE_FORMAT.md) | Save format and migrations |
| [RELEASE-SCOPE.md](RELEASE-SCOPE.md) | **ЧТО ЧИТАТЬ ПЕРВЫМ** — что значит «игра готова», контентный минимум, что вне 1.0, Playable Slice |
| [ROADMAP.md](ROADMAP.md) | **План: что делать сейчас и дальше** (v17.0) — только актуальное |
| [HISTORY.md](HISTORY.md) | **История проекта** — что сделано по датам. Не план |
| [LESSONS.md](LESSONS.md) | **Уроки и ловушки** — что уже ломалось и как не повторить |
| [WORK-BREAKDOWN.md](WORK-BREAKDOWN.md) | **Фазы квестов 0–7** с деталями и зависимостями |
| [TD-235-npc-comm.md](TD-235-npc-comm.md) | **Эфир и оклик** — NPC говорят в космосе (MVP 1–1.5 нед) |
| [TD-REGISTRY.md](TD-REGISTRY.md) | **Реестр всех TD** — фактический статус каждого, проверенный по коду |
| [COMBAT-ROADMAP.md](COMBAT-ROADMAP.md) | **Аудит боевого кода** — что где лежит, что не реализовано |
| [INVENTORY-ROADMAP.md](INVENTORY-ROADMAP.md) | **Слоты → WC3-герой** — шаги, разрывы, оценки (подчинён бою и активности) |
| [ACTIVITY-ROADMAP.md](ACTIVITY-ROADMAP.md) | **Источник правды по активности/квестам** — фазы 0–7, panel registry, imageId, linked-write |
| [QUEST-PRIMITIVES-ANALYSIS.md](QUEST-PRIMITIVES-ANALYSIS.md) | **34 квеста КР2 — что из них текстовые** и каких 5 примитивов не хватает (~6 дней до 11 из 11) |
| [LIVING-WORLD-ROADMAP.md](LIVING-WORLD-ROADMAP.md) | **Живой мир** — LOD, агрегат, войны, gossip; подчинён боя/инвентарю/активности |
| [PERFORMANCE.md](PERFORMANCE.md) | **Всё о производительности** — как мерить (операции, не время), актуальные цифры, что сделано и что отклонено |
| [AI-QA-RESEARCH.md](AI-QA-RESEARCH.md) | **AI-тестирование** — headless-боты, фильтр сенсоров AI, Vision-агент (отложен) |
| [TD-200-chat-message-format.md](TD-200-chat-message-format.md) | **Живой лог квеста** — `ChatMessage`, кто что пишет, направления пузырей |
| [REPORT-2026-10-19-chat.md](REPORT-2026-10-19-chat.md) | Отчёт серии TD-200..TD-210 (что сделано, что осталось) |
| [TD-20-design.md](TD-20-design.md) | Combat design (model, planning, resolution) |
| [TD-20.1-design.md](TD-20.1-design.md) | Combat MVP: fire resolution, weapons, targeting |
| [TD-21-activities-design.md](TD-21-activities-design.md) | Unified Activity model (MVP v8.0) |
| [TD-50-blueprint-composition.md](TD-50-blueprint-composition.md) | Blueprint composition (celestial + systems) |
| [TD-6-design.md](TD-6-design.md) | QuestCli refactor + slices bootstrap (TD-6b/6c закрыты) |
| [TD-15-design.md](TD-15-design.md) | Tick/FPS separation |
| [TD-18-design.md](TD-18-design.md) | Content validation (referential integrity) |
| [TD-audio-design.md](TD-audio-design.md) | Sound design |
| [AI_CONTEXT.md](../AI_CONTEXT.md) | Архитектура, API, правила. **Статусы TD здесь НЕ ведутся** — см. TD-REGISTRY.md |
| [3D-ROADMAP.md](3D-ROADMAP.md) | **Единственный источник правды по визуалу 3D** — `Wire3D`, голограммы, §5.12 (физика, разрушаемость, мост) |
| [render-acceptance.md](render-acceptance.md) | **Приёмка отделения ядра от рендера** — автоматические проверки, TC-PERF-001/002, покрытие |
| [adr/001-custom-physics.md](adr/001-custom-physics.md) | ADR: своя физика столкновений и порядок интеграции с `FlightEngine` |
| [adr/002-render-bridge-and-llm.md](adr/002-render-bridge-and-llm.md) | ADR: `:render-api` / `:render-bridge` / `:render-lwjgl`, loopback TCP, канал LLM |
| [superpowers/specs/2026-10-30-core-render-separation-design.md](superpowers/specs/2026-10-30-core-render-separation-design.md) | Спецификация отделения ядра от визуального клиента |
| [superpowers/specs/2026-10-31-openal-audio-backend-design.md](superpowers/specs/2026-10-31-openal-audio-backend-design.md) | Модульный OpenAL backend: потоки, плейлисты, форматы, позиционный звук и приёмка |
| [superpowers/plans/2026-10-31-openal-audio-backend.md](superpowers/plans/2026-10-31-openal-audio-backend.md) | План реализации и проверки `:audio-engine` / `:audio-openal` |

## Роли роадмапов (без конфликтов)

| Документ | Роль |
|---|---|
| [RELEASE-SCOPE.md](RELEASE-SCOPE.md) | **объём и цель 1.0** — что входит, что нет, Playable Slice |
| [COMBAT-ROADMAP.md](COMBAT-ROADMAP.md) | **источник правды по бою** (порядок 20.x, фазовая машина) |
| [ACTIVITY-ROADMAP.md](ACTIVITY-ROADMAP.md) | **источник правды по активности** (фазы 0–7) |
| [ROADMAP.md](ROADMAP.md) | **общий план/статус проекта** (порядок блоков A/B/C) |
| [INVENTORY-ROADMAP.md](INVENTORY-ROADMAP.md) | слоты/статы — **подчинён бою и активности** |
| [LIVING-WORLD-ROADMAP.md](LIVING-WORLD-ROADMAP.md) | мир — **подчинён всем трём**, ничего не назначает первым |

## Getting Started

0. **[RELEASE-SCOPE.md](RELEASE-SCOPE.md)** — что значит «игра готова» и что вне 1.0. **Начинать здесь.**
1. **[README.md](../README.md)** — installation, quick start, first game
2. **[AGENTS.md](../AGENTS.md)** — slices architecture, Key APIs, Rules
3. **[MODULES.md](MODULES.md)** — dive into modules (incl. slices)
4. **[QUESTS.md](QUESTS.md)** — create your first activity
5. **[WORLD-BIBLE.md](WORLD-BIBLE.md)** — канон мира: шесть рас, тон, имена, ограничения
6. **[GALAXY.md](GALAXY.md)** — create a galaxy
7. **[ROADMAP.md](ROADMAP.md)** — project roadmap (статус, порядок блоков)
8. **[TD-REGISTRY.md](TD-REGISTRY.md)** — фактический статус всех TD (что закрыто, что нет)
9. **[COMBAT-ROADMAP.md](COMBAT-ROADMAP.md)** — что реально есть в боевом коде (читать ПЕРЕД TD-20)
10. **[INVENTORY-ROADMAP.md](INVENTORY-ROADMAP.md)** — слоты/модули → WC3-герой (идёт РАНЬШЕ боя)
11. **[ACTIVITY-ROADMAP.md](ACTIVITY-ROADMAP.md)** — фазы активности/квестов 0–7
12. **[LIVING-WORLD-ROADMAP.md](LIVING-WORLD-ROADMAP.md)** — живой мир (подчинён остальным)
13. **[TD-20-design.md](TD-20-design.md)** — combat system design
14. **[SAVE_FORMAT.md](SAVE_FORMAT.md)** — save format details

## For Contributors

1. Read **[AGENTS.md](../AGENTS.md)** — understand slices architecture
2. Read **[MODULES.md](MODULES.md)** — know the modules
3. Follow **coding conventions** (see AGENTS.md)
4. Write **tests** for new code
5. Run `.\gradlew.bat build` before committing

## Key Concepts

- **Modularity** — strict dependency graph, no cross-module violations
- **Slices (TD-6c)** — modular bootstrap: 7 slice-modules + :session-api
- **Immutability** — Inventory, PlayerState, Inventory are immutable
- **Events** — modules communicate via EventBus (~100 event types)
- **Migrations** — save format evolves, migrations apply automatically
- **Templates** — data-driven entity creation
- **Jackson** — @JsonProperty on all fields, @JsonCreator recommended
- **LOD Tiers** — NEAR/MID/FAR/DORMANT for NPC simulation
- **Persistent Instances** — NPCs survive system transitions
- **Reputation** — faction (global) + personal (per-NPC) rep
- **Blueprints** — JSON templates for ships, NPCs, inventory, loot
- **Activities (v14.0)** — unified quest system: 5 days, 31 steps, 7 endings, d20, social, burnout
- **Stats (TD-117)** — d20 rolls, crits (19-20), fails (1-2), thresholds
- **Social (TD-116)** — help (+15), lie (+5 self, risk caught), steal (-10..+15, risk), silent, witness
- **Burnout (TD-125)** — max 200, forced finale >100, sleep stability rolls
- **Author Lines** — [author], [customer], [compiler] — 3 voices, fallback chain
- **Data-driven** — content in JSON (content/, galaxy/)
- **Combat** — turn-based tactical (TD-20), planning → resolution → auto-pause
- **Combat GUI** — HUD overlay, phase badge, target selection, waypoint, auto-continue
- **WeaponResolver** — per-weapon fire resolution, initiative sorting, deterministic hit
- **AssetRef** — universal asset reference in :core, fallback chain for sprites
- **Float-path** — interpolation for smooth rendering (positionAtFloat, leadPositionFloat)
