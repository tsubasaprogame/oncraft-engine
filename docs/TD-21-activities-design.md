# TD-21 — Activities: design note

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `ActivityEngine`, `ActivitySlices`, `QuestActivityScreen.kt`; UX-слой сделан (в документе было «не сделан»). 59 тестов в `:activity-engine`.

**Дата:** 2026-09-30
**Статус:** MVP работает (v8.0). UX-слой не сделан.
**Образец:** КР2 + Скайрим (журнал + HUD).

---

## 1. Что работает (MVP, 2026-09-30)

| Компонент | Статус |
|---|---|
| Activity (model) | ✅ |
| Step + Condition + Action + Choice + Reward | ✅ |
| ActivityEngine (stateless) | ✅ |
| ActivitySlices (actor) | ✅ |
| ActivityRegistry + FileActivitySource | ✅ |
| TasksScreen (журнал) | ✅ |
| ActivityDetailScreen | ✅ |
| accept / abandon / progress / chooseStep | ✅ |
| Все 6 condition-types | ✅ |
| Sources: STATION, DIALOGUE | ✅ |
| Save persist | ✅ |
| 91 событие в :event-model | ✅ |

---

## 2. Модель

### 2.1 Activity

```kotlin
data class Activity(
    val id: String,
    val kind: ActivityKind,        // STORY, LORE, WORK, EVENT
    val title: String,
    val description: String,
    val steps: List<Step>,
    val reward: Reward,
    val source: ActivitySource,    // DIALOGUE, STATION, PLANET, EVENT
    val repeatable: Boolean,
    val version: Int,
    val tags: List<String>,
    val giverFacilityId: String?,  // для STATION
    val giverNpcId: String?,
    val returnToGiver: Boolean = false,
    val turnInDialogueId: String?,
    val turnInFacilityId: String?,
    val authorLines: Map<String, String> = emptyMap(),  // TD-22-quest-corelib
)
```

### 2.2 Step

```kotlin
data class Step(
    val id: String,
    val condition: Condition,
    val onComplete: List<Action>,
    val choices: List<Choice>,     // для ветвлений
    val nextStepId: String?,       // null = terminal
    val day: Int = 0,              // TD-22: for author-line
    val sceneText: String? = null, // TD-22: replaces describeCondition
)
```

### 2.3 Choice (TD-21 + TD-22)

```kotlin
data class Choice(
    val id: String,
    val text: String,
    val nextStepId: String?,
    val onComplete: List<Action> = emptyList(),  // TD-22: SET_FLAG для author-line
)
```

### 2.3 Condition (enum + опциональные поля)

| Type     | Поля                                    | Триггер                                                |
|----------|------------------------------------------|--------------------------------------------------------|
| TALK_TO  | npcId, dialogueId                        | DialogueCompletedEvent                                 |
| KILL     | factionId, count                         | ShipKilledEvent                                        |
| VISIT    | systemId, planetId, facilityId           | SystemJumpedEvent / LandingCompletedEvent / FacilityEnteredEvent |
| DELIVER  | itemId, count, facilityId                | FacilityEnteredEvent + ItemChecker                     |
| WAIT     | ticks                                    | TimeHourPassedEvent                                    |
| CHOICE   | (только type)                            | chooseStep через UI                                    |

### 2.4 Action (enum + опциональные поля)

| Type               | Реализация     | Примечание |
|--------------------|----------------|------------|
| GIVE_CREDITS       | ✅             |            |
| GIVE_ITEM          | ✅             |            |
| ADD_REPUTATION     | ✅             |            |
| UNLOCK_ACTIVITY    | 🟡 заглушка    |            |
| UNLOCK_FACILITY    | 🟡 заглушка    |            |
| SET_FLAG           | 🟡 заглушка    | key, value |
| PUBLISH_EVENT      | 🟡 заглушка    | eventType, payload |
| ADD_QUEST_STAT     | ✅ (engine)    | TD-22: key, amount (delta) → ActivityState.questStats |
| SET_QUEST_MODE     | ✅ (engine)    | TD-22: value (mode) → ActivityState.questMode |

### 2.5 Reward

credits, items, reputation — ✅ применяются.

unlocks, nextActivities — 🟡 модель есть, логика не сделана.

---

## 3. Источники (Sources)

