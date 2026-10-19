# OnCraft Documentation

## Index

| Document | Description |
|----------|-------------|
| [README.md](../README.md) | Overview, quick start, features |
| [ARCHITECTURE.md](../ARCHITECTURE.md) | Architecture, data flows, patterns |
| [MODULES.md](MODULES.md) | Detailed module descriptions (incl. slices) |
| [AGENTS.md](../AGENTS.md) | Agent guide — slices architecture, Key APIs, Rules |
| [QUESTS.md](QUESTS.md) | Activity system (JSON format, d20, social, burnout) |
| [GALAXY.md](GALAXY.md) | Creating galaxies |
| [CLI.md](CLI.md) | CLI commands reference (LEGACY) |
| [SAVE_FORMAT.md](SAVE_FORMAT.md) | Save format and migrations |
| [ROADMAP.md](ROADMAP.md) | Project roadmap (v14.0) |
| [TD-REGISTRY.md](TD-REGISTRY.md) | **Реестр всех TD** — фактический статус каждого, проверенный по коду |
| [COMBAT-MAP.md](COMBAT-MAP.md) | **Аудит боевого кода** — что где лежит, что не реализовано |
| [INVENTORY-ROADMAP.md](INVENTORY-ROADMAP.md) | **Слоты → WC3-герой** — шаги, разрывы, оценки (читать до боя) |
| [TD-200-chat-message-format.md](TD-200-chat-message-format.md) | **Живой лог квеста** — `ChatMessage`, кто что пишет, направления пузырей |
| [REPORT-2026-10-19-chat.md](REPORT-2026-10-19-chat.md) | Отчёт серии TD-200..TD-210 (что сделано, что осталось) |
| [TD-20-design.md](TD-20-design.md) | Combat design (model, planning, resolution) |
| [TD-20.1-design.md](TD-20.1-design.md) | Combat MVP: fire resolution, weapons, targeting |
| [TD-21-activities-design.md](TD-21-activities-design.md) | Unified Activity model (MVP v8.0) |
| [TD-22-content-cleanup.md](TD-22-content-cleanup.md) | Content cleanup tasks |
| [TD-50-blueprint-composition.md](TD-50-blueprint-composition.md) | Blueprint composition (celestial + systems) |
| [TD-6-design.md](TD-6-design.md) | QuestCli refactor + slices bootstrap |
| [TD-6c-design.md](TD-6c-design.md) | Slices architecture design (TD-6c) |
| [TD-15-design.md](TD-15-design.md) | Tick/FPS separation |
| [TD-18-design.md](TD-18-design.md) | Content validation (referential integrity) |
| [TD-audio-design.md](TD-audio-design.md) | Sound design |
| [AI_CONTEXT.md](../AI_CONTEXT.md) | AI assistant context (most current, v14.0) |

## Getting Started

1. **[README.md](../README.md)** — installation, quick start, first game
2. **[AGENTS.md](../AGENTS.md)** — slices architecture, Key APIs, Rules
3. **[MODULES.md](MODULES.md)** — dive into modules (incl. slices)
4. **[QUESTS.md](QUESTS.md)** — create your first activity
5. **[GALAXY.md](GALAXY.md)** — create a galaxy
6. **[ROADMAP.md](ROADMAP.md)** — project roadmap
7. **[TD-REGISTRY.md](TD-REGISTRY.md)** — фактический статус всех TD (что закрыто, что нет)
8. **[COMBAT-MAP.md](COMBAT-MAP.md)** — что реально есть в боевом коде (читать ПЕРЕД TD-20)
9. **[INVENTORY-ROADMAP.md](INVENTORY-ROADMAP.md)** — слоты/модули → WC3-герой (идёт РАНЬШЕ боя)
10. **[TD-20-design.md](TD-20-design.md)** — combat system design
11. **[SAVE_FORMAT.md](SAVE_FORMAT.md)** — save format details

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
