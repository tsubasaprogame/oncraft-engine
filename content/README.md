# OnCraft Content Creation Guide

## Overview

This directory contains all game content files for OnCraft. Content is created using JSON and .qm (Quest Markup) formats.

**No code changes required** — content is loaded at runtime from JSON files.

---

## Directory Structure

```
content/
├── blueprints/          # NPC, SHIP, STATION blueprints
│   └── *.json
├── dialogues/           # Dialogue definitions
│   └── *.json
├── missions/            # Mission definitions
│   └── *.json
├── systems/             # Galaxy system definitions
│   └── *.json
└── templates/           # Template files (copy these!)
    ├── quest_template.qm
    ├── mission_template.json
    ├── dialogue_template.json
    ├── blueprint_npc_template.json
    ├── blueprint_ship_template.json
    └── system_template.json
```

---

## Creating Content — Quick Start

### 1. Copy Template
```bash
cp content/templates/mission_template.json content/missions/my_mission.json
```

### 2. Edit File
Open the copied file and replace template values with your content.

### 3. Test in Game
```bash
.\app\build\install\app\bin\app.bat
> missions
> take my_mission
```

---

## Content Types

### Quests (.qm files)

**Location:** `quests/`  
**Parser:** `:parser-qm` module  
**Command:** `start <filename>.qm`

**Key Elements:**
- `quest_id` — Unique identifier
- `title` — Display name
- `parameter` — Quest variables (STRING, NUMBER, BOOLEAN)
- `location` — Quest states with IDs
- `transition` — Connections between locations

**Example:**
```qm
quest_id: my_quest
title: My Quest
parameter id: "player_level" type: NUMBER initial: 1

location id: "start"
    name: "Start"
    description: "Where it begins"

transition "continue" from "start" to "end"
    text: "Continue?"
    command set_param player_level = 5
```

**Tips:**
- Use descriptive location IDs (e.g., "cave_entrance", "boss_fight")
- Parameters are shared across all locations
- Transitions can have conditions (e.g., `hp > 50`)

---

### Missions (.json files)

**Location:** `content/missions/`  
**Command:** `missions`, `take <id>`, `complete <id>`

**Key Elements:**
- `id` — Unique mission ID
- `title` — Display name
- `objectives` — Array of tasks to complete
- `reward` — Credits, items, reputation

**Objective Types:**
- `COLLECT` — Collect items
- `DEFEAT` — Defeat enemies
- `VISIT` — Visit location
- `DELIVER` — Deliver items
- `EXPLORE` — Explore area

**Example:**
```json
{
  "id": "collect_resources",
  "title": "Gather Resources",
  "objectives": [
    {
      "id": "iron",
      "description": "Collect 10 iron",
      "type": "COLLECT",
      "targetCount": 10,
      "done": false
    }
  ],
  "reward": {
    "credits": 500,
    "items": ["tool_basic"],
    "reputation": {"alliance": 5}
  }
}
```

**Tips:**
- Keep objectives simple (1-3 per mission)
- Rewards should scale with objective difficulty
- Use faction IDs for reputation changes

---

### Dialogues (.json files)

**Location:** `content/dialogues/`  
**Command:** `dialogue <id> <npc>`, `select <id>`

**Key Elements:**
- `id` — Unique dialogue ID
- `title` — Display name
- `startNodeId` — First node ID
- `nodes` — Array of dialogue nodes
- `choices` — Player options

**Node Structure:**
```json
{
  "id": "node_1",
  "speaker": "Merchant",
  "text": "Welcome! What do you need?",
  "terminal": false,
  "choices": [
    {
      "id": "buy",
      "text": "Show me your wares",
      "nextNodeId": "node_shop",
      "conditions": [],
      "actions": []
    }
  ]
}
```

**Available Actions:**
- `GIVE_CREDITS` — Give player credits
- `TAKE_CREDITS` — Take credits from player
- `GIVE_ITEM` — Give item to player
- `TAKE_ITEM` — Take item from player
- `ADD_REPUTATION` — Change faction reputation
- `SET_FLAG` — Set dialogue flag
- `START_MISSION` — Start a mission
- `COMPLETE_MISSION` — Complete a mission
- `TRIGGER_EVENT` — Trigger game event
- `UNLOCK_SYSTEM` — Unlock galaxy system

