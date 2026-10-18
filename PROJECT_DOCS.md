# OnCraft Game Engine — Project Documentation

## Overview

OnCraft is a modular Kotlin-based RPG game engine with quest system (Activity/JSON), stat/social engines, dialogue engine, galaxy exploration, and multiplayer support.

**Language:** Kotlin 2.1.20  
**Build System:** Gradle 8.13  
**Architecture:** Multi-module (70 modules, +4: stat-model, stat-engine, social-model, social-engine)  
**Total Code:** 509+ files, 22,647+ lines of Kotlin  
**Tests:** 131+ test files  

**v14.0 (2026-10-18):** Фаза 2 завершена. Legacy-квесты удалены (TD-110). Статы, социалка, 7 финалов, ночной лор, EXE собран.  

---

## Module Architecture

### Core Infrastructure (6 modules)

| Module | Purpose |
|--------|---------|
| `:core` | Base utilities, Result<T> type, error handling, JSON utilities |
| `:i18n` | Internationalization (252 keys in EN/RU) |
| `:event-model` | Event types and data structures (18 event types) |
| `:event-engine` | Event bus and event publishing |
| `:tick-model` | Time scale and tick management |
| `:grid-model` | Grid navigation, distance calculations |

### Entity & Item System (6 modules)

| Module | Purpose |
|--------|---------|
| `:entity-model` | Entity hierarchy (Entity → LivingEntity → NPC/Character/Ship) |
| `:template-model` | Template registry and template-based creation |
| `:item-model` | Item instances, templates, item resolver |
| `:inventory-model` | Inventory system with slots and items |
| `:character-model` | Character instances, stats, XP, levels |
| `:ship-model` | Ship instances, hull/shield/fuel stats |

### Quest & Activity System (6 modules)

| Module | Purpose |
|--------|---------|
| `:activity-model` | Activity definitions, steps, conditions, choices, actions ✅ |
| `:activity-engine` | ActivityEngine (stateless), FinaleResolver (7 endings) ✅ |
| `:stat-model` | Stat parameters, resources, thresholds ✅ TD-117 |
| `:stat-engine` | d20 rolls, crits/fails, stat deltas ✅ TD-120 |
| `:social-model` | Social actions (help, lie, steal, witness) ✅ TD-116 |
| `:social-engine` | SocialApplier, SocialSessionOrchestrator ✅ TD-119 |

### Mission System (LEGACY — removed TD-110)

**Удалено в v14.0:** `:mission-model`, `:mission-engine`, `:ui-cli`.
Весь UI переведён на Activity-систему. `TasksScreen` переписан inline.

### Galaxy & Flight (5 modules)

| Module | Purpose |
|--------|---------|
| `:galaxy-model` | Galaxy, system, planet, facility, route data |
| `:galaxy-engine` | Galaxy navigation, travel, landing, takeoff |
| `:system-state` | System state, ship in space, flight session |
| `:flight-engine` | Flight commands, thrust, turning, autopilot |
| `:blueprint-model` | Blueprint definitions (NPC, SHIP, STATION) |
| `:blueprint-engine` | Blueprint spawning, loot generation |

### Player & Multiplayer (4 modules)

| Module | Purpose |
|--------|---------|
| `:player-model` | Player state (credits, inventory, reputation, ship, missions) |
| `:player-engine` | Player operations, state restoration |
| `:multiplayer-model` | Multiplayer state, player refs, game modes |
| `:multiplayer-engine` | Multiplayer stub (SINGLE, TURN_BASED, BG3, ASYNC) |

### Save System (1 module)

| Module | Purpose |
|--------|---------|
| `:save-model` | Save/load, migrations (v1→v2→v3→v4), metadata, slot info |

### Dialogue System (2 modules)

| Module | Purpose |
|--------|---------|
| `:dialogue-model` | Dialogue definitions, nodes, choices, triggers, actions |
| `:dialogue-engine` | Dialogue execution, sessions, action application |

### UI & App (2 modules)

| Module | Purpose |
|--------|---------|
| `:ui-cli` | Interactive CLI with JLine, command parser, rendering |
| `:app` | Application entry, save game manager, dialogue integration |

---

## Key Features

### 1. Activity System (v14.0)
- **Format:** JSON files in `content/activities/`
- **State Machine:** Activity → Step → Condition → Action → Choice
- **Stats:** d20 rolls, crits (19-20), fails (1-2), thresholds (stat-config)
- **Social:** help (+15), lie (+5 self, risk caught), steal (-10..+15, risk), silent, witness
- **Burnout:** max 200, forced finale >100, sleep stability rolls
- **Finales:** 7 endings (burned, own, together, crack, almost, item, dead)
- **Author Lines:** [author], [customer], [compiler] — 3 voices, fallback chain
- **Bot Stats:** passive growth simulation per day

**Activity JSON:**
```json
{
  "id": "corelib",
  "name": "Corelib Quest",
  "steps": [...],
  "choices": [...],
  "authorLines": {...},
  "customerLines": {...},
  "compilerLines": {...},
  "statConfigId": "corelib",
  "socialConfigId": "corelib"
}
```

