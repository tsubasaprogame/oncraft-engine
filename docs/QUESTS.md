# Activities (квесты)

Единая система заданий OnCraft. Один JSON-файл в `content/activities/` описывает одну `Activity`. Старые QM/QMM и Mission API удалены.

Источники истины по схеме: `activity-model/.../Activity.kt`, `Step.kt`, `Choice.kt`, `Condition.kt`, `Action.kt`.

## 1. Минимальный пример

```json
{
  "id": "station_errand",
  "kind": "WORK",
  "title": "Station Errand",
  "description": "Report to the government office.",
  "source": "STATION",
  "giverFacilityId": "earth_market",
  "steps": [
    {
      "id": "report",
      "condition": {
        "type": "VISIT",
        "facilityId": "earth_government"
      },
      "sceneText": "The clerk is waiting for the report.",
      "onComplete": [
        { "type": "SET_FLAG", "key": "station_errand_done", "value": "true" }
      ]
    }
  ],
  "reward": {
    "credits": 250,
    "reputation": { "federation": 5 }
  },
  "repeatable": false,
  "version": 1
}
```

Обязательные поля `Activity`: `id`, `kind`, `title`, `steps`, `source`. `steps` не может быть пустым. Первый элемент списка — стартовый шаг.

### Типы и источники

- `kind`: `STORY`, `LORE`, `WORK`, `EVENT`;
- `source`: `DIALOGUE`, `STATION`, `PLANET`, `EVENT`.

Для `STATION` обычно задаются `giverFacilityId` и при необходимости `giverNpcId`. Для `PLANET` используется `planetId`, для `EVENT` — `eventKind` и при необходимости `eventFactionId`. Возврат к заказчику настраивается через `returnToGiver`, `turnInDialogueId`, `turnInFacilityId`, `turnInNpcId`.

## 2. Step и Choice

```json
{
  "id": "choose_answer",
  "day": 1,
  "phase": "MORNING",
  "sceneText": "Choose how to answer.",
  "condition": { "type": "CHOICE" },
  "choices": [
    {
      "id": "honest",
      "text": "Tell the truth",
      "nextStepId": "after_answer",
      "onComplete": [
        { "type": "SET_FLAG", "key": "honest", "value": "true" },
        { "type": "ADD_QUEST_STAT", "key": "stability", "amount": 2 }
      ]
    },
    {
      "id": "silent",
      "kind": "MOVE",
      "text": "Leave",
      "nextStepId": "after_answer"
    }
  ]
}
```

`choices` находится **внутри Step**, а не на верхнем уровне Activity.

| Поле Step | Назначение |
|---|---|
| `condition` | Как завершается шаг |
| `onComplete` | Действия при завершении шага |
| `choices` | Варианты игрока и их собственные действия |
| `nextStepId` | Следующий шаг; `null` без choices означает терминальный шаг |
| `day`, `phase`, `sceneText` | Время и текст сцены |
| `imageId` | ID из `content/images/manifest.json` |
| `locationId` | `system:<id>` или `facility:<id>`; для фактической проверки места используется `CHECK_LOCATION` |
| `objective` | Текст/тип цели только для UI, не игровая проверка |
| `nextCondition`, `nextOnFalse` | Условный автопереход после завершения шага |
| `input` | Числовой или строковый ввод игрока |
| `tickStats` | Изменения при первом входе в шаг |
| `minigame` | Ссылка на игру и действия `onWin`/`onLose`/`onAbort` |
| `sync`, `syncPolicy` | Контракт будущих coop-барьеров; одиночный режим сохраняет соло-паритет |

Для последствий конкретной кнопки используйте `Choice.onComplete`. `Choice.condition` — выражение `FinaleCondition`, ограничивающее доступность; `hideIfLocked` скрывает недоступный вариант. `kind: MOVE` относит выбор к зоне перемещения/времени, `AUTO` — к обычным действиям.

## 3. Condition: завершение шага

| Тип | Основные поля |
|---|---|
| `TALK_TO` | `npcId`, `dialogueId` |
| `KILL` | `factionId`, `count` |
| `VISIT` | `systemId`, `planetId` или `facilityId` |
| `DELIVER` | `itemId`, `count`, `facilityId` |
| `WAIT` | `ticks` — именно тики, не `days` |
| `CHOICE` | Игрок выбирает один из `choices` |
| `FLAG_NOT_SET` | `flag`; используется для пропуска уже пройденного обучения/шага |
| `STEP_VISITED` | `visitedStepId`, `visitedMin`, `visitedMax` |
| `CHECK_LOCATION` | `locationId`, например `facility:earth_bar` |

Пример ожидания:

```json
{ "type": "WAIT", "ticks": 90 }
```

## 4. Action: эффекты