**Available Conditions:**
- `FLAG` — Check if flag is set
- `CREDITS` — Check player credits
- `ITEM` — Check if player has item
- `DIALOGUE_COMPLETED` — Check if dialogue was completed

**Tips:**
- Use `terminal: true` for end nodes
- `nextNodeId: null` also ends dialogue
- Actions execute when choice is selected
- Conditions filter available choices

---

### Blueprints (.json files)

**Location:** `content/blueprints/`  
**Command:** `blueprints`

**Types:**
- `NPC` — Non-player character
- `SHIP` — Space ship
- `STATION` — Space station

**NPC Blueprint:**
```json
{
  "id": "merchant_alice",
  "kind": "NPC",
  "name": "Alice the Merchant",
  "faction": "alliance",
  "level": 5,
  "stats": {
    "hp": 150,
    "attack": 20,
    "defense": 10,
    "speed": 8
  },
  "pilot": {
    "name": "Alice",
    "voiceProfile": "female_human_1"
  }
}
```

**Ship Blueprint:**
```json
{
  "id": "pirate_interceptor",
  "kind": "SHIP",
  "name": "Pirate Interceptor",
  "faction": "pirates",
  "ship": {
    "hullHp": 300,
    "shieldHp": 150,
    "fuel": 75.0,
    "speed": 12,
    "attack": 25,
    "defense": 15
  },
  "lootTable": [
    {
      "type": "CREDITS",
      "min": 200,
      "max": 800,
      "chance": 1.0
    },
    {
      "type": "ITEM",
      "templateId": "weapon_laser",
      "count": "1 to 2",
      "chance": 0.5
    }
  ]
}
```

**Tips:**
- Loot tables use `chance` (0.0-1.0) for drop rates
- `count` can be number or range ("1 to 3")
- Voice profiles: `male_human_1`, `female_human_1`, etc.

---

### Galaxy Systems (.json files)

**Location:** `content/systems/`  
**Command:** `map`, `goto <n>`, `system`, `land <n>`

**Key Elements:**
- `systemId` — Unique system ID
- `planets` — Planets in system
- `stations` — Space stations
- `jumpPoints` — Connections to other systems
- `routes` — Travel routes with fuel costs

**Example:**
```json
{
  "id": "sol_system",
  "systemId": "sol",
  "name": "Sol",
  "systems": [
    {
      "id": "sol",
      "name": "Sol",
      "planets": [
        {
          "id": "earth",
          "name": "Earth",
          "facilities": [
            {
              "id": "earth_spaceport",
              "name": "Earth Spaceport",
              "type": "SPACEPORT"
            }
          ]
        }
      ],
      "jumpPoints": [
        {
          "id": "jump_alpha",
          "targetSystemId": "alpha_centauri",
          "coordinates": {"x": 100, "y": 100}
        }
      ]
    }
  ]
}
```

**Tips:**
- Coordinates are (x, y) positions
- Routes connect systems for travel
- Facilities go on planets, not directly in system

---

## Best Practices

### Naming Conventions
- Use lowercase with underscores: `my_mission`, `npc_merchant_1`
- Prefix IDs by type: `npc_`, `ship_`, `quest_`, `dialogue_`
- Keep IDs short but descriptive

### File Organization
- One content item per file
- Use meaningful filenames
- Group related content in subdirectories if needed

### Testing
1. Copy template file
2. Edit with your content
3. Load in game and test all paths
4. Check for typos in IDs and references

### Common Mistakes
- Forgetting to update `startNodeId` in dialogues
- Using duplicate IDs across content types
- Missing required fields (check templates!)
- Using wrong condition/action syntax

---

## Validation

Before testing, verify:
- [ ] All IDs are unique
- [ ] All referenced IDs exist (e.g., mission IDs in dialogues)
- [ ] JSON is valid (use JSON validator)
- [ ] .qm file has no syntax errors
- [ ] Coordinates are numbers, not strings
- [ ] Boolean values are `true`/`false`, not strings

---

## Support

For questions or issues:
1. Check `PROJECT_DOCS.md` for architecture details
2. Review existing content files for examples
3. Check template files for field descriptions

---

*Last updated: 2025-09-18*  
*Templates version: 1.0*