### 2. Dialogue System
- **Format:** `.json` files in `content/dialogues/`
- **Nodes:** Dialogue nodes with speaker, text, choices
- **Triggers:** NPC, ship, facility, system, scanner result, condition
- **Actions:** Give credits, give item, set flag, start activity, trigger event
- **Context:** Player state (credits, items, reputation, flags, activity state)
- **Format:** `.json` files in `content/dialogues/`
- **Nodes:** Dialogue nodes with speaker, text, choices
- **Triggers:** NPC, ship, facility, system, scanner result, condition
- **Actions:** Give credits, give item, set flag, start mission, trigger event
- **Context:** Player state (credits, items, reputation, flags)

**CLI Commands:**
```
dialogue <id> <npc>    # Start dialogue
select <n>             # Choose dialogue option
```

### 4. Galaxy Exploration
- **Format:** `.json` files in `content/systems/`
- **Navigation:** Travel between systems via routes
- **Planets:** Multiple planets per system with facilities
- **Flight:** Space combat with thrust, turning, autopilot

**CLI Commands:**
```
map               # Show galaxy map
goto <n>          # Travel to system (1-indexed)
system            # Show current system
land <n>          # Land on planet
takeoff           # Take off from planet
visit <n>         # Visit facility
leave             # Leave facility
enter <system>    # Enter space combat system
thrust <deg>      # Apply thrust
turn <dir> <deg>  # Turn left/right
autopilot <target># Set autopilot target
tick [n]          # Advance time (default: 1)
speed <scale>     # Set time scale
```

### 5. Blueprint System
- **Format:** `.json` files in `content/blueprints/`
- **Types:** NPC, SHIP, STATION
- **Loot:** Random loot tables with chances and counts
- **Spawning:** Blueprint spawner creates instances with stats

**CLI Commands:**
```
blueprints    # List all blueprints
```

### 6. Save System
- **Format:** JSON files in `saves/`
- **Structure:** `GameSave` with metadata + sections map
- **Sections:** Player, quest, galaxy, multiplayer, settings
- **Migrations:** V1→V2 (inventory), V2→V3 (ship), V3→V4 (mission log)
- **Auto-save:** After risky operations (start, choose, land, dialogue, etc.)
- **Metadata:** playerName, gameVersion, playtimeSeconds, questTitle, location

**CLI Commands:**
```
save <slot>   # Save game to slot
load <slot>   # Load game from slot
```

### 7. Multiplayer (Stub)
- **Modes:** SINGLE, TURN_BASED, BG3, ASYNC
- **Commands:** mode, players, turn, endturn, whoami, initiative

**CLI Commands:**
```
mode <mode>     # Set game mode
players         # List players
turn            # Show current turn
endturn         # End your turn
whoami          # Show your player ID
initiative      # Show initiative order
```

### 8. Internationalization
- **Languages:** EN + RU fully, 8 placeholder languages (zh, es, de, fr, pt-BR, ja, ko, it)
- **Keys:** 252+ keys in EN/RU
- **Files:** `i18n/src/main/resources/i18n/messages_<lang>.properties`

**CLI Commands:**
```
lang <code>     # Change language (en/ru)
```

---

## Command Reference

### Quest Commands [LEGACY — removed TD-110]
| Command | Description |
|---------|-------------|
| `start <file>` | Start quest from file |
| `choose <id>` | Choose transition by ID or number |
| `status` | Show current quest state |
| `transitions` | List available transitions |

### Mission Commands [LEGACY — removed TD-110]
| Command | Description |
|---------|-------------|
| `missions` | List available missions |
| `take <id>` | Accept mission |
| `questlog` | Show quest log |
| `complete <id>` | Complete mission |

### Dialogue Commands
| Command | Description |
|---------|-------------|
| `dialogue <id> <npc>` | Start dialogue |
| `select <id>` | Choose dialogue option |

### System Commands
| Command | Description |
|---------|-------------|
| `save <slot>` | Save game |
| `load <slot>` | Load game |
| `player` | Show player info |
| `lang <code>` | Change language |
| `help` | Show help |
| `quit` | Exit game |

### Multiplayer Commands
| Command | Description |
|---------|-------------|
| `mode <mode>` | Set game mode |
| `players` | List players |
| `turn` | Show current turn |
| `endturn` | End turn |
| `whoami` | Show player ID |
| `initiative` | Show initiative |

### Utility Commands
| Command | Description |
|---------|-------------|
| `templates` | List templates |
| `events [limit]` | Show recent events |
| `blueprints` | List blueprints |

---

## File Locations

### Content Files
```
content/
├── blueprints/          # NPC, SHIP, STATION blueprints
│   ├── barkeeper.json
│   ├── patrol_corvette.json
│   └── pirate_raider.json
├── dialogues/           # Dialogue definitions
│   └── tutorial_intro.json
├── missions/            # Mission definitions
│   └── find_brother.json
└── systems/             # Galaxy systems
    ├── alpha_centauri.json
    └── sol.json
```

### Quest Files
```
quests/
├── example.qm
├── gelios.qm
├── formula_test.qm
├── short_circuit_test.qm
└── example — копия.txt
```

