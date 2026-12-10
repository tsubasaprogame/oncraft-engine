# Scene Format (v1)

Формат сцены — входной ассет редактора, а не runtime-состояние. Он реализован в
`:scene-model` (`org.oncraft.scene.model`) и **не является** `GameSave`:
`SaveFormat.CURRENT_VERSION` и `SceneFormat.CURRENT_VERSION` версионируются
независимо, лежат в разных файлах и не мигрируют друг в друга.

## 1. Контейнер

`SceneFormat.CURRENT_VERSION = 1`, рекомендуемый суффикс файла — `.scene.json`.
Сериализация — Jackson (`SceneJson.mapper`): неизвестные поля игнорируются,
null-поля не пишутся, ключи map сортируются, вывод с отступами. Порядок
сущностей задаёт `SceneDocument.canonical()`.

```json
{
  "version": 1,
  "id": "verdant-basin",
  "name": "Verdant Basin",
  "metadata": {
    "description": "Rolling hills and a lake.",
    "author": "oncraft",
    "tags": ["demo", "outdoor"],
    "custom": {"a": "1"},
    "playerStartEntityId": "entities/player-start"
  },
  "entities": [
    {
      "id": "world",
      "name": "World",
      "parentId": null,
      "order": 0,
      "active": true,
      "layer": "default",
      "tags": ["root"],
      "transform": {
        "position": {"x": 0.0, "y": 0.0, "z": 0.0},
        "rotation": {"x": 0.0, "y": 0.0, "z": 0.0},
        "scale": {"x": 1.0, "y": 1.0, "z": 1.0}
      },
      "components": {
        "terrain": {
          "enabled": true,
          "properties": {
            "worldSizeMeters": {"type": "FLOAT", "value": 16384.0},
            "chunksX": {"type": "INT", "value": 64}
          }
        }
      },
      "assets": {
        "albedo": {"custom": "terrain/grass.png", "standard": "default_grass"}
      },
      "metadata": {"editor": "test"}
    }
  ]
}
```

### Сущности

Сущности хранятся **плоским списком**, а не вложенным деревом: `parentId`
задаёт иерархию, `order` — порядок соседей. Дерево для UI строит
`SceneDocument.childrenOf(parentId)`; runtime может использовать своё
представление. Дубли `id`, ссылки на отсутствующего родителя и циклы
отклоняются загрузчиком.

`SceneIds.deterministic(name, ordinal, parentId)` даёт стабильный id без
хэшей и `Random`: одинаковое имя и индекс всегда дают одинаковый id.

### Компоненты и значения

Ключ в `components` — id компонента из reflection-реестра (`terrain`, `water`,
`vegetation`, `lighting`, `sky`, `transform`). В документе хранятся только
значения, отличающиеся от дефолта; отсутствующее свойство инспектор читает из
дескриптора.

Каждое значение имеет явный тег:

| `type` | payload |
|---|---|
| `FLOAT` | JSON number |
| `INT` | целое JSON number |
| `BOOL` | JSON boolean |
| `STRING` | JSON string |
| `ENUM` | JSON string из `enumValues` дескриптора |
| `VECTOR3` | `{"x": number, "y": number, "z": number}` |
| `ASSET` | `{"custom": string?, "standard": string?}` |

## 2. Версии и миграции

`SceneMigrator` получает сырой `ObjectNode` и применяет шаги
`vN -> vN+1 -> ... -> current`.

- файл с `version > current` отклоняется: `Scene is from future version: N`;
- файл со старой версией без зарегистрированного шага отклоняется:
  `No scene migration from version N to N+1`;
- production-миграций пока нет, потому что v1 — первый формат;
- `save` не пишет документ с будущей версией и всегда сохраняет текущую
  версию контейнера.

Добавление необязательного поля с default обратно совместимо. Переименование
или изменение смысла поля требует новой версии и `SceneMigration`.

## 3. Загрузка, сохранение и проверки

`SceneDocumentService`:

- `encode(document)` — канонический JSON;
- `decode(json, assets?)` — parse → migrate → канонизация → валидация;
- `load(path, assets?)` — чтение UTF-8 файла;
- `save(path, document, assets?)` — валидация, запись в `<name>.tmp`,
  `ATOMIC_MOVE + REPLACE_EXISTING`, fallback на `REPLACE_EXISTING`; при ошибке
  временный файл удаляется.

Проверяются:

| Код | Условие |
|---|---|
| `BLANK_DOCUMENT_ID` | пустой id документа |
| `BLANK_ENTITY_ID` | пустой id сущности |
| `DUPLICATE_ENTITY_ID` | повтор id |
| `MISSING_PARENT` | `parentId` не найден |
| `PARENT_CYCLE` | цикл в родителях |
| `MISSING_PLAYER_START` | `metadata.playerStartEntityId` не найден |
| `NON_FINITE_TRANSFORM` | NaN/inf в transform |
| `INVALID_PROPERTY_VALUE` | payload не соответствует тегу типа |
| `BLANK_ASSET_REF` | asset ref без `custom` и `standard` |
| `DANGLING_ASSET_REF` | asset не найден в переданном `SceneAssetIndex` |

Проверка asset-ссылок возможна только при наличии индекса:
`FilesystemSceneAssetIndex(root)` или тестовый `SceneAssetIndex { ... }`.
Без индекса проверяются только пустые ссылки.

## 4. Reflection / inspector API

Дескрипторы лежат в `org.oncraft.scene.reflection` и заданы явно (тот же
контракт позже может генерировать KSP). Runtime reflection не используется.

`SceneReflectionRegistry`:

- `components()` — компоненты в порядке объявления;
- `component(id)` / `property(componentId, name)`;
- `inspectorFields(componentId)` — плоские `InspectorField`;
- `groups(componentId)` — группы полей в порядке объявления;
- `defaults(componentId)` / `defaultValue(componentId, name)`.

`ScenePropertyDescriptor` содержит `name`, `type`, `defaultValue`, `min`, `max`,
`step`, `enumValues`, `readable`, `writable`, `group`, `label`, `unit` и
`description`. `SceneInspector` — фасад для редактора: `fields`, `groups`,
`currentValue` (сохранённое значение или default), включая `transform`.

Встроенные дескрипторы: `transform`, `terrain`, `water`, `vegetation`,
`lighting`, `sky`. Их defaults и диапазоны повторяют текущие настройки
Rust-рендера (`TerrainConfig`, `WaterSettings`, `VegetationSettings`,
`AtmosphereSettings`, `CsmSettings`, `HdrPostSettings`, `SkyProfile`).

## 5. Ограничения текущего среза

- Нет KSP-генерации дескрипторов; реестр заполняется вручную.
- Нет проверки типов неизвестных компонентов: плагины могут добавлять свои
  компоненты, валидатор проверяет только форму значений.
- Нет asset-зависимостей, LOD/импорта и hot reload.
- `GameSave` v1, replay, render schema и Rust-рендер не менялись.

Prefab — отдельный authoring-формат (`ScenePrefab` v1), который версионируется
независимо от `SceneDocument`. Схема, правила инстанцирования и ограничения
описаны в [PREFAB_FORMAT.md](PREFAB_FORMAT.md). Вставка prefab создаёт обычные
сущности сцены и не добавляет в документ ссылку на prefab.

Следующий шаг: экран/панель переопределений параметров prefab для экземпляра
(`PrefabOverride` уже поддержан API) либо live GPU viewport редактора.