| Тип | Поля и эффект |
|---|---|
| `GIVE_CREDITS` | `amount` |
| `GIVE_ITEM` | `itemId`, `count` |
| `ADD_REPUTATION` | `factionId`, `delta` |
| `UNLOCK_ACTIVITY` | `activityId` |
| `UNLOCK_FACILITY` | `facilityId` |
| `SET_FLAG` | `key`, `value`; глобальный `PlayerState.flags` |
| `PUBLISH_EVENT` | `eventType`, `payload` |
| `ADD_QUEST_STAT` | `key`, `amount`; числовый локальный стат Activity |
| `SET_QUEST_MODE` | `value` |
| `ROLL_QUEST_MODE` | Seeded d20: режим `lies` или `truth` |
| `STAT_ACTION` | `statId`, `multiplier`; d20-проверка |
| `SET_RESOURCE` | `resourceId`, `resourceAmount` |
| `ADD_RESOURCE` | `resourceId`, `amount` |
| `NO_SLEEP` | `threshold` |
| `ADVANCE_DAY` | `toDay`; `null` — следующий день |
| `ROLL_RANDOM` | `statId`, `rollMin`, `rollMax`, обязательный стабильный `rollId` |

Пример репутации — поле `delta`, не `value`:

```json
{ "type": "ADD_REPUTATION", "factionId": "federation", "delta": 5 }
```

## 5. Условные переходы и доступность выбора

`Step.nextCondition` и `Choice.condition` используют `FinaleCondition`, а не `Condition`. Это выражения с discriminator `type`: `FlagSet`, `FlagNotSet`, `StatAbove`, `StatBelow`, `StatBetween`, `TeamSumAtLeast`, `TeamSumAtLeastOffset`, `And`, `Or`, `Not`, `RandomChance`, `StepVisited`, `ItemHeld`, `StringEquals`, `SumOfStats`.

```json
{
  "id": "conditional_exit",
  "condition": { "type": "CHOICE" },
  "nextCondition": {
    "type": "StatAbove",
    "stat": "stability",
    "value": 10
  },
  "nextStepId": "stable_path",
  "nextOnFalse": "unstable_path",
  "choices": [
    { "id": "continue", "text": "Continue" }
  ]
}
```

`nextCondition` вычисляется после `onComplete`, поэтому видит только что установленные флаги и статы. Ложное условие без `nextOnFalse` оставляет шаг текущим.

## 6. Награды и состояние

```json
"reward": {
  "credits": 500,
  "items": [{ "itemId": "laser_mk1", "count": 1 }],
  "reputation": { "federation": 20 },
  "unlocks": ["next_facility"],
  "nextActivities": ["next_activity"]
}
```

- Глобальные флаги: `PlayerState.flags`.
- Числовые статы и ресурсы Activity: `ActiveActivity.questStats`.
- Строковый ввод: `ActiveActivity.stringStats`.
- Счётчики посещений: `visitedCounts`, а не author-controlled `questStats`.
- `inventorySources`: `quest`, `player`, `ship`. Мутируемый квестовый инвентарь — только `quest`; player/ship выступают read-only источниками для проверок.
- Префиксы `inventory.`, `applied.`, `check.` зарезервированы и не должны записываться авторскими действиями напрямую.

## 7. Текстовые голоса и configs

| Поле Activity | Тип JSON |
|---|---|
| `authorLines` | Object: ключ → текст |
| `customerLines` | Object: ключ → текст |
| `compilerLines` | **Array of strings** |
| `daySceneVariants` | Object: ключ → вариант сцены |
| `ambientEvents` | Object: phase → массив строк |
| `tips` | Array of strings |

Для author-line используется fallback:

```text
d{day}.{mode}.{flag}
→ d{day}.{mode}
→ d{day}.{flag}
→ d{day}.default
→ d{day}
```

`statConfigId` и `socialConfigId` ссылаются на конфиги из `content/stats/` и `content/social/`. d20-криты, ресурсы, социальные действия и финальные правила настраиваются данными, но вычисляются Kotlin-движками.

## 8. Проверка новой Activity

1. Проверить JSON и уникальность `id` Activity, Step и Choice.
2. Проверить все `nextStepId`, `nextOnFalse`, giver/turn-in references, item/faction/location IDs.
3. Убедиться, что терминальный шаг достижим и нет случайных orphan steps.
4. Перезапустить игру и прочитать сообщения `ContentValidator`.
5. Пройти каждую ветку в Compose или LWJGL UI, включая отказ/повтор и save/load.
6. Для seeded действий проверить воспроизводимость, не заменяя их на `Random.Default`.

Текущие validators проверяют placeholders, граф и mechanics, но не заменяют полное прохождение. В частности, не полагайтесь на автоматическую проверку каждого `imageId` и `locationId`.
