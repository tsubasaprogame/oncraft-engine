# Галактика и системы

Галактика загружается из `content/galaxy/*.json`; подробные карты систем — из `content/systems/*.json`. Текущие эталонные файлы — `content/galaxy/milky_way.json` и `content/systems/sol.json`. Модели находятся в `:galaxy-model` и `:space-model`.

## Galaxy

```json
{
  "id": "milky_way",
  "title": "Milky Way",
  "startSystemId": "sol",
  "startFuel": 20,
  "systems": {
    "sol": {
      "id": "sol",
      "name": "Solar System",
      "galaxyCoordinates": { "x": 0.0, "y": 0.0 },
      "starClass": "G",
      "planets": []
    }
  },
  "routes": [
    {
      "id": "sol_ac",
      "fromSystemId": "sol",
      "toSystemId": "alpha_centauri",
      "distance": 4.0,
      "fuelCost": 2
    }
  ]
}
```

- `systems` — `Map<String, StarSystem>` для галактической карты; ключ совпадает с `id`.
- Полные planets/jumpPoints/stations системы загружаются из отдельного файла в `content/systems/`.
- `routes` — **направленные**: обратный переход требует отдельного объекта.
- `distance` — число с дробной частью, `fuelCost` и `startFuel` — целые.
- Топливо прыжков расходуется из `GalaxyState.fuel`.

## StarSystem

```json
{
  "id": "sol",
  "name": "Solar System",
  "description": "Home system of humanity.",
  "starClass": "G",
  "galaxyCoordinates": { "x": 0.0, "y": 0.0 },
  "width": 1000,
  "height": 1000,
  "planets": [],
  "jumpPoints": [],
  "stations": [],
  "asteroidFields": []
}
```

`width` и `height` задают границы внутрисистемной карты. `image` опционально содержит `AssetRef`. Поле `questFile` остаётся в модели для совместимости, но текущий контент его не использует: Activity хранятся отдельно в `content/activities/`.

## Planet и Moon

Пример планеты:

```json
{
  "id": "earth",
  "name": "Earth",
  "type": "HABITABLE",
  "description": "Homeworld of humanity.",
  "population": 8000000000,
  "coordinates": { "x": 680, "y": 500 },
  "radius": 50,
  "orbit": {
    "centerX": 500.0,
    "centerY": 500.0,
    "radius": 240.0,
    "periodTicks": 8760,
    "phase0": 0.0,
    "clockwise": false
  },
  "facilities": [],
  "moons": []
}
```

`PlanetType`: `LAVA`, `ROCKY`, `GAS_GIANT`, `HABITABLE`, `ICE`, `DESERT`, `OCEAN`, `MOON`.

`coordinates` — статичная позиция/fallback. Если задана `orbit`, позиция вычисляется детерминированно от tick. `radius` и `periodTicks` орбиты должны быть положительными. Для луны `centerX/centerY` обычно равны нулю: её Orbit задаёт смещение относительно родительской планеты, а абсолютную позицию вычисляет `Planet.positionOfMoonFloat`.

`Moon` использует `id`, `name`, `type`, `description`, `population`, `radius`, `orbit`, `facilities`, `image`; отдельного `position` у модели нет.

## Facility

```json
{
  "id": "earth_spaceport",
  "name": "Earth Spaceport",
  "type": "SPACEPORT",
  "description": "",
  "available": true,
  "hubDialogueId": "earth_spaceport_hub",
  "hubNpcId": "dispatcher"
}
```

Типы: `SPACEPORT`, `MARKET`, `GOVERNMENT`, `BAR`, `SHIPYARD`, `HOSPITAL`, `BANK`.

- `available` управляет доступностью объекта.
- `hubDialogueId` и `hubNpcId` опциональны и связывают вход с hub-диалогом.
- Facility принадлежит планете или луне. `StationLocation` не содержит собственного списка facilities; станция считается имеющей ангар по определению, планета/луна — при наличии `SPACEPORT`.

## JumpPoint

```json
{
  "id": "jp_ac",
  "targetSystemId": "alpha_centauri",
  "radius": 20
}
```

`id`, `targetSystemId` обязательны; `radius` по умолчанию `20`. `coordinates` можно задать вручную. Если координаты опущены, загрузчик вычисляет зону на границе карты в направлении целевой системы через `JumpZoneGeometry`.

## StationLocation

```json
{
  "stationId": "earth_station",
  "coordinates": { "x": 678, "y": 527 },
  "radius": 30,
  "orbit": {
    "centerX": 500.0,
    "centerY": 500.0,
    "radius": 240.0,
    "periodTicks": 8760,
    "phase0": 0.15,
    "clockwise": false
  }
}
```

Без `orbit` станция использует статичные `coordinates`.

## AsteroidField

```json
{
  "id": "belt_1",
  "center": { "x": 300, "y": 400 },
  "radius": 200,
  "dangerLevel": 1
}
```

`image` опционально содержит `AssetRef`. Поля `density` в текущей модели нет.

## Поток взаимодействия

```text
SystemSession / FlightSession
  ├─ автопилот → зона JumpPoint → переход по маршруту
  ├─ canLand → REQUEST/COMPLETE_LANDING → PLANET
  │    └─ ENTER_FACILITY → hubDialogueId → диалог
  ├─ LEAVE_FACILITY → PLANET
  └─ TAKEOFF → SPACE
```

Для внешнего рендера эти действия передаются версионированными `RenderCommand`; UI не обращается к внутренностям `SystemSession` напрямую.

## Навигация и проверка контента

- `GridNavigator` — навигация внутри системы.
- `positionAtFloat`/`positionOfMoonFloat` — позиции без преждевременного округления для интерполяции.
- `StarSystem.hasHangar(objectId)` — единое правило наличия ангара.
- После правки JSON проверять совпадение `id`, маршруты в обе стороны, `targetSystemId`, диалоги/NPC и загрузку через `ContentSlices`/`RegistrySlices`.
- Activity не подключаются через `questFile`; их формат описан в [QUESTS.md](QUESTS.md).
