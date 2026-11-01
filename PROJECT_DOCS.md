# OnCraft Game Engine — Project Documentation

## Overview

OnCraft is a modular Kotlin-based RPG game engine with Activity/JSON quest system, stat/social engines, dialogue engine, galaxy exploration, and multiplayer stub.

**Language:** Kotlin 2.1.20  
**Build System:** Gradle 8.13  
**Architecture:** Slices (7 slices: core → content → registry → domain → player → session → root) + 63 Gradle-модуля всего, включая внешний рендер `:render-api` / `:render-bridge` / `:render-lwjgl`
**Tests:** **407** test-файлов, **3084** тестов, 0 failures (сверено 2026-11-02 по `TEST-*.xml`)
**History:** 999 коммитов, 2026-09-17 — 2026-10-31

**v17.0 (2026-11-02):** 63 модуля, 3084 теста. Ядро отделено от рендера (§5.12 / ADR-002): `GameLoop` в `:slices-session`, `FlightSession` расширен без каст из UI, `:render-api` + `:render-bridge` + `:render-lwjgl` работают; TC-PERF-002 закрыт (30–1000 кораблей с VSync, без VSync — до 40 000).
**v14.3 (2026-10-21):** 58 модулей, 1461 тестов. INVENTORY шаги 0, 2; combat tests; WeaponFiredEvent fix; TD-219..234.  
**v14.1 (2026-10-20):** 58 модулей, 1321 тестов. ChatMessage UI (TD-164..TD-218). Slices-архитектура завершена.  
**v14.0 (2026-10-18):** Фаза 2 завершена. Legacy-квесты удалены (TD-110). Статы, социалка, 7 финалов, ночной лор, EXE собран.  

---

## Module Architecture

### Slices Architecture (7 slices)

| Slice | Module | Purpose |
|-------|--------|---------|
| Core | `:slices-core` | EventBus, WorldClock, RNG, TickConfig, InMemoryEventStore (ring buffer 1000) |
| Content | `:slices-content` | 15 FileXxxSource (JSON loading: templates, items, markets, factions, blueprints, modules, hulls, AI, assets, dialogues, galaxy, activities, stats, social, player) |
| Registry | `:slices-registry` | 12 registries (template, faction, blueprint, dialogue, module, hull, AI, asset, activity, market, statConfig, socialConfig), content validation |
| Domain | `:slices-domain` | DialogueEngine, GalaxyEngine, ItemResolver, BlueprintSpawner, MultiplayerEngine |
| Player | `:slices-player` | SettingsStore, PlayerFactory, PlayerDialogueActionApplier (13 action types) |
| Session | `:slices-session` | SessionSlices (12 fields), SystemSession, ActivitySlices, ShipFactory, MarketSlices, SocialSessionOrchestrator, **GameLoop** |
| Root | `:slices-root` | RootSlices.bootstrap(args) — единственная точка входа |
| Render | `:render-api` / `:render-bridge` / `:render-lwjgl` | Версионированные DTO, headless-ядро + TCP-мост, внешний GL-клиент |

### Core Infrastructure (6 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:core` | Base utilities, Result<T> type, error handling, JSON utilities, LayerRulesTest | 3 |
| `:i18n` | Internationalization (10 languages: EN, RU, ZH, JA, KO, DE, FR, IT, ES, PT-BR) | 3 |
| `:event-model` | Event types and data structures (100+ подтипов, sealed interface) | 2 |
| `:event-engine` | InMemoryEventBus + InMemoryEventStore (ring buffer 1000), EventBusHolder | 5 |
| `:tick-model` | TimeScale, PausePolicy, TickAccumulator, TickConfig (30 Hz logic) | 0 |
| `:space-model` | StarSystem, Planet, Moon, Facility, JumpPoint, StationLocation, AsteroidField, GridNavigator | 0 |

### Entity & Item System (6 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:entity-model` | Entity hierarchy (Entity → LivingEntity → NPC/Character/Ship), Slot, Coordinates | 4 |
| `:template-model` | Template registry and template-based creation | 0 |
| `:item-model` | Item instances, templates, item resolver | 3 |
| `:inventory-model` | Inventory system with stacking, find by instanceId | 2 |
| `:character-model` | Character instances, HP, damage, healing, factory | 4 |
| `:ship-model` | ShipInstance (hullHp, shieldHp, fuel, cargoCapacity, speed, slots), ShipFactory | 0 |

### Quest & Activity System (6 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:activity-model` | Activity, Step, Choice, Condition, Action, ChatMessage, ChatAuthor, FinaleResult | 4 |
| `:activity-engine` | ActivityEngine (stateless), FinaleResolver (7 endings), QuestLogBuilder, AuthorLineResolver | 7 |
| `:stat-model` | Stat parameters, resources, thresholds, StatConfig | 0 |
| `:stat-engine` | d20 rolls, crits/fails, stat deltas, StatMapConverter | 0 |
| `:social-model` | Social actions (help, lie, steal, witness), SocialConfig | 0 |
| `:social-engine` | SocialApplier, SocialSessionOrchestrator, WitnessResolver, SocialAdapter | 0 |

### Combat (2 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:combat-model` | CombatState, CombatPlan, CombatPhase (IDLE/PLANNING/RESOLVING), Shot, NpcBehavior, NpcBrain, AiProfileRegistry | 13 |
| `:combat-engine` | CombatEngine (197 строк): tick (repair_droid), resolveFire (resolve-then-render) | 0 |