| Source   | Как выдаётся                                | Статус   |
|----------|----------------------------------------------|----------|
| STATION  | Доска в facility, giverFacilityId матч       | ✅       |
| DIALOGUE | NPC в диалоге (barkeeper_greeting)           | ✅       |
| PLANET   | При посадке на планету                       | 🟡 модель |
| EVENT    | Из мира (WorldEventOccurred)                 | 🟡 модель |

### 3.1 Условия доступности (availability)

**Отличие от progress:**
- **Progress conditions** — что делать ВНУТРИ квеста (KILL, VISIT, TALK_TO).
- **Availability conditions** — при каких обстоятельствах квест ВИДЕН игроку.

**Три уровня доступности:**

1. **Где** (location): система / планета / facility / тип facility.
2. **Когда** (trigger): диалог / landing / facility entered / world event / арест.
3. **При каких условиях** (guard): репутация, флаги, параметры, HP.

**Модель:**

```kotlin
data class Activity(
    // ... существующие поля
    val availability: Availability? = null,
)

data class Availability(
    // Где
    val systems: List<String> = emptyList(),        // ["sol"] или ["*"] = любой
    val planets: List<String> = emptyList(),
    val facilities: List<String> = emptyList(),     // точные id
    val facilityTypes: List<String> = emptyList(),  // SPACEPORT, BAR, GOVERNMENT

    // Когда
    val trigger: AvailabilityTrigger = AvailabilityTrigger.ON_ENTER,
)

enum class AvailabilityTrigger {
    ON_ENTER,      // при входе в facility / посадке на планету
    ON_DIALOGUE,   // в диалоге с NPC
    ON_WORLD_EVENT,// при WorldEventOccurred
    ON_CHECK,      // периодически (например, каждый игровой час)
    MANUAL,        // модер сам активирует через Action
}
```

**Пример — доступность по типу facility:**

```json
{
  "id": "pirate_intel",
  "source": "STATION",
  "availability": {
    "facilityTypes": ["BAR", "GOVERNMENT"],
    "trigger": "ON_ENTER"
  },
  "steps": [ ... ]
}
```

**Пример — доступность по системе:**

```json
{
  "id": "deep_space_rescue",
  "source": "PLANET",
  "availability": {
    "systems": ["deep_space_7"],
    "trigger": "ON_ENTER"
  }
}
```

**Пример — доступность по репутации:**

```json
{
  "id": "elite_mission",
  "source": "STATION",
  "availability": {
    "facilityTypes": ["GOVERNMENT"],
    "trigger": "ON_CHECK",
    "guards": [
      { "type": "REPUTATION_GTE", "factionId": "earth_gov", "value": 50 }
    ]
  }
}
```

**Модель guard-условий:**

```kotlin
sealed interface AvailabilityGuard {
    data class ReputationGTE(val factionId: String, val value: Int) : AvailabilityGuard
    data class ParamGTE(val paramId: String, val value: Number) : AvailabilityGuard
    data class ParamExists(val paramId: String) : AvailabilityGuard
    data class FlagSet(val flagId: String) : AvailabilityGuard
}
```

**Проверка доступности:**

```kotlin
fun Availability.matches(
    currentSystem: String,
    currentPlanet: String?,
    currentFacility: Facility?,
    playerState: PlayerState,
    activityState: ActivityState,
): Boolean {
    // 1. Location check
    if (systems.isNotEmpty() && systems != listOf("*") && systems.none { it == currentSystem })
        return false
    if (planets.isNotEmpty() && planets.none { it == currentPlanet })
        return false
    if (facilities.isNotEmpty() && currentFacility?.id !in facilities)
        return false
    if (facilityTypes.isNotEmpty() && currentFacility?.type !in facilityTypes)
        return false

    // 2. Guard check
    // (реализация TD-21.4 — через параметры и PlayerState)
    return true
}
```

**Интеграция с ActivitySlices:**

- При входе в facility / систему — `ActivitySlices.checkAvailability()`.
- При `ON_CHECK` — ticker (каждый игровой час) вызывает `checkAvailability()`.
- При `ON_WORLD_EVENT` — listener в Actor обрабатывает событие.
- При `ON_DIALOGUE` — routing в dialogue engine (как barkeeper_greeting).

DIALOGUE routing: BAR → barkeeper, остальное → tutorial_intro.

---

## 4. UX (Skyrim-style)

### 4.1 TasksScreen (журнал)

Единый экран. Разделы:

