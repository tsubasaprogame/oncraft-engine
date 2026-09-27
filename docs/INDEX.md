# OnCraft Documentation

## Index

| Document | Description |
|----------|-------------|
| [README.md](../README.md) | Overview, quick start, features |
| [ARCHITECTURE.md](../ARCHITECTURE.md) | Architecture, data flows, patterns |
| [MODULES.md](MODULES.md) | Detailed module descriptions |
| [QUESTS.md](QUESTS.md) | Creating quests (.qm format) |
| [GALAXY.md](GALAXY.md) | Creating galaxies |
| [CLI.md](CLI.md) | CLI commands reference |
| [SAVE_FORMAT.md](SAVE_FORMAT.md) | Save format and migrations |
| [TD-20-design.md](TD-20-design.md) | Combat design (model, planning, resolution) |
| [TD-20.1-design.md](TD-20.1-design.md) | Combat MVP: fire resolution, weapons, targeting |
| [AI_CONTEXT.md](../AI_CONTEXT.md) | AI assistant context (most current) |

## Getting Started

1. **[README.md](../README.md)** — installation, quick start, first game
2. **[ARCHITECTURE.md](../ARCHITECTURE.md)** — understand the architecture
3. **[MODULES.md](MODULES.md)** — dive into modules
4. **[QUESTS.md](QUESTS.md)** — create your first quest
5. **[GALAXY.md](GALAXY.md)** — create a galaxy
6. **[CLI.md](CLI.md)** — CLI commands reference
7. **[TD-20-design.md](TD-20-design.md)** — combat system design
8. **[SAVE_FORMAT.md](SAVE_FORMAT.md)** — save format details

## For Contributors

1. Read **[ARCHITECTURE.md](../ARCHITECTURE.md)** — understand dependencies
2. Read **[MODULES.md](MODULES.md)** — know the modules
3. Follow **coding conventions** (see ARCHITECTURE.md)
4. Write **tests** for new code
5. Run `.\gradlew.bat build` before committing

## Key Concepts

- **Modularity** — strict dependency graph, no cross-module violations
- **Immutability** — Inventory, PlayerState, Inventory are immutable
- **Events** — modules communicate via EventBus
- **Migrations** — save format evolves, migrations apply automatically
- **Templates** — data-driven entity creation
- **Jackson** — JSON serialization with @JsonProperty on all fields
- **LOD Tiers** — NEAR/MID/FAR/DORMANT for NPC simulation
- **Persistent Instances** — NPCs survive system transitions
- **Reputation** — faction (global) + personal (per-NPC) rep
- **Blueprints** — JSON templates for ships, NPCs, inventory, loot
- **Data-driven** — content in JSON (content/, quests/, galaxy/)
- **Combat** — turn-based tactical (TD-20), planning → resolution → auto-pause
- **Combat GUI** — HUD overlay, phase badge, target selection, waypoint, auto-continue
- **WeaponResolver** — per-weapon fire resolution, initiative sorting, deterministic hit
- **AssetRef** — universal asset reference in :core, fallback chain for sprites
- **Float-path** — interpolation for smooth rendering (positionAtFloat, leadPositionFloat)
