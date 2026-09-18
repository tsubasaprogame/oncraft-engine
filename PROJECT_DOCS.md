# OnCraft Game Engine — Project Documentation

## Overview

OnCraft is a modular Kotlin-based RPG game engine with quest system, mission tracking, dialogue engine, galaxy exploration, and multiplayer support.

**Language:** Kotlin 2.1.20  
**Build System:** Gradle 8.13  
**Architecture:** Multi-module (34 modules)  
**Total Code:** 509 files, 22,647 lines of Kotlin  
**Tests:** 131 test files  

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

### Quest & Formula System (5 modules)

| Module | Purpose |
|--------|---------|
| `:quest-model` | Quest definitions, quest state, transitions, parameters |
| `:formula` | State formula evaluation (conditions, expressions) |
| `:parser-qm` | Quest file parser (.qm format) |
| `:parser-qmm` | Mission file parser (.qmm format) |
| `:engine` | Main quest engine integration |

### Mission System (2 modules)

| Module | Purpose |
|--------|---------|
| `:mission-model` | Mission definitions, rewards, objectives, mission log |
| `:mission-engine` | Mission acceptance, completion, progress tracking |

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

### 1. Quest System
- **Format:** `.qm` files (parsed by `:parser-qm`)
- **State Machine:** QuestState with transitions
- **Parameters:** Typed parameters (STRING, NUMBER, BOOLEAN)
- **Conditions:** Formula-based conditions (`hp > 50`, `credits >= 1000`)
- **Commands:** Transition execution, parameter updates, side effects

**CLI Commands:**
```
start <file.qm>     # Start a quest
choose <n>          # Choose transition (1-indexed)
status              # Show quest status
transitions         # List available transitions
```

### 2. Mission System
- **Format:** `.json` files in `content/missions/`
- **Objectives:** Multiple objectives with completion tracking
- **Rewards:** Credits, items, reputation
- **Progress:** Auto-tracked via PlayerProgress

**CLI Commands:**
```
missions          # List available missions
take <id>         # Accept a mission
questlog          # Show active/completed missions
complete <id>     # Complete a mission (rewards issued in CLI)
```

### 3. Dialogue System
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
- **Languages:** 10 languages (EN, RU, DE, FR, ES, IT, PT, JA, KO, ZH)
- **Keys:** 252 keys in EN/RU
- **Files:** `i18n/src/main/resources/i18n/messages_<lang>.properties`

**CLI Commands:**
```
lang <code>     # Change language (en/ru)
```

---

## Command Reference

### Quest Commands
| Command | Description |
|---------|-------------|
| `start <file>` | Start quest from file |
| `choose <id>` | Choose transition by ID or number |
| `status` | Show current quest state |
| `transitions` | List available transitions |

### Galaxy Commands
| Command | Description |
|---------|-------------|
| `map` | Show galaxy map |
| `goto <target>` | Travel to system |
| `system` | Show current system/planet |
| `land <target>` | Land on planet |
| `takeoff` | Take off from planet |
| `visit <target>` | Visit facility |
| `leave` | Leave facility |
| `exit` | Exit context (takeoff/leave/quit) |

### Flight Commands
| Command | Description |
|---------|-------------|
| `enter <system>` | Enter space combat |
| `thrust <amount>` | Apply thrust |
| `turn <left/right> <amount>` | Turn |
| `autopilot <target>` | Set autopilot |
| `tick [n]` | Advance time |
| `speed <scale>` | Set time scale |

### Mission Commands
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
| `:mission-model` | ~20 | Missions, rewards |
| `:mission-engine` | ~15 | Mission acceptance, completion |
| `:player-model` | 12 | Player state, serialization |
| `:save-model` | 52 | Save/load, migrations, metadata |
| `:ui-cli` | ~10 | CLI commands, parsing |
| **Total** | **~250+** | All modules |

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