- **СЮЖЕТ** — STORY + EVENT
- **ИСТОРИЯ** — LORE
- **РАБОТА** — WORK
- **AVAILABLE** — доступные из текущего facility

В каждой секции: legacy Mission/Quest (отфильтрованные по ActivityRegistry) + Activities.

### 4.2 ActivityDetailScreen

- Title, kind, description.
- Steps: ○ (pending) / ◉ (current) / ✓ (done).
- Reward: credits, items, reputation.
- Кнопки: Принять / Отменить / Назад.

### 4.3 Что НЕ сделано в UX (TD-21.1)

- HUD-секция tracked Activities. Игрок не видит активные задания вне TasksScreen.
- Tracking: `ActiveActivity.tracked` + `ActivityState.toggleTracked`.
- Уведомления: «Задание принято», «Новое задание доступно».
- Сортировка: tracked первыми, потом по `startedAtTick`.

### 4.4 Что НЕ сделано в UX (TD-21.2)

- PLANET source: при посадке — матч Activities с `source=PLANET`.
- EVENT source: `WorldEventOccurredEvent` → матч Activities с `source=EVENT`.
- Уведомления о новых заданиях.

### 4.5 Что НЕ сделано в UX (TD-21.3)

- UNLOCK_ACTIVITY: авто-старт следующей Activity при завершении.
- SET_FLAG: playerFlags в PlayerState.
- PUBLISH_EVENT: маппинг `eventType` → GameEvent.
- nextActivities в Reward: цепочки.
- unlocks: доступ к facility.

---

## 5. Архитектура

### 5.1 Модули

- **:activity-model** — Activity, Step, Condition, Action, Choice, Reward, ActivityState, ActiveActivity, ActivityMeta, ActivityRegistry.
- **:activity-engine** — ActivityEngine (stateless), ActivityEventFactory, ItemChecker, ProgressResult.
- **:slices-content** — FileActivitySource.
- **:slices-registry** — ActivityRegistry.
- **:slices-session** — ActivitySlices (actor: Channel + Mutex + coroutine), PlayerItemChecker.

### 5.2 Actor для async-event → suspend-mutation

EventBus sync, PlayerEngine suspend. Actor:

1. `Channel<GameEvent>(UNLIMITED)` — enqueue из EventBus listener.
2. Один `Mutex` — сериализация.
3. Dedicated coroutine — consume loop.

### 5.3 Stateless engine

ActivityEngine не хранит state. `progress(event, state, tick, playerId, itemChecker)` → `ProgressResult(newState, events, actions, rewards)`.

Slices применяет: `PlayerEngine.restore` + `playerEngine.addCredits/addItem/addReputation` + `eventBus.publish`.

---

## 6. Кооп

Per-player Activities, shared world.

- Каждый игрок — свой ActivityState в PlayerState.
- События мира (ShipKilled, FacilityEntered) идут всем, но матчатся на активные Activity каждого игрока.
- Диалог инициируется каждым игроком, не глобально.
- `once_global` убран. Есть `repeatable`, `once_per_player` (= non-repeatable).

### 6.1 Видимость квестов друг друга

**Требование:** игрок видит Activities других игроков в партии —
как в ATS / Divinity OS 2. Комфортно играть в коопе, быстро брать
чужие задания или присоединяться.

**Уровни видимости:**

| Уровень | Что | Кому |
|---|---|---|
| **Свой** | Полный журнал, steps, прогресс | Владелец |
| **Партия** | Заголовок + kind + текущий step (без деталей) | Остальные в партии |
| **Публичный** | Только заголовок (broadcast через EventBus) | Мир/система |

**Что видно в TasksScreen:**

- Секция **«Партия»** — activities других игроков в той же системе.
- Формат строки: `[PLAYER] [tag] title — X/Y steps`.
- Кнопка **«Помочь»** (если step = KILL/VISIT/DELIVER).
  - Помощь = **shared progress** через EventBus: событие идёт всем, но
    матчится на Activity владельца. Кооперативный Kill 3 pirates —
    3 пирата убиты **командой**, идёт в счёт владельцу.

**Что видно на карте:**

- **Маркер tracked Activity каждого игрока** — своя иконка/цвет.
- **Маркер в системе** — точка на mini-map.

**Что видно в диалоге:**

- Если игрок А в диалоге с NPC, игрок Б **не видит диалог** (private).
- Но видит событие `DialogueCompletedEvent` в HUD-нотификации.

**Модель данных (задел):**

