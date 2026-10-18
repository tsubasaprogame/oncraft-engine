# Activities (Quests)

## Формат JSON

Квесты хранятся в JSON-файлах с расширением `.json` в `content/activities/`.

### Структура

```json
{
  "id": "corelib",
  "name": "Corelib Quest",
  "kind": "MAIN",
  "description": "A 5-day narrative quest with 7 endings",
  "steps": [
    {
      "id": "step_1",
      "condition": { "type": "TALK_TO", "npcId": "barkeeper" },
      "action": { "type": "GIVE_CREDITS", "amount": 100 },
      "day": 1,
      "sceneText": "You meet the barkeeper at dawn..."
    }
  ],
  "choices": [
    {
      "id": "choice_1",
      "text": "Help the barkeeper",
      "nextStepId": "step_2",
      "onComplete": [
        { "type": "SET_FLAG", "flag": "helped_barkeeper" }
      ]
    }
  ],
  "authorLines": {
    "d1.default": "Day 1: The barkeeper looks tired.",
    "d1.helped": "Day 1: You helped the barkeeper."
  },
  "customerLines": {
    "d1.default": "Day 1: The customer sends word.",
    "d1.honest": "Day 1: The customer trusts you."
  },
  "compilerLines": {
    "d3.pool1": "Day 3: Compiler note #1",
    "d3.pool2": "Day 3: Compiler note #2"
  },
  "statConfigId": "corelib",
  "socialConfigId": "corelib",
  "giverFacilityId": "earth_bar",
  "giverNpcId": "barkeeper",
  "returnToGiver": true
}
```

### Поля Activity

| Поле | Тип | Обязательный | Описание |
|------|-----|-------------|----------|
| `id` | String | Да | Уникальный ID активности |
| `name` | String | Да | Название активности |
| `kind` | String | Да | Тип: MAIN, SIDE, EVENT |
| `steps` | List<Step> | Да | Список шагов |
| `choices` | List<Choice> | Нет | Варианты выбора |
| `authorLines` | Map<String, String> | Нет | Тексты автора [author] |
| `customerLines` | Map<String, String> | Нет | Тексты заказчика [customer] |
| `compilerLines` | Map<String, String> | Нет | Тексты компилятора [compiler] |
| `statConfigId` | String? | Нет | ID конфига статов |
| `socialConfigId` | String? | Нет | ID конфига социалки |

### Поля Step

| Поле | Тип | Обязательный | Описание |
|------|-----|-------------|----------|
| `id` | String | Да | Уникальный ID шага |
| `condition` | Condition | Да | Условие выполнения |
| `action` | Action | Нет | Действие при выполнении |
| `day` | Int | Нет | День (для author-line) |
| `sceneText` | String? | Нет | Текст сцены (заменяет describeCondition) |

### Поля Condition

| Поле | Тип | Обязательный | Описание |
|------|-----|-------------|----------|
| `type` | String | Да | Тип: TALK_TO, KILL, VISIT, WAIT, DELIVER, CHOICE |
| `npcId` | String? | Нет | ID NPC (для TALK_TO) |
| `systemId` | String? | Нет | ID системы (для VISIT) |
| `days` | Int? | Нет | Количество дней (для WAIT) |

### Поля Action

| Поле | Тип | Обязательный | Описание |
|------|-----|-------------|----------|
| `type` | String | Да | Тип: GIVE_CREDITS, GIVE_ITEM, ADD_REPUTATION, SET_FLAG, PUBLISH_EVENT, ADD_QUEST_STAT |
| `amount` | Int? | Нет | Количество (для GIVE_CREDITS) |
| `flag` | String? | Нет | Флаг (для SET_FLAG) |
| `stat` | String? | Нет | Стат (для ADD_QUEST_STAT) |

## Условия (Conditions)

Условия определяют, когда шаг считается выполненным.

### Доступные типы

| Тип | Описание |
|-----|----------|
| `TALK_TO` | Поговорить с NPC |
| `KILL` | Убить цель |
| `VISIT` | Посетить систему/планету |
| `WAIT` | Подождать N дней |
| `DELIVER` | Доставить предмет |
| `CHOICE` | Сделать выбор |

### Примеры

```json
"condition": { "type": "TALK_TO", "npcId": "barkeeper" }
"condition": { "type": "VISIT", "systemId": "sol" }
"condition": { "type": "WAIT", "days": 3 }
```

## Действия (Actions)

Действия выполняются при выполнении шага или выборе варианта.

### Встроенные действия

| Действие | Описание |
|----------|----------|
| `GIVE_CREDITS` | Дать кредиты |
| `GIVE_ITEM` | Дать предмет |
| `ADD_REPUTATION` | Добавить репутацию |
| `SET_FLAG` | Установить флаг |
| `PUBLISH_EVENT` | Опубликовать событие |
| `ADD_QUEST_STAT` | Добавить стат квеста |
| `UNLOCK_ACTIVITY` | Разблокировать активность |
| `UNLOCK_FACILITY` | Разблокировать заведение |
| `SET_QUEST_MODE` | Установить режим квеста |

