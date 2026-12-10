# Save Format

В проекте есть **два разных формата**: обычный секционный `GameSave` и replay-autosave. У обоих текущая версия — **1**, но структуры и назначение различаются.

## 1. Обычный GameSave

Реализация: `:save-model`. Каталог задаётся `oncraft.saves.dir`, по умолчанию используется `saves`.

`SaveFormat.CURRENT_VERSION = 1`.

```json
{
  "formatVersion": 1,
  "savedAt": "2026-11-02T12:00:00Z",
  "playerName": "Ranger",
  "metadata": {
    "playerName": "Ranger",
    "gameVersion": "0.5.0",
    "playtimeSeconds": 0,
    "questTitle": null,
    "location": null,
    "fileSizeBytes": 0
  },
  "sections": {
    "player": {},
    "galaxy": {},
    "rng": {},
    "multiplayer": {},
    "instances": {},
    "market": {
      "earth_market": {
        "laser_mk1": 3,
        "food": 20
      }
    }
  }
}
```

Пустые объекты выше — только схема контейнера. Содержимое секций создают зарегистрированные `SaveSection` и оно меняется вместе с доменными моделями.

### Секции

| ID | Владелец | Что сохраняется |
|---|---|---|
| `player` | `PlayerSaveSection` | `PlayerState.Active`: кредиты, инвентарь, корабль, репутация, флаги, Activity state и связанные данные |
| `galaxy` | `GalaxySaveSection` | Состояние галактики и путешествий |
| `rng` | `RngSaveSection` | `gameSeed` |
| `multiplayer` | `MultiplayerSaveSection` | Состояние `MultiplayerEngine`, включая offline-режим |
| `instances` | `InstanceSaveSection` | Persistent NPC instances и их расположение |
| `market` | `MarketSaveSection` | Конечные остатки предложений по `facilityId` и `templateId`; бесконечные остатки (`stock = null`) не сериализуются |

Секция `market` необязательна: save без неё остаётся корректным **v1**, новых миграций не требуется. При восстановлении отрицательные остатки отклоняются. Отсутствующая секция или отдельная запись оставляет остаток из загруженного контента; неизвестные рынки и предложения не создаются.

Отдельных секций `quest`, `mission` и `settings` в текущем production bootstrap нет. Activity progress входит в `player`. Настройки приложения хранятся отдельно через `SettingsStore`.

### PlayerState и версии

`GameSave.formatVersion` — версия **контейнера сохранения**. `PlayerState.Active.version` — счётчик изменений player state. Это разные значения; их нельзя сравнивать или мигрировать вместе.

## 2. Проверка версии и миграции

Production создаёт:

```kotlin
SaveMigrator(
    migrations = emptyList(),
    currentVersion = SaveFormat.CURRENT_VERSION,
)
```

То есть сейчас поддерживается только формат v1. Зарегистрированных миграций v1→v2→v3→v4 нет; старые описания таких миграций относятся к истории и не описывают текущий код.

При загрузке `GameSaveService`:

1. читает JSON как `GameSave`;
2. передаёт его в `SaveMigrator`;
3. принимает v1 без изменений;
4. отклоняет файл с версией выше поддерживаемой как save from future version;
5. для более старой версии потребовал бы соответствующую `SaveMigration`, которой сейчас нет.

При несовместимом изменении формата нужно в одном изменении:

- поднять `SaveFormat.CURRENT_VERSION`;
- добавить последовательную миграцию от предыдущей версии;
- зарегистрировать её в production bootstrap;
- проверить загрузку реального старого файла и save/load round-trip.

Добавление необязательного JSON-поля с default обычно обратно совместимо, но не заменяет миграцию при переименовании, удалении или изменении смысла данных.

## 3. Атомарная запись

Для слота `<slot>`:

1. JSON записывается в `<slot>.json.tmp`;
2. выполняется `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`;
3. если atomic move не поддерживается, используется `REPLACE_EXISTING`;
4. при ошибке временный файл удаляется, наружу возвращается `Result.Failure`.

`listSaves()` и `listSavesWithInfo()` не включают `player.json` в список пользовательских слотов. Неизвестные JSON-поля игнорируются Jackson; это не отменяет проверку `formatVersion`.

## 4. Replay-autosave

Реализация: `:replay-model`, `AutoSave` и `AutoSaveService`. Это не слот `GameSave`, а снапшот для воспроизведения команд.

`AutoSave.CURRENT_FORMAT_VERSION = 1`.

```json
{
  "formatVersion": 1,
  "tick": 12345,
  "seed": 42,
  "systemId": "sol",
  "systemState": "{ ...JSON as a string... }",
  "playerState": "{ ...JSON as a string... }",
  "createdAtUtc": "2026-11-02T12:00:00Z"
}
```

| Файл | Назначение |
|---|---|
| `autosave.json` | Текущий снапшот системы и игрока |
| `autosave.json.bak` | Предыдущий снапшот для fallback при повреждении основного |
| `commands.json` | Append-only лог команд после снапшота |

`systemState` и `playerState` — именно строки с сериализованным JSON, не вложенные объекты в схеме `AutoSave`.

Autosave также использует временный файл и atomic replace. Перед заменой текущего снапшота прежний перемещается в `.bak`. При ошибке чтения основного файла сервис пытается прочитать backup; файл с более новой версией отклоняется. Ошибки записи/чтения не должны ронять игровую сессию.

## 5. Правила при изменении моделей

- Все сериализуемые поля имеют явные Jackson-имена и безопасные defaults там, где это возможно.
- Computed properties помечаются `@get:JsonIgnore`.
- Не смешивать версии `GameSave`, `AutoSave` и `PlayerState`.
- Не объявлять миграцию реализованной, пока она не зарегистрирована в production и не проверена на файле прежней версии.
- После изменения сериализуемых data classes запускать соответствующие тесты с `--rerun-tasks`.