```kotlin
data class PlayerActivityVisibility(
    val playerId: String,
    val activityId: String,
    val stepId: String,
    val kind: ActivityKind,
    val visibleTo: VisibilityLevel,
)

enum class VisibilityLevel {
    PRIVATE,    // только владелец
    PARTY,      // партия (по умолчанию)
    PUBLIC,     // все в системе
}
```

Модель готова — PlayerState уже per-player, EventBus уже работает. Реализация — TD-35 (кооп).

---

## 7. Мод-совместимость + LLM

- Activity JSON = мод-формат.
- `content/activities/<id>.json` — базовый.
- `content/mods/<modId>/activities/<id>.json` — оверлей (TD-XX).
- LayeredContent: custom → mod → base (через AssetRegistry).
- Fallback chain уже есть.

LLM генерирует Activity JSON:

1. Промт → JSON.
2. Валидация (schema + resolvability).
3. Сохранение на сервере → раздача как мод.

Правило: LLM не удаляет id из persistent namespace. Только добавляет или deprecate.

---

## 7.5 Параметры квестов (TD-21.4)

**Требование:** сложные сюжетные квесты в стиле КР2 требуют
state между steps: `hp`, `trust_marcus`, `has_container`,
`colony_saved`. Плюс ветвления по формулам:
`if (hp < 50 || !has_container) → плохая концовка`.

**Где это есть сейчас:**
- Legacy `.qmm` — умеет. `parameters[]`, `condition.expression`,
  `actions` с формулами, `:formula` + `Formula.evaluate`.
- Activity JSON — **не умеет**. Condition = enum, Action = enum.

**Решение — расширить Activity (TD-21.4):**

```json
{
  "parameters": [
    { "id": "hp", "type": "NUMBER", "initialValue": 100 },
    { "id": "trust_marcus", "type": "BOOLEAN", "initialValue": false }
  ],
  "steps": [
    {
      "condition": { "type": "EXPRESSION", "expression": "hp > 50" },
      "onComplete": [
        { "type": "SET_PARAM", "key": "hp", "formula": "hp - 15" }
      ]
    }
  ]
}
```

**Модель данных:**

```kotlin
data class ActivityParameter(
    val id: String,
    val type: ParamType,    // NUMBER, BOOLEAN, STRING
    val initialValue: Any,
)

enum class ParamType { NUMBER, BOOLEAN, STRING }
```

**Condition расширения:**

| Type        | Поля                    | Источник     |
|-------------|-------------------------|--------------|
| EXPRESSION  | expression (строка)     | Formula      |
| PARAM_GT    | paramId, value          | param > value|
| PARAM_LT    | paramId, value          | param < value|
| PARAM_EQ    | paramId, value          | param == value|
| PARAM_NEQ   | paramId, value          | param != value|
| PARAM_EXISTS| paramId                 | param != null|

**Action расширения:**

| Type        | Поля                    | Реализация |
|-------------|-------------------------|------------|
| SET_PARAM   | key, formula            | 🟡 заглушка |
| GIVE_CREDITS| —                       | ✅         |
| GIVE_ITEM   | —                       | ✅         |
| ADD_REPUTATION| —                     | ✅         |

**Реализация:**

1. `Activity.parameters: List<ActivityParameter>` — новое поле.
2. `ActivityState.paramValues: Map<String, Any>` — runtime state.
3. `Formula.evaluate(params, expression)` — уже есть в `:formula`.
4. `ActivityEngine.progress()` — читает `paramValues` для EXPRESSION-conditions, применяет SET_PARAM actions.
5. Сохранение: `paramValues` сериализуется в `ActivityState` через Jackson.

**Пример — «Спасение колонии» (КР2):**