### Galaxy & Flight (6 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:galaxy-model` | Galaxy (title, startSystemId, startFuel, systems map, routes), Route (directional), GalaxyState | 2 |
| `:galaxy-engine` | Galaxy navigation, travel, landing, takeoff, facility visit | 7 |
| `:system-state` | SystemState, ShipInSpace, LootDrop, Velocity, ControllerType | 0 |
| `:flight-engine` | FlightEngine (thrust, turning, autopilot), ShipCommand | 5 |
| `:blueprint-model` | Blueprint (NPC, SHIP, STATION), BlueprintRegistry, ModuleRegistry, HullRegistry, WeaponSpec | 5 |
| `:blueprint-engine` | BlueprintSpawner, LootRoller, AssetRegistry | 4 |

### Player & Multiplayer (4 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:player-model` | PlayerState.Active (credits, inventory, reputation, ship, activities, missionLog) | 0 |
| `:player-engine` | PlayerEngine (operations, state restoration, mutex) | 0 |
| `:multiplayer-model` | MultiplayerState, player refs, game modes | 1 |
| `:multiplayer-engine` | MultiplayerEngine stub (SINGLE, TURN_BASED, BG3, ASYNC) | 5 |

### Save System (1 module)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:save-model` | GameSaveService, SaveMigrator, SaveRegistry, sections (player + instances) | 3 |

### Dialogue System (2 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:dialogue-model` | Dialogue, nodes, choices, triggers, actions (13 types), DialogueState | 10 |
| `:dialogue-engine` | DialogueEngine, DialogueSession, DialogueRegistry, DialogueContext | 5 |

### Content & Validation (2 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:content-validator` | BlueprintValidator, DialogueValidator, FactionValidator, ContentSnapshot, DuplicateIdValidator | 6 |
| `:formula` | Formula parser/evaluator (arithmetic, functions, seeded random) | 4 |

### Audio & Market (4 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:audio-engine` | Публичный фасад `AudioEngine`, `AudioBackend`, позиционный звук, независимые stream-handles, плейлисты, `NoopAudioBackend` | 3 |
| `:audio-openal` | LWJGL OpenAL backend: отдельный audio thread, пул на 32 source, WAV/MP3/OGG/FLAC → PCM, потоковое воспроизведение, плейлисты, fail-safe `OpenAlBootstrap`; opt-in `:audio-openal:openAlSmoke` | 30 |
| `:market-model` | Market, MarketKind | 0 |
| `:market-engine` | MarketEngine (buy/sell), MarketSlices | 0 |

`:audio-openal` подключается только в `:ui-desktop` и `:render-lwjgl`; домен зависит лишь от публичного `:audio-engine`. JavaSound и `mp3spi` из звукового runtime удалены. Native smoke завершился с `OPENAL_SMOKE_OK`; спецификация — `docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md`.

### World & Reputation (3 modules)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:world-engine` | InstanceRegistry, PersistentInstance, InstanceLocation, ReputationResolver | 0 |
| `:world-model` | PersistentInstance, InstanceLocation, InstanceState, NpcRole, NpcGoal, NpcOverrides | 0 |
| `:reputation-engine` | ReputationEngine | 0 |
| `:reputation-model` | ReputationSnapshot | 0 |

### Session API (1 module)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:session-api` | `FlightSession` (контракт для UI и внешнего потребителя: `worldPhase`, `combatState`, `playerShipId`, `advanceTime`, `setTransferNoticeSink`), `SessionConstants`, `WorldPhase` | 0 |

### Внешний рендер (3 modules, v17.0)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:render-api` | Версионированные DTO: `RenderSnapshot`, `RenderShip`, `RenderBody`, `RenderCommand`, `CommandAck`, `RenderJson`, `RENDER_SCHEMA_VERSION`. Доменных типов нет | тесты есть |
| `:render-bridge` | Headless-ядро: `BridgeMain`, `BridgeRuntime`, `RenderTcpServer` (JSON Lines/TCP loopback), `CommandGate` (идемпотентность по `commandId`), `SnapshotMapper`, `BenchmarkScene` | тесты есть |
| `:render-lwjgl` | Отдельный процесс: `LwjglMain`, `GlRenderer` (OpenGL 3.3 core, VAO/VBO/EBO), `RenderClient`, `SnapshotInterpolator`, `OrbitCamera`, `Mesh`, `FrameBenchmark` | тесты есть (GlRenderer/LwjglMain исключены из JaCoCo — GL-only) |

Покрытие новых модулей: LINE ≥ 80%, BRANCH ≥ 75% (`jacocoTestCoverageVerification`).
Приёмка и цифры — `docs/render-acceptance.md`.

### UI (1 module)

| Module | Purpose | Tests |
|--------|---------|-------|
| `:ui-desktop` | Compose Desktop: MainMenu, Galaxy, System (SystemMapView 8 файлов), Planet, Facility, Dialogue, ShipScreen (689 строк), MarketScreen, QuestActivityScreen (терминал КР2), SocialWizardPanel, StatusPanel, HUD | 18 файлов `*UiTest.kt` |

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
| **Total** | **~3084** | All modules (сверено 2026-11-02 по `TEST-*.xml`) |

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
