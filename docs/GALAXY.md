# Galaxy

## Формат

Галактика загружается из директории с JSON-файлами.

### Galaxy

```json
{
  "id": "my_galaxy",
  "name": "My Galaxy",
  "systems": [ ... ]
}
```

### StarSystem

```json
{
  "id": "sol",
  "name": "Sol",
  "planets": [
    {
      "id": "earth",
      "name": "Earth",
      "facilities": [ ... ]
    }
  ],
  "routes": [
    {
      "from": "sol",
      "to": "alpha",
      "fuelCost": 5.0
    }
  ]
}
```

### Planet

```json
{
  "id": "earth",
  "name": "Earth",
  "facilities": [
    {
      "id": "port",
      "name": "Cosmoport",
      "description": "Spaceport for takeoff and landing"
    },
    {
      "id": "market",
      "name": "Market",
      "description": "Buy and sell items"
    },
    {
      "id": "bar",
      "name": "Bar",
      "description": "Drink and gather info"
    },
    {
      "id": "shipyard",
      "name": "Shipyard",
      "description": "Repair and upgrade ships"
    },
    {
      "id": "hospital",
      "name": "Hospital",
      "description": "Heal characters"
    },
    {
      "id": "bank",
      "name": "Bank",
      "description": "Store credits"
    },
    {
      "id": "government",
      "name": "Government",
      "description": "Factions and quests"
    }
  ]
}
```

### Facility

```json
{
  "id": "port",
  "name": "Cosmoport",
  "description": "Spaceport for takeoff and landing"
}
```

## Типы заведений

| ID | Название | Описание |
|----|----------|----------|
| `port` | Cosmoport | Takeoff/landing |
| `market` | Market | Trade items |
| `bar` | Bar | Socialize |
| `shipyard` | Shipyard | Repair ships |
| `hospital` | Hospital | Heal characters |
| `bank` | Bank | Manage credits |
| `government` | Government | Factions, quests |

## Routes

```json
{
  "from": "sol",
  "to": "alpha",
  "fuelCost": 5.0
}
```

**Важно:**
- `fuelCost` — **Double** (топливо)
- Routes двусторонние (если sol->alpha, то и alpha->sol)
- Fuel проверяется перед переходом

## CLI Commands [LEGACY — ui-cli removed TD-110]

```
> map              # Показать карту
> goto 1           # Перейти в систему 1
> system           # Текущая система
> land 1           # Приземлиться на планету 1
> leave            # Покинуть планету
> takeoff          # Взлететь
> visit 1          # Посетить заведение 1
```

**Примечание:** CLI удалён в v14.0 (TD-110). Используйте Compose Desktop UI.

## Flow

```
Space
  |
  +-> goto <system> (check fuel, spendFuel, SystemEntered event)
  |
  +-> land <planet> (set currentPlanet)
  |     |
  |     +-> visit <facility> (interact with facility)
  |
  +-> leave (set currentPlanet = -1)
  +-> takeoff (return to space)
```

## Events

| Событие | Триггер |
|---------|---------|
| `SystemEntered` | Переход между системами |
| `PlanetLanded` | Приземление на планету |
| `FuelSpent` | Расход топлива |

## Tips

1. **Fuel** расходуется при `goto`
2. **Planets** нумеруются с 0
3. **Facilities** нумеруются с 0
4. **Routes** создаются в `StarSystem.routes`
5. **GalaxyEngine** управляет перемещением и топливом