```json
{
  "id": "rescue_colony",
  "kind": "STORY",
  "parameters": [
    { "id": "hp", "type": "NUMBER", "initialValue": 100 },
    { "id": "has_container", "type": "BOOLEAN", "initialValue": false },
    { "id": "colony_saved", "type": "BOOLEAN", "initialValue": false }
  ],
  "steps": [
    {
      "id": "s1",
      "condition": { "type": "TALK_TO", "npcId": "barkeeper", "dialogueId": "barkeeper_greeting" },
      "onComplete": [
        { "type": "GIVE_CREDITS", "amount": 50 }
      ]
    },
    {
      "id": "s2",
      "condition": { "type": "KILL", "factionId": "pirates", "count": 3 },
      "onComplete": [
        { "type": "SET_PARAM", "key": "hp", "formula": "hp - 15" }
      ]
    },
    {
      "id": "s3",
      "condition": { "type": "VISIT", "facilityId": "medical_bay" },
      "onComplete": [
        { "type": "SET_PARAM", "key": "has_container", "formula": "true" }
      ]
    },
    {
      "id": "s4",
      "condition": {
        "type": "EXPRESSION",
        "expression": "hp > 50 && has_container"
      },
      "onComplete": [
        { "type": "SET_PARAM", "key": "colony_saved", "formula": "true" },
        { "type": "GIVE_CREDITS", "amount": 500 }
      ]
    },
    {
      "id": "s5",
      "condition": {
        "type": "EXPRESSION",
        "expression": "hp <= 50 || !has_container"
      },
      "onComplete": [
        { "type": "PUBLISH_EVENT", "eventType": "COLONY_LOST" }
      ]
    }
  ]
}
```

**Правила:**

- Параметры живут в `ActivityState`, не в `PlayerState`.
- Каждый игрок — свои параметры для своей Activity.
- Формулы: `:formula` уже умеет `+`, `-`, `*`, `/`, `&&`, `||`, `!`, сравнения.
- Валидация: `ActivityValidator` проверяет resolvability параметров (id в steps ↔ parameters).

**Порядок работ:**

1. Добавить `ActivityParameter` в model.
2. Добавить `paramValues` в `ActivityState`.
3. Расширить `Condition` и `Action` (sealed interface).
4. Реализовать EXPRESSION condition + SET_PARAM action.
5. Интеграция с `:formula`.
6. Валидация в `QuestValidator` / `ActivityValidator`.

---

## 7.6 Turn-in flow (TD-21.6)

**Проблема:** reward применяется автоматически на последнем step.
Нет состояния «готово к сдаче». Нет диалога благодарности.
Патруль закончился — деньги прилетели сами.

**КР2/Skyrim-модель:**
1. Взял → выполняешь objectives.
2. **Готово к сдаче** — все steps ✓, летишь к выдающему.
3. **Диалог сдачи** — NPC благодарит, выдаёт reward.
4. Может сразу дать следующий квест (цепочка).

**Модель:**

```kotlin
data class Activity(
    // ...
    val returnToGiver: Boolean = false,        // true = turn-in
    val turnInDialogueId: String? = null,      // диалог сдачи
    val turnInFacilityId: String? = null,      // либо facility (STATION)
)

data class ActiveActivity(
    // ...
    val readyToTurnIn: Boolean = false,        // флаг завершён
)
```

**Логика:**

```kotlin
fun ActivityEngine.completeStep(
    activityId: String,
    currentState: ActivityState,
): ProgressResult {
    val newState = advanceToNextStep(currentState)
    val allDone = newState.currentStepId == null // terminal step

    if (allDone) {
        // НЕ применяем reward автоматически
        // Ставим флаг readyToTurnIn
        return ProgressResult(
            newState = newState.withReadyToTurnIn(),
            pendingRewards = emptyList(), // reward отложен
            pendingActions = emptyList(),
        )
    }

    // Обычный случай — применяем rewards текущего step
    return ProgressResult(
        newState = newState,
        pendingRewards = computeRewards(newState),
        pendingActions = computeActions(newState),
    )
}
```

**Turn-in action (вызывается из UI):**

```kotlin
fun ActivityEngine.turnIn(
    activityId: String,
    currentState: ActivityState,
): ProgressResult {
    val a = currentState.findActive(activityId) ?: return ProgressResult(currentState)
    if (!a.readyToTurnIn) return ProgressResult(currentState)

    val activity = registry.get(activityId) ?: return ProgressResult(currentState)
    val completed = currentState.withCompleted(activityId)

    return ProgressResult(
        newState = completed,
        pendingRewards = activity.reward.toList(), // применяем reward
        pendingActions = activity.steps.lastOrNull()?.onComplete ?: emptyList(),
    )
}
```

**UI-поток:**

1. На TasksScreen: если `readyToTurnIn` — Activity подсвечивается amber.
2. Клик → ActivityDetailScreen: кнопка **Сдать** вместо **Отменить**.
3. Кнопка **Сдать** → `turnIn(activityId)` → reward применяется → Activity в completed.
4. Если `returnToGiver == true` — HUD показывает направление к facility.