### Save Files
```
saves/
├── slot1.json
├── player.json           # Auto-save (excluded from list)
├── final_check.json
└── ... (13 save files total)
```

### Source Code
```
src/main/kotlin/org/oncraft/<module>/
├── model/                # Data classes, DTOs
├── engine/               # Business logic
├── source/               # File loading, registries
└── ...
```

---

## Build & Run

### Prerequisites
- Java 17+
- Kotlin 2.1.20
- Gradle 8.13

### Build Commands
```bash
# Full build with tests
.\gradlew.bat clean build

# Install app for distribution
.\gradlew.bat clean build :app:installDist --rerun-tasks

# Run specific module tests
.\gradlew.bat :save-model:test --rerun-tasks

# Run specific module build
.\gradlew.bat :dialogue-engine:build --rerun-tasks
```

### Run Application
```bash
.\app\build\install\app\bin\app.bat
```

---

## Test Coverage

| Module | Tests | Description |
|--------|-------|-------------|
| `:core` | 7 | Result<T>, JSON utilities |
| `:entity-model` | 14 | Entity hierarchy, capabilities |
| `:blueprint-model` | 35 | Blueprints, loot, serialization |
| `:blueprint-engine` | 15 | Spawning, loot rolling |
| `:character-model` | 34 | Characters, stats, XP |
| `:dialogue-model` | 68 | Dialogues, nodes, triggers, serialization |
| `:dialogue-engine` | 37 | Dialogue execution, sessions |
| `:event-model` | 3 | Event types |
| `:formula` | ~10 | Formula evaluation |
| `:i18n` | 9 | Messages, locales |
| `:player-model` | 12 | Player state, serialization |
| `:save-model` | 52 | Save/load, migrations, metadata |
| `:ui-cli` | ~10 | CLI commands, parsing |
| `:activity-model` | ✅ | Activity, Step, Choice, Condition, Action |
| `:activity-engine` | ✅ | ActivityEngine, FinaleResolver |
| `:stat-model` | ✅ | Stat, StatConfig, StatMapConverter |
| `:stat-engine` | ✅ | StatEngine, d20 rolls |
| `:social-model` | ✅ | SocialAction, SocialResult, SocialConfig |
| `:social-engine` | ✅ | SocialEngine, SocialApplier |
| **Total** | **~300+** | All modules |

---

## Architecture Patterns

### Result<T> Pattern
```kotlin
sealed interface Result<out T> {
    data class Success<out T>(val value: T) : Result<T>
    data class Failure(val error: OnCraftError) : Result<Nothing>
}
```
Used throughout for error handling. Extensions: `map()`, `flatMap()`, `getOrNull()`.

### Save System Pattern
1. **GameSave** = metadata + sections map
2. **SaveRegistry** registers sections by ID
3. **GameSaveService** handles save/load with atomic writes
4. **SaveMigrator** handles version migrations (v1→v2→v3→v4)
5. **Auto-save** after risky operations (checkpoint pattern)

### Dialogue Action Pattern
1. **DialogueActionApplier** interface in `:dialogue-engine`
2. **PlayerDialogueActionApplier** implementation in `:app`
3. Engine collects actions, app applies them
4. Actions: give credits, give item, set flag, start mission, etc.

### Checkpoint Save Pattern
- `savePlayerState()` called AFTER successful risky operations
- Operations: start quest, choose transition, land, take off, accept mission, start dialogue
- Player loses max 1-2 minutes of progress on crash

---

## Dependencies Between Modules

```
:core
  ↑
  ├── :entity-model
  ├── :template-model
  ├── :event-model
  ├── :grid-model
  └── :tick-model

:entity-model
  ↑
  ├── :character-model
  ├── :ship-model
  └── :item-model

:item-model
  ↑
  └── :inventory-model

:inventory-model + :ship-model + :mission-model
  ↑
  └── :player-model

:player-model + :dialogue-model
  ↑
  └── :ui-cli

:ui-cli + :dialogue-engine
  ↑
  └── :app
```

---

## Version History

| Version | Changes |
|---------|---------|
| v1 | Initial save format |
| v2 | Inventory migration (map → slots) |
| v3 | Ship migration (shipId → ShipInstance) |
| v4 | Mission log added to player state |
| v14.0 (2026-10-18) | **Фаза 2 завершена:** TD-110 legacy quests removed, TD-116..125 (stat/social/finales/burnout) added, 70 modules, EXE built |

---

## Contributing

### Adding New Content
1. Create JSON file in appropriate `content/` subdirectory
2. Follow template structure (see `content/templates/`)
3. Test with CLI commands
4. No code changes needed for content-only additions

### Adding New Module
1. Add to `settings.gradle.kts`
2. Create `build.gradle.kts` with dependencies
3. Follow naming convention: `:module-name`
4. Add to dependency graph in parent modules

---

## AI Context

For AI assistants working on this project, see `AI_CONTEXT.md` for session-specific context and recent changes.

---

*Last updated: 2025-09-18*  
*Project status: Active development*  
*Checkpoint system: Implemented (10 save sites)*
