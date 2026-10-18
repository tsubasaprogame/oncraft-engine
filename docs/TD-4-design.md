# TD-4 — Единая модель Space

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — дубля Planet/Moon в двух JSON больше нет; двойная модель SystemMap сведена в :space-model.

**Дата:** 2026-09-22
**Статус:** дизайн
**Автор:** техлид + Claude
**Уровень риска:** 🔴 высокий

## Проблема

Одна система — два JSON, две модели, два источника:
- `content/systems/sol.json` (grid) — `SystemMap`, `PlanetLocation`, `MoonLocation`.
- `galaxy/milky_way.json` (galaxy) — `StarSystem`, `Planet`, `Moon` (как Planet типа MOON).

Расхождения **уже есть**:
- `alpha_centauri`: в grid есть `alpha_cen_iii`, в galaxy только `alpha_cen_ii`.
- `blackwater`: `bw_station` есть в обоих, но с разными полями.

При 20 системах — взрыв несогласованности.

## Решение — вариант A (радикальный)

**Создать `:space-model`.** Единая модель. Один JSON. Один источник правды.
**Удалить `:grid-model` и `:galaxy-model`.**

## Целевая архитектура

### Модули

```
:space-model          ← новый, единая модель системы
├── StarSystem        (id, name, description, starClass, galaxyCoordinates, width, height)
├── Planet            (id, name, type, description, population, coordinates, radius, orbit, facilities, moons)
├── Moon              (id, name, type, description, population, radius, orbit, facilities)
├── Facility          (id, name, type, description)
├── FacilityType      (SPACEPORT, MARKET, ...)
├── PlanetType        (HABITABLE, DESERT, GAS_GIANT, MOON, ...)
├── JumpPoint         (id, targetSystemId, coordinates, radius)
├── Station           (id, name, type, coordinates, radius, orbit?)
├── AsteroidField     (id, center, radius, dangerLevel)
├── Orbit             (centerX, centerY, radius, periodTicks, phase0, clockwise)
├── Coordinates       (из entity-model, использовать его)
├── GridNavigator     (distance, direction, clamp, isWithinRadius)
└── validation/
    └── StarSystemValidator

:galaxy-model         ← остаётся, но зависит от :space-model
├── Galaxy            (id, title, startSystemId, startFuel, systemIds: List<String>, routes)
├── GalaxyState       (Active, ...)
├── GalaxySource      (интерфейс)
├── Route             (id, fromSystemId, toSystemId, distance, fuelCost)
└── validation/
    └── GalaxyValidator (startSystemId, routes)
```

**Ключевое:**
- `Galaxy.systems: Map<String, StarSystem>` → `Galaxy.systemIds: List<String>`.
- Системы загружаются по требованию (`FileStarSystemSource.load(id)`).
- `Facility`, `PlanetType`, `FacilityType` переезжают в `:space-model`.

### Единый JSON системы

`content/systems/sol.json`:

```json
{
  "id": "sol",
  "name": "Solar System",
  "description": "Home system of humanity.",
  "starClass": "G",
  "galaxyCoordinates": { "x": 0.0, "y": 0.0 },
  "width": 1000,
  "height": 1000,
  "planets": [
    {
      "id": "earth",
      "name": "Earth",
      "type": "HABITABLE",
      "description": "Homeworld of humanity.",
      "population": 8000000000,
      "coordinates": { "x": 680, "y": 500 },
      "radius": 50,
      "orbit": { "centerX": 500, "centerY": 500, "radius": 180, "periodTicks": 8760, "phase0": 0.0, "clockwise": false },
      "facilities": [
        { "id": "earth_spaceport", "name": "Earth Spaceport", "type": "SPACEPORT", "description": "" }
      ],
      "moons": [
        {
          "id": "luna",
          "name": "Luna",
          "type": "MOON",
          "description": "Earth's only natural satellite.",
          "population": 0,
          "radius": 15,
          "orbit": { "centerX": 0, "centerY": 0, "radius": 50, "periodTicks": 3240, "phase0": 0.0, "clockwise": false },
          "facilities": []
        }
      ]
    }
  ],
  "jumpPoints": [...],
  "stations": [...],
  "asteroidFields": [...]
}
```

### `galaxy/milky_way.json` (упрощённый)