**Диагностика:**

```json
{
  "id": "patrol_routine",
  "kind": "WORK",
  "source": "STATION",
  "returnToGiver": false,
  "steps": [
    {
      "id": "s1",
      "condition": { "type": "KILL", "factionId": "pirates", "count": 3 },
      "onComplete": [] // без reward — reward в Activity.reward
    }
  ],
  "reward": { "credits": 200 }
}
```

**Что НЕ сделано:**
- UI-кнопка «Сдать» в ActivityDetailScreen.
- Диалог благодарности (turnInDialogueId).
- Подсказка на HUD: «Готово к сдаче — летите к [facility]».

---

## 7.7 Цепочки Activities (TD-21.7)

**Проблема:** Activity независимы. Нет «цепочки»:
«Взял патруль → сдал → NPC даёт «Доставить груз».
Сейчас это делается вручную через quest triggers (qmm).

**КР2-модель:**
1. Activity A завершена.
2. `nextActivities` → авто-старт Activity B.
3. Или `unlocks` → Activity B становится доступной.

**Модель:**

```kotlin
data class Activity(
    // ...
    val nextActivities: List<NextActivity> = emptyList(),
    val unlocks: List<Unlock> = emptyList(),
)

data class NextActivity(
    val activityId: String,           // ID следующей Activity
    val condition: NextCondition? = null, // optional guard
    val dialogueId: String? = null,   // диалог перехода
)

data class NextCondition(
    val paramEq: Map<String, Any>? = null,  // param == value
    val reputationGte: Map<String, Int>? = null, // rep >= value
    val flags: List<String>? = null,         // все флаги установлены
)

data class Unlock(
    val facilityId: String? = null,
    val activityId: String? = null,
)
```

**Пример цепочки (КР2 «Спасение колонии»):**

```json
{
  "id": "rescue_colony",
  "kind": "STORY",
  "steps": [
    { "id": "s1", "condition": { "type": "TALK_TO", "npcId": "barkeeper" }, "onComplete": [] },
    { "id": "s2", "condition": { "type": "KILL", "factionId": "pirates", "count": 3 }, "onComplete": [] },
    { "id": "s3", "condition": { "type": "VISIT", "facilityId": "medical_bay" }, "onComplete": [] },
    { "id": "s4", "condition": { "type": "EXPRESSION", "expression": "hp > 50 && has_container" }, "onComplete": [] }
  ],
  "reward": { "credits": 500 },
  "nextActivities": [
    {
      "activityId": "colony_rebuild",
      "condition": { "paramEq": { "colony_saved": true } }
    }
  ]
}
```

**Логика turnIn → chain:**

```kotlin
fun ActivityEngine.turnIn(
    activityId: String,
    currentState: ActivityState,
): ProgressResult {
    // 1. Завершить Activity
    val completed = currentState.withCompleted(activityId)

    // 2. Применить reward
    val activity = registry.get(activityId)!!
    val rewards = computeRewards(activity)

    // 3. Проверить nextActivities
    val nextActivities = activity.nextActivities.filter { nc ->
        nc.condition == null || nc.condition.matches(completed, registry)
    }

    // 4. Авто-старт следующей (если нет dialogueId)
    val startedIds = mutableListOf<String>()
    for (next in nextActivities) {
        if (next.dialogueId != null) {
            // Ждём диалог — Activity становится доступной
            // UI покажет «Новое задание доступно»
            continue
        }
        // Авто-старт
        val newActive = engine.start(next.activityId, completed, currentTick)
        if (newActive != completed) {
            startedIds.add(next.activityId)
            // Обновляем state
            val activityMeta = registry.get(next.activityId)
            if (activityMeta != null) {
                val activeMeta = ActiveActivity(next.activityId, activityMeta.steps.firstOrNull()?.id ?: "", 0, currentTick)
                completed = completed.withActive(activeMeta)
            }
        }
    }

    return ProgressResult(
        newState = completed,
        pendingRewards = rewards,
        pendingActions = listOf(Action(ActionType.PUBLISH_EVENT, eventType = "ACTIVITY_COMPLETED")),
        startedNextActivities = startedIds,
    )
}
```

**UI-поток цепочки:**

1. Activity A завершена → turnIn.
2. Если `nextActivities` есть и `dialogueId == null` → авто-старт B.
3. Если `dialogueId != null` → показать диалог → после диалога → старт B.
4. Если `unlocks` → Activity B становится доступной в TasksScreen → AVAILABLE секция.

