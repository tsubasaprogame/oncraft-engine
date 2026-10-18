# TD-102: Примеры контента

> **Статус (ревизия 2026-10-18):** ФИЧА НА БУДУЩЕЕ — `content/examples/` наличие отдельно не проверялось; сознательно после анонса.

**Приоритет:** 🟡 (после анонса)
**Оценка:** 1 неделя

## Суть

10 квестов, 5 систем, 3 кампании в `content/examples/`.

Копируй, меняй, играй.

## Решение

### Структура

```
content/examples/
  ├── quests/
  │   ├── 01_first_contact.json       # Первый контакт с фракцией
  │   ├── 02_delivery_run.json        # Доставка груза
  │   ├── 03_pirate_hunt.json         # Охота на пиратов
  │   ├── 04_rescue_mission.json      # Миссия спасения
  │   ├── 05_smuggle_run.json         # Контрабандная миссия
  │   ├── 06_reputation_test.json     # Проверка репутации
  │   ├── 07_exploration.json         # Исследование системы
  │   ├── 08_combat_training.json     # Боевая подготовка
  │   ├── 09_trade_empire.json        # Торговая империя
  │   └── 10_final_battle.json        # Финальная битва
  ├── systems/
  │   ├── sol_core.json               # Ядро системы SOL
  │   ├── outer_rim.json              # Внешний рубеж
  │   ├── pirate_hole.json            # Пиратское убежище
  │   ├── trade_hub.json              # Торговый узел
  │   └── neutral_zone.json           # Нейтральная зона
  ├── campaigns/
  │   ├── 01_captain_become.json      # Путь к капитанству
  │   ├── 02_trade_fleet.json         # Торговый флот
  │   └── 03_pirate_lord.json         # Пиратский лорд
  ├── ships/
  │   ├── scout_mk2.json              # Улучшенный разведчик
  │   ├── freighter_mk1.json          # Грузовик
  │   ├── fighter_mk1.json            # Истребитель
  │   ├── cruiser_mk1.json            # Крейсер
  │   └── capital_ship.json           # Капитальный корабль
  └── modules/
      ├── laser_mk2.json              # Лазер улучшенный
      ├── missile_mk1.json            # Ракетница
      ├── shield_mk2.json             # Щит улучшенный
      ├── engine_mk2.json             # Двигатель улучшенный
      └── sensor_mk1.json             # Сенсоры
```

### Пример: 01_first_contact.json

```json
{
  "id": "example_first_contact",
  "name": "Первый контакт",
  "description": "Ваш первый контакт с SOL Patrol. Докажите, что вы надёжны.",
  "source": "story",
  "steps": [
    {
      "type": "TALK_TO",
      "target": "sol_hub_npc",
      "description": "Поговорите с офицером SOL Patrol на хаб-станции"
    },
    {
      "type": "VISIT",
      "target": "sol_core",
      "description": "Посетите систему SOL Core"
    },
    {
      "type": "KILL",
      "target": "pirate_scout",
      "count": 3,
      "description": "Уничтожьте 3 пиратских разведчика"
    },
    {
      "type": "TALK_TO",
      "target": "sol_hub_npc",
      "description": "Вернитесь к офицеру"
    }
  ],
  "rewards": {
    "credits": 500,
    "reputation": [
      {"faction": "sol_patrol", "delta": 10}
    ],
    "items": [
      {"moduleId": "laser_mk1", "count": 1}
    ]
  }
}
```

### Пример: sol_core.json

```json
{
  "id": "sol_core",
  "name": "SOL Core",
  "description": "Ядро системы SOL. Главный хаб человечества.",
  "coordinates": {"x": 0.0, "y": 0.0},
  "planets": [
    {
      "id": "sol_primary",
      "name": "SOL Prime",
      "type": "HABITABLE",
      "radius": 6400,
      "facilities": [
        {"id": "sol_hub", "name": "SOL Hub", "type": "HUB"}
      ]
    },
    {
      "id": "sol_moon_1",
      "name": "Luna-1",
      "type": "BARREN",
      "radius": 1737,
      "orbit": "sol_primary",
      "facilities": [
        {"id": "sol_military", "name": "Military Outpost", "type": "MILITARY"}
      ]
    }
  ],
  "routes": [
    {"from": "sol_core", "to": "outer_rim", "distance": 500},
    {"from": "sol_core", "to": "trade_hub", "distance": 300}
  ]
}
```

### Пример: 01_captain_become.json

```json
{
  "id": "example_captain_become",
  "name": "Путь к капитанству",
  "description": "Кампания: от пилота-одиночки до капитана собственного флота.",
  "quests": [
    "example_first_contact",
    "example_delivery_run",
    "example_combat_training",
    "example_reputation_test",
    "example_pirate_hunt"
  ],
  "branches": [
    {
      "name": "Торговый путь",
      "condition": {"type": "ReputationCheck", "faction": "sol_trade", "min": 50},
      "quests": ["example_trade_empire"]
    },
    {
      "name": "Боевой путь",
      "condition": {"type": "ReputationCheck", "faction": "sol_patrol", "min": 50},
      "quests": ["example_final_battle"]
    }
  ]
}
```

## Файлы

- `content/examples/quests/01_first_contact.json`
- `content/examples/quests/02_delivery_run.json`
- `content/examples/quests/03_pirate_hunt.json`
- `content/examples/quests/04_rescue_mission.json`
- `content/examples/quests/05_smuggle_run.json`
- `content/examples/quests/06_reputation_test.json`
- `content/examples/quests/07_exploration.json`
- `content/examples/quests/08_combat_training.json`
- `content/examples/quests/09_trade_empire.json`
- `content/examples/quests/10_final_battle.json`
- `content/examples/systems/sol_core.json`
- `content/examples/systems/outer_rim.json`
- `content/examples/systems/pirate_hole.json`
- `content/examples/systems/trade_hub.json`
- `content/examples/systems/neutral_zone.json`
- `content/examples/campaigns/01_captain_become.json`
- `content/examples/campaigns/02_trade_fleet.json`
- `content/examples/campaigns/03_pirate_lord.json`
- `content/examples/ships/scout_mk2.json`
- `content/examples/ships/freighter_mk1.json`
- `content/examples/ships/fighter_mk1.json`
- `content/examples/ships/cruiser_mk1.json`
- `content/examples/modules/laser_mk2.json`
- `content/examples/modules/missile_mk1.json`
- `docs/TD-102-example-content.md`
