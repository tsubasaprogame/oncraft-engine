# Save Format

## Версии

| Версия | Дата | Изменение |
|--------|------|-----------|
| v1 | initial | Базовый формат |
| v2 | inventory refactor | `Map<String, Int>` -> `{"slots": {...}}` |
| v3 | ship refactor | `shipId: String` -> `ship: ShipInstance?` |

**CURRENT_VERSION: 3**

## Структура

```json
{
  "formatVersion": 3,
  "savedAt": "2026-09-17T12:00:00Z",
  "playerName": "Ranger",
  "sections": {
    "player": { ... },
    "quest": { ... },
    "galaxy": { ... },
    "rng": { ... },
    "multiplayer": { ... }
  }
}
```

## Секция Player (v3)

```json
{
  "type": "active",
  "playerId": "local_player",
  "name": "Ranger",
  "credits": 1000,
  "inventory": {
    "slots": {
      "uuid-1": {
        "id": "uuid-1",
        "templateId": "iron",
        "customName": null,
        "count": 10,
        "customStats": {},
        "durability": null
      },
      "uuid-2": {
        "id": "uuid-2",
        "templateId": "sword",
        "customName": "Excalibur",
        "count": 1,
        "customStats": {"damage": 15},
        "durability": 100
      }
    }
  },
  "reputation": {
    "pirates": -10,
    "alliance": 25
  },
  "ship": {
    "id": "uuid-3",
    "templateId": "freighter",
    "name": "Freighter",
    "hullHp": 200,
    "maxHullHp": 200,
    "shieldHp": 100,
    "maxShieldHp": 100,
    "fuel": 50.0,
    "maxFuel": 50.0,
    "cargoCapacity": 20,
    "speed": 8,
    "stats": {
      "power": 10
    }
  },
  "version": 5
}
```

### Поля PlayerState.Active

| Поле | Тип | Описание |
|------|-----|----------|
| `type` | String | "active" (discriminator) |
| `playerId` | String | Уникальный ID игрока |
| `name` | String | Имя персонажа |
| `credits` | Long | Кредиты |
| `inventory` | Object | Inventory (slots) |
| `reputation` | Map<String, Int> | Репутация по фракциям |
| `ship` | ShipInstance? | Корабль (null если нет) |
| `version` | Long | Версия состояния (инкремент при мутациях) |
| `locale` | String | Язык ("en", "ru") |

### Inventory (v2)

```json
{
  "slots": {
    "instanceId": {
      "id": "instanceId",
      "templateId": "templateId",
      "customName": String?,
      "count": Int,
      "customStats": {},
      "durability": Int?
    }
  }
}
```

**Важно:**
- Ключ — `instanceId` (UUID)
- `customName` — null если не задано
- `customStats` — всегда объект (не null)
- `durability` — null если не применимо

### ShipInstance (v3)

```json
{
  "id": "uuid",
  "templateId": "starter_ship",
  "name": "starter_ship",
  "hullHp": 100,
  "maxHullHp": 100,
  "shieldHp": 50,
  "maxShieldHp": 50,
  "fuel": 20.0,
  "maxFuel": 20.0,
  "cargoCapacity": 10,
  "speed": 5,
  "stats": {}
}
```

**Важно:**
- `fuel` и `maxFuel` — **Double** (не Int!)
- `hullHp`, `shieldHp` — **Int**
- `stats` — Map<String, Int>

## Миграции

### V1ToV2Migration

Конвертирует inventory из `Map<String, Int>` в `{"slots": {...}}`.

```json
// OLD (v1)
{
  "inventory": {
    "sword": 1,
    "potion": 3
  }
}

// NEW (v2)
{
  "inventory": {
    "slots": {
      "uuid-1": {
        "id": "uuid-1",
        "templateId": "sword",
        "count": 1,
        "customStats": {},
        "durability": null
      },
      "uuid-2": {
        "id": "uuid-2",
        "templateId": "potion",
        "count": 3,
        "customStats": {},
        "durability": null
      }
    }
  }
}
```

### V2ToV3Migration

Конвертирует `shipId: String` в `ship: ShipInstance?`.

```json
// OLD (v2)
{
  "shipId": "starter_ship"
}

// NEW (v3)
{
  "ship": {
    "id": "uuid",
    "templateId": "starter_ship",
    "name": "starter_ship",
    "hullHp": 100,
    "maxHullHp": 100,
    "shieldHp": 50,
    "maxShieldHp": 50,
    "fuel": 20.0,
    "maxFuel": 20.0,
    "cargoCapacity": 10,
    "speed": 5,
    "stats": {}
  }
}
```

**Важно:**
- Migrations работают через **JsonNode** (не знают про модели)
- ShipInstance создаётся с дефолтными значениями
- Реальные значения из ShipTemplate подтянутся при load в :app
- Migration idempotent: если `ship` уже есть — просто убирает `shipId`

## Atomic Writes

Save записывается атомарно:

1. Write to `.tmp` file
2. `Files.move(tmp, target, ATOMIC_MOVE)`
3. Fallback: plain `MOVE` для FAT32/exFAT
4. `.tmp` удаляется при ошибке

```kotlin
val tmp = saveDir.resolve("$slotName.tmp")
val target = saveDir.resolve("$slotName.json")

// Write
mapper.writeValue(tmp.toFile(), save)

// Atomic move
try {
    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE)
} catch (e: UnsupportedOperationException) {
    // FAT32/exFAT fallback
    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
}
```

## Секции

### Quest

```json
{
  "questId": "example",
  "state": "active",
  "currentLocation": "loc1",
  "parameters": {
    "has_key": false,
    "hp": 100
  },
  "visitedLocations": ["loc1"]
}
```

### Galaxy

```json
{
  "currentSystem": "sol",
  "currentPlanet": 0,
  "visitedSystems": ["sol"],
  "visitedPlanets": ["sol-0"]
}
```

### Rng

```json
{
  "seed": 1234567890
}
```

### Multiplayer

```json
{
  "state": {
    "type": "single"
  }
}
```

## Правила

1. **UTF-8 без BOM**
2. **JSON formatted** (pretty print)
3. **version** инкрементируется при каждой мутации PlayerState
4. **shipId** полностью удалён в v3
5. **inventory** всегда `{"slots": {...}}` с v2+
6. **stats** всегда объект (не null)