**Пример: «Доставка → Патруль → Расследование» (3-шаговая цепочка):**

```json
{
  "id": "delivery_mission",
  "nextActivities": [
    { "activityId": "patrol_routine" }
  ]
}

{
  "id": "patrol_routine",
  "nextActivities": [
    { "activityId": "investigation", "dialogueId": "officer_briefing" }
  ]
}

{
  "id": "investigation",
  "nextActivities": [
    { "activityId": "final_battle" }
  ]
}
```

**Правила:**

- Цепочки не цикличны (validate: no cycles in nextActivities graph).
- `nextActivities` — список (можно разветвление).
- `condition` на nextActivity — guard (paramEq, reputationGte, flags).
- `dialogueId` — если указан, авто-старт откладывается до диалога.
- `unlocks` — Activity становится доступной (AVAILABLE), не авто-старт.

**Что НЕ сделано:**
- `nextActivities` в Activity model.
- `NextCondition` + `matches()`.
- Авто-старт в `turnIn()`.
- Валидация на циклы.
- UI-уведомление: «Новое задание доступно — [title]».

---

## 8. Версионирование (заложено, не реализовано)

- `Activity.version: Int = 1`.
- `ActivityRegistry.resolve(id, version)` — есть, но version игнорируется (MVP).
- Пиннинг версий активной Activity — Post-MVP.

---

## 9. Порядок работ

1. **TD-21.1** — HUD tracking. 2-3 часа.
2. **TD-21.2** — Sources PLANET + EVENT. 2 часа.
3. **TD-21.3** — Actions UNLOCK_ACTIVITY, SET_FLAG, PUBLISH_EVENT, nextActivities. 2-3 часа.
4. **Cleanup** — MissionScreen, Screen.Missions, :parser-qm. 1 час.
5. **Экономика** (TD-22/23) — core loop.

---

## 10. Что не делать

- Не изобретать модель — она работает.
- Не blueprint'ить UX логику (Canvas — отдельно).
- Не менять actor → runBlocking.
- Не трогать боевой модуль.

---

## 11. Quest-corelib (TD-22-quest-corelib ✅, v11.4)

### 11.1 Что реализовано

| Компонент | Статус |
|---|---|
| CHOICE в Activity + Choice.onComplete | ✅ |
| Step.day + Step.sceneText | ✅ |
| Activity.authorLines (Map<String,String>) | ✅ |
| ActiveActivity.questStats (Map<String,Int>) | ✅ |
| ActiveActivity.questMode (String?) | ✅ |
| PlayerState.flags (Set<String>) + helpers | ✅ |
| AuthorLineResolver (fallback chain) | ✅ |
| extractFlag (scans previous days) | ✅ |
| corelib.json (5-дневная narrative) | ✅ |

### 11.2 AuthorLineResolver

**Fallback chain:**
```
d{day}.{mode}.{flag}  → самый точный
d{day}.{mode}         → flag не важен
d{day}.{flag}         → mode не важен
d{day}.default
d{day}
```

**extractFlag:**
- Сканирует `corelib.day{N}.{honest|lied|silent}` от `day` до `1`
- Игнорирует non-moral флаги (safe, alloc, contact_plus)
- Author комментирует последний моральный выбор игрока

### 11.3 corelib.json

5-дневная narrative activity:
- 12 steps, 3 endings (submit/refuse/desert)
- 20 authorLines keys (d1–d5, lies/truth × honest/lied/silent)
- SET_QUEST_MODE на d1_start (truth)
- SET_FLAG на d2–d5 (honest/lied/silent, contact, safe, submit/refuse/desert)

### 11.4 Открытые TD

| TD | Что | Оценка |
|---|---|---|
| TD-22-detail-hide-future | Скрывать будущие шаги в ActivityDetail | 2–3 ч |
| TD-22-roll-quest-mode | d20 вместо хардкода truth | 1 ч |
| TD-22-quest-endings | Разные reward по финалам | 1–2 ч |
| TD-22-compiler-customer | Compiler (1 реплика) + Customer (2 письма) | 2–3 ч |

---

## 12. Ссылки

- AI_CONTEXT §17.5, §17.14 — базовая модель + Skyrim UX.
- docs/TD-6c-appcontext-slices.md — slices.
- КР2 — образец журнала.
- Скайрим — образец UX (tracking, HUD-компас).
