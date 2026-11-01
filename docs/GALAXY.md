# Galaxy

## Формат

Галактика загружается из JSON-файла (`content/galaxy/*.json`). Системы — из `content/systems/*.json`.

### Galaxy

```json
{
  "id": "my_galaxy",
  "title": "My Galaxy",
  "startSystemId": "sol",
  "startFuel": 20,
  "systems": {
    "sol": { ... },
    "alpha": { ... }
  },
  "routes": [
    {
      "id": "sol-alpha",
      "fromSystemId": "sol",
      "toSystemId": "alpha",
      "distance": 4.37,
      "fuelCost": 5
    }
  ]
}
```

**Поля:**
- `systems` — `Map<String, StarSystem>` (ключ = systemId)
- `routes` — направленные (from → to), НЕ двусторонние
- `fuelCost` — **Int** (топливо)
- `startFuel` — стартовое топливо (по умолчанию 20)

### StarSystem

```json
{
  "id": "sol",
  "name": "Sol",
  "description": "Human home system",
  "starClass": "G",
  "galaxyCoordinates": { "x": 0.0, "y": 0.0 },
  "width": 1000,
  "height": 1000,
  "planets": [ ... ],
  "jumpPoints": [ ... ],
  "stations": [ ... ],
  "asteroidFields": [ ... ],
  "image": { "type": "background", "path": "sol.jpg" }
}
```

**Поля:**
- `width`/`height` — размер 2D-сетки системы
- `starClass` — класс звезды (G, M, K, O, B, A, F)
- `questFile` — опционально, путь к квест-файлу
- `stations` — StationLocation (статичные или орбитальные)
- `asteroidFields` — поля астероидов

### Planet

```json
{
  "id": "earth",
  "name": "Earth",
  "type": "TERRAN",
  "description": "Human homeworld",
  "population": 10000000000,
  "coordinates": { "x": 100, "y": 200 },
  "radius": 50,
  "orbit": { "periodTicks": 3000, "radius": 500, "startAngle": 0 },
  "facilities": [ ... ],
  "moons": [ ... ],
  "image": { "type": "planet", "path": "earth.png" }
}
```

**Поля:**
- `type` — PlanetType: TERRAN, ROCKY, GAS_GIANT, ICE, etc.
- `orbit` — опционально, для интерполяции позиции
- `facilities` — List<Facility>
- `moons` — List<Moon> (с собственной орбитой вокруг планеты)

### Moon

```json
{
  "id": "moon1",
  "name": "Moon",
  "position": { "x": 10, "y": 0 },
  "radius": 10,
  "orbit": { "periodTicks": 500, "radius": 80, "startAngle": 0 }
}
```

### Facility

```json
{
  "id": "port",
  "name": "Cosmoport",
  "type": "SPACEPORT",
  "description": "Spaceport for takeoff and landing",
  "available": true,
  "hubDialogueId": "earth_spaceport_hub",
  "hubNpcId": "npc_port_01"
}
```

**Типы (FacilityType):**
| Тип | Описание |
|---|---|
| `SPACEPORT` | Взлёт/посадка, ангар |
| `MARKET` | Торговля |
| `BAR` | Социализация, диалоги |
| `SHIPYARD` | Ремонт и апгрейд кораблей |
| `HOSPITAL` | Лечение |
| `BANK` | Хранение кредитов |
| `GOVERNMENT` | Фракции, квесты |
| `COMBAT_ZONE` | Зона боя |

### StationLocation

```json
{
  "stationId": "station_1",
  "coordinates": { "x": 500, "y": 300 },
  "orbit": { "periodTicks": 6000, "radius": 200, "startAngle": 0 }
}
```

### JumpPoint

```json
{
  "targetSystemId": "alpha_centauri",
  "coordinates": { "x": 800, "y": 100 }
}
```

### AsteroidField

```json
{
  "center": { "x": 300, "y": 400 },
  "radius": 100,
  "density": 0.5
}
```

## Flow

```
Space (SystemSession)
  |
  +-> autopilot → jumpPoint → SystemEntered event
  |
  +-> land <planet> (check canLand(), set currentPlanet)
  |     |
  |     +-> visit <facility> (interact with facility)
  |     |     +-> hubDialogueId? → auto-open Dialogue
  |
  +-> leave (set currentPlanet = null)
  +-> takeoff (return to space)
```

## Events

| Событие | Триггер |
|---------|---------|
| `SystemEntered` | Переход между системами через jumpPoint |
| `PlanetLanded` | Приземление на планету |
| `FuelSpent` | Расход топлива при прыжке |
| `ShipKilled` | Уничтожение корабля в бою |
| `LootPickedUp` | Подбор лута (RMB) |
| `PlayerStateChanged` | Изменение PlayerState (credits, inventory, reputation) |

## Navigation

- `SystemMapView` — 8 файлов (static layers, HUD, sprite drawing, rmb menu, input controller, coordinates, hover tooltip, combat overlay)
- `GridNavigator` — навигация по 2D-сетке системы
- `CelestialBody` — интерполяция позиции через `positionAtFloat(tick)`
- `Moon` — позиция относительно планеты через `positionRelativeToParentFloat(tick)`
- `hasHangar(objectId)` — станция = космопорт ИЛИ планета/луна с FacilityType.SPACEPORT

## Tips

1. **Routes направленные** — если sol→alpha, то alpha→sol нужно отдельно
2. **Planets** имеют `orbit` для интерполяции позиции
3. **Moons** орбитируют вокруг планет
4. **Stations** — отдельные объекты, не привязаны к планетам
5. **Facilities** могут иметь `hubDialogueId` для авто-открытия диалога