### Примеры

```json
"action": { "type": "GIVE_CREDITS", "amount": 100 }
"action": { "type": "SET_FLAG", "flag": "helped_barkeeper" }
"action": { "type": "ADD_REPUTATION", "factionId": "corpo", "value": 5 }
```

## Выбор (Choice)

Выборы позволяют игроку сделать выбор с последствиями.

```json
{
  "id": "choice_1",
  "text": "Help the barkeeper",
  "nextStepId": "step_2",
  "onComplete": [
    { "type": "SET_FLAG", "flag": "helped_barkeeper" },
    { "type": "ADD_REPUTATION", "factionId": "corpo", "value": 5 }
  ]
}
```

**Важно:** `onComplete` — единственный источник действий для кнопки. НЕ `step.onComplete`.

## Статы (TD-117)

### d20 Rolls

```
STAT_ACTION: d20 + модификатор
- Криты: 19-20 (двойной эффект)
- Обычные: 3-18
- Фейлы: 1-2 (штрафы)
```

### Ресурсы

| Ресурс | Описание | Лимит |
|--------|----------|-------|
| `energy` | Энергия (расходуется при действиях) | 0..100 |
| `burnout` | Выгорание (🔥) | 0..200 |
| `stability` | Стабильность (для NO_SLEEP) | 0..100 |

### NO_SLEEP (Ролл Стабильности)

- **Успех:** 30 энергии, +25🔥
- **Провал:** 60 энергии, 0🔥

## Социалка (TD-116)

### Действия

| Действие | Эффект | Риск |
|----------|--------|------|
| `help` | +15 цели | Нет |
| `lie` | +5 себе | caught_lying |
| `steal` | -10..+15 вилка | caught_stealing |
| `silent` | Нет эффекта | Нет |
| `witness` | Свидетель действия | Нет |

### Боты

3 бота: `k0s`, `mur1`, `gr1m`.
Пассивный рост статов каждый день (чтобы игрок не тащил их в одиночку).

## Финалы (TD-121)

7 финалов с приоритетом:

1. **Сгорел** — burnout > 100 (принудительный)
2. **Свой** — own ending
3. **Вместе** — together ending
4. **С трещиной** — crack ending
5. **Почти** — almost ending
6. **Провал по предмету** — item failure
7. **Мёртвый движок** — dead engine

Приоритет строго задан в `FinaleResolver`.

## Author Lines (TD-22)

### 3 голоса

| Голос | Цвет | Описание |
|-------|------|----------|
| `[author]` | #78909C (серый) | Автор комментирует выбор |
| `[customer]` | #80CBC4 (бирюзовый) | Заказчик реагирует |
| `[compiler]` | #7E57C2 (фиолетовый) | Компилятор даёт заметки |

### Fallback chain

```
d{day}.{mode}.{flag}
→ d{day}.{mode}
→ d{day}.{flag}
→ d{day}.default
→ d{day}
```

### extractFlag

Сканирует предыдущие дни для моральных флагов (honest/lied/silent).

## Цикл дня

```
Утро (действие)
  → Социалка (1 раз)
  → Сон (или NO_SLEEP ролл)
  → Ночной лор
  → Следующий день
```

## Пример квеста

```json
{
  "id": "corelib",
  "name": "Corelib Quest",
  "steps": [
    {
      "id": "day1_morning",
      "condition": { "type": "TALK_TO", "npcId": "barkeeper" },
      "action": { "type": "ADD_QUEST_STAT", "stat": "progress", "value": 1 },
      "day": 1,
      "sceneText": "Day 1: You meet the barkeeper at dawn..."
    }
  ],
  "choices": [
    {
      "id": "choice_help",
      "text": "Help the barkeeper",
      "nextStepId": "day2_morning",
      "onComplete": [
        { "type": "SET_FLAG", "flag": "helped_barkeeper" },
        { "type": "ADD_REPUTATION", "factionId": "corpo", "value": 5 }
      ]
    }
  ],
  "authorLines": {
    "d1.default": "Day 1: The barkeeper looks tired.",
    "d1.helped": "Day 1: You helped the barkeeper."
  }
}
```

## Tips

1. **Условия** проверяются перед показом шага
2. **Действия** выполняются при выполнении шага
3. **Choice.onComplete** — единственный источник действий для кнопки
4. **Флаги** хранятся в `questStats` (не в PlayerState.flags)
5. **Выгорание** ограничено сверху (200), чтобы кап не съедал дельты
6. **Мультиклики** блокируются через `isProcessing` в Compose
7. **Принудительный финал** по выгоранию (>100) перехватывается синхронно в `Main.kt`