```json
{
  "id": "milky_way",
  "title": "Milky Way",
  "startSystemId": "sol",
  "startFuel": 20,
  "systemIds": ["sol", "alpha_centauri", "sirius", "tau_ceti", "ironhold", "blackwater"],
  "routes": [
    { "id": "sol_ac", "fromSystemId": "sol", "toSystemId": "alpha_centauri", "distance": 4.0, "fuelCost": 2 }
  ]
}
```

**Никаких systems внутри.** Только ids + routes.

## План реализации — 7 коммитов

### Шаг 1: Создать `:space-model`
- Новый модуль.
- Все модели: StarSystem, Planet, Moon, Facility, FacilityType, PlanetType, JumpPoint, Station, AsteroidField, Orbit.
- GridNavigator переезжает.
- StarSystemValidator (расширение GalaxyValidator).
- Старые grid/galaxy **не трогаем**.
- Тесты новые.
- **Компилируется. Ничего не сломано.**

### Шаг 2: `:galaxy-model` зависит от `:space-model`
- Удалить `Planet`, `StarSystem`, `Facility`, `FacilityType`, `PlanetType`, `Coordinates` из galaxy-model.
- Импорты переключить на `:space-model`.
- `Galaxy.systems: Map<String, StarSystem>` → `Galaxy.systemIds: List<String>`.
- GalaxyValidator обновить.
- **Компилируется. Все модули, использующие galaxy.model.Planet — сломаются.**

### Шаг 3: Переключить `:flight-engine`, `:system-state`
- Импорты `grid.model.*` → `space.model.*`.
- `PlanetLocation` → `Planet`, `MoonLocation` → `Moon`.
- `SystemMap` → `StarSystem`.
- Тесты обновить.

### Шаг 4: Переключить `:galaxy-engine`, `:world-model`, `:world-engine`, `:content-validator`
- Импорты `galaxy.model.*` → `space.model.*` где нужно.
- `GalaxyEngine` работает с `systemIds`.

### Шаг 5: Переключить `:app` (AppContext, loaders)
- `FileSystemMapSource` → `FileStarSystemSource`.
- `FileGalaxySource` упрощается (без systems).
- AppContext: `galaxySource.load()` даёт galaxy без систем.
- Системы грузятся через `FileStarSystemSource` по id (как сейчас).

### Шаг 6: Переключить `:ui-cli`, `:ui-desktop`
- Импорты.
- `SystemMapLoader`, `SystemMapView` — на новые типы.

### Шаг 7: Удалить `:grid-model`, `:galaxy-model*`
- Убедиться, что ничего не импортирует.
- Удалить модули.
- Обновить `settings.gradle.kts`.

*Galaxy-model остаётся, но становится тонким (Galaxy/Route/GalaxyState). Или переименовать.

### Шаг 8: Обновить JSON-контент
- `content/systems/sol.json` → новый формат.
- `galaxy/milky_way.json` → упрощённый.
- Остальные 5 систем — тоже новый формат.

### Шаг 9: Smoke
- CLI: `map`, `goto`, `enter`, `land`.
- GUI: Galaxy map, System map, Planet screen.
- Все тесты.

## Риски

🔴 **Высокий.**
- 55+ файлов затронуто.
- 25 моделей перемещаются.
- Может сломаться flight-engine (GridNavigator, Orbit).
- Может сломаться save (StarSystem в save).
- Может сломаться mission-engine (giver → system).

**Митигация:**
- Каждый шаг — компилируемый.
- Каждый шаг — отдельный коммит.
- Тесты после каждого шага.
- При провале — `git revert` одного шага.

## Что НЕ входит

- Миграция save v1 → v2 (save ещё ни у кого нет).
- Изменение FlightEngine-математики.
- Blueprint-система корабля (TD-8).

## Открытые вопросы

1. **`Galaxy.systems`** → `systemIds` или lazy `Map<String, () -> StarSystem>`?
2. **Сохранять ли `coordinates` у Planet с orbit?** (для save и для случая orbit=null)
3. **Куда делится `GalaxyValidator`?** Разделить на StarSystemValidator + GalaxyValidator?
4. **Что с `Coordinates` из entity-model?** Использовать его везде?
5. **`:galaxy-model` переименовать?** Или оставить имя?