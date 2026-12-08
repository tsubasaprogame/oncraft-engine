# Prefab Format (v1)

Prefab — входной authoring-ассет редактора, а не `GameSave` и не runtime-состояние.
Он реализован в `:scene-model` (`org.oncraft.scene.prefab`) и версионируется
**отдельно** от `SceneDocument` и `SaveFormat`. После вставки в сцену prefab
превращается в обычные `SceneEntity`; ссылки на prefab в документе сцены нет.

## 1. Контейнер

`ScenePrefabFormat.CURRENT_VERSION = 1`, суффикс файла — `.prefab.json`.
Сериализация использует те же настройки Jackson, что и сцена (`SceneJson.mapper`):
неизвестные поля игнорируются, null не пишутся, ключи map сортируются, вывод с
отступами. Порядок задаёт `ScenePrefab.canonical()`.

```json
{
  "version": 1,
  "id": "wayfarer-outpost",
  "name": "Wayfarer Outpost",
  "description": "A small single-root outpost.",
  "metadata": {"author": "oncraft"},
  "tags": ["outpost", "prop-group"],
  "layers": ["default", "gameplay"],
  "rootEntityId": "outpost",
  "parameters": [
    {
      "name": "waterLevel",
      "label": "Pool level",
      "type": "FLOAT",
      "default": {"type": "FLOAT", "value": 26.0},
      "min": -20.0,
      "max": 80.0,
      "step": 0.5,
      "group": "Water",
      "description": "World-space pool level."
    }
  ],
  "bindings": [
    {
      "parameter": "waterLevel",
      "entityId": "outpost/pool",
      "componentId": "water",
      "property": "waterLevel"
    }
  ],
  "entities": [
    {
      "id": "outpost",
      "name": "Wayfarer Outpost",
      "parentId": null,
      "order": 0,
      "active": true,
      "layer": "default",
      "tags": ["prefab-root"],
      "transform": {
        "position": {"x": 0.0, "y": 0.0, "z": 0.0},
        "rotation": {"x": 0.0, "y": 0.0, "z": 0.0},
        "scale": {"x": 1.0, "y": 1.0, "z": 1.0}
      },
      "components": {},
      "assets": {},
      "metadata": {}
    }
  ]
}
```

### Сущности

Локальные id уникальны внутри prefab и хранятся плоским списком, как в
`SceneDocument`. `parentId` задаёт иерархию, `order` — порядок соседей.
`components`/`assets`/`metadata` имеют ту же форму, что у `SceneEntity`.

В v1 prefab **однокорневой**: `rootEntityId` обязателен для непустого prefab,
root не имеет локального родителя, а все остальные сущности обязаны быть его
потомками. Это делает вставку однозначной: insertion-transform применяется к
root, локальные transform потомков остаются относительными.

### Параметры и bindings

Параметр повторяет tagged-модель значения сцены (`ScenePropertyValue`):
`FLOAT`, `INT`, `BOOL`, `STRING`, `ENUM`, `VECTOR3`, `ASSET`. Дополнительно
задаются `default`, `min`/`max`/`step` и `enumValues`. Параметр без binding
разрешён: он остаётся authoring-метаданными и может быть подключён будущим UI.

`bindings` связывают параметр с локальной сущностью:

- `componentId == "transform"` и `property` = `position`/`rotation`/`scale`
  требует параметр `VECTOR3`;
- иначе `componentId` — id компонента, `property` — имя свойства. Для
  встроенных дескрипторов проверяются тип, writable и диапазон/enum; для
  неизвестных (плагинных) компонентов свойство должно быть уже сохранено в
  prefab, и его тег типа должен совпадать с параметром.

### Nested prefabs

Поле `nestedPrefabs` зарезервировано на будущее. В v1 любой непустой список
отклоняется кодом `NESTED_PREFABS_UNSUPPORTED`: вложенность и циклы не
поддерживаются осознанно.

## 2. Версии

`PrefabMigrator` работает так же, как `SceneMigrator`:

- `version > current` → `Prefab is from future version: N (current: 1)`;
- старая версия без шага миграции → `No prefab migration from version N to N+1`;
- production-миграций нет, v1 — первый формат.

Добавление необязательного поля с default обратно совместимо. Изменение смысла
поля требует новой версии и `PrefabMigration`.

## 3. Проверки

`PrefabValidator` проверяет prefab без целевой сцены:

| Код | Условие |
|---|---|
| `BLANK_PREFAB_ID` | пустой id |
| `BLANK_LOCAL_ENTITY_ID` / `DUPLICATE_LOCAL_ENTITY_ID` | пустой/повторный локальный id |
| `MISSING_LOCAL_PARENT` | `parentId` не найден |
| `LOCAL_PARENT_CYCLE` | цикл локальных родителей |
| `MISSING_ROOT` | нет/не найден `rootEntityId` |
| `ROOT_HAS_PARENT` | у root есть локальный родитель |
| `ORPHAN_ENTITY` | сущность вне поддерева root |
| `NON_FINITE_TRANSFORM` | NaN/inf в transform |
| `INVALID_PROPERTY_VALUE` | payload не соответствует тегу |
| `BLANK_ASSET_REF` / `DANGLING_ASSET_REF` | пустая/неразрешимая asset-ссылка |
| `BLANK_PARAMETER_NAME` / `DUPLICATE_PARAMETER_NAME` | имя параметра |
| `INVALID_PARAMETER_DEFAULT` | default не соответствует типу/диапазону/enum |
| `INVALID_PARAMETER_RANGE` | min > max или step ≤ 0 |
| `INVALID_PARAMETER_ENUM` | ENUM без значений |
| `UNKNOWN_BINDING_*` | параметр/сущность/компонент/свойство не найдены |
| `READ_ONLY_BINDING_PROPERTY` | binding в derived read-only свойство |
| `BINDING_TYPE_MISMATCH` | тип параметра не совпадает с целью |
| `NESTED_PREFABS_UNSUPPORTED` | непустой `nestedPrefabs` |

Asset-ссылки проверяются только при переданном `SceneAssetIndex`; без индекса
отклоняются только пустые ссылки. Bundled prefab редактора содержит ссылку
`props/rock_albedo.png`; она не проверяется, пока редактор не подключит
файловый индекс.

## 4. Инстанцирование

`PrefabInstantiator.instantiate(document, prefab, spec, assets)` возвращает
`PrefabInstantiationOutcome.Instantiated` или `Rejected`.

Правила:

1. `instanceId` не пустой. Глобальный id: `SceneIds.slug(instanceId) + "/" + localId`.
   Никаких хэшей, `Random` или времени.
2. Все глобальные id обязаны отсутствовать в документе и не повторяться.
   Иначе `INSTANCE_ID_COLLISION`.
3. Root переподвешивается к `spec.parentId` (или к корню сцены) и получает
   `order = spec.order`. Остальные сущности сохраняют локальный `order`, а
   `parentId` ремапится на глобальные id.
4. Insertion-transform компонуется с transform root покомпонентно:
   `position` и Euler-`rotation` складываются, `scale` перемножается. Это
   документированное ограничение: полноценная матричная композиция не
   выполняется.
5. Приоритет значений: prefab default → `spec.parameterValues` → bindings →
   `spec.overrides` (последний выигрывает). Явный override заменяет канал целиком.
6. Значения встроенных дескрипторов нормализуются: значение, равное default,
   не сохраняется в компоненте.
7. Итоговый документ проверяется `SceneValidator`; ошибки возвращаются как
   `DOCUMENT_INVALID` и не публикуются.

`PrefabIds.entityId(instanceId, localId)` — единственная функция построения
глобального id; редактор использует её для выбора root после вставки.

## 5. Редактор

- В нижнем доке есть секция `PREFABS`: список bundled-prefab, поле instance id
  с детерминированным свободным именем и кнопка `Insert`. Редактор вставляет
  под существующую папку `entities`, если она есть, иначе в корень сцены;
  порядок — следующий свободный среди соседей.
- Вставка — одна команда `SceneEditCommand.InsertPrefab` в
  `SceneEditSession`: undo/redo, dirty-флаг и атомарное сохранение работают как
  для остальных правок.
- DEMO/LIVE и read-only bundled scene отключают Insert и показывают причину.
  Сессия всё равно отклоняет команду с `READ_ONLY_DOCUMENT`.
- Bundle: `editor/src/main/resources/prefabs/wayfarer-outpost.prefab.json`
  (`BundledPrefabs`). Сломанный ресурс не роняет редактор, а попадает в
  диагностику библиотеки.

## 6. Ограничения текущего среза

- Nested prefabs отклоняются; нет prefab-композиции и переопределений на уровне
  экземпляра в UI (только API `PrefabOverride`).
- Insertion-transform компонуется покомпонентно, без матриц и pivot.
- Нет live GPU viewport и предпросмотра prefab; вставка видна в дереве и
  инспекторе.
- Нет редактирования параметров prefab в UI и нет сохранения prefab из
  редактора.
- `SceneDocument` v1, `GameSave`, replay, render schema, Rust и protocol не
  менялись.
