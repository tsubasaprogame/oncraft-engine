# TD-21 — Activities: design note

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

| Type               | Реализация     |
|--------------------|----------------|
| GIVE_CREDITS       | ✅             |
| GIVE_ITEM          | ✅             |
| ADD_REPUTATION     | ✅             |
| UNLOCK_ACTIVITY    | 🟡 заглушка    |
| UNLOCK_FACILITY    | 🟡 заглушка    |
| SET_FLAG           | 🟡 заглушка    |
| PUBLISH_EVENT      | 🟡 заглушка    |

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

## 11. Ссылки

- AI_CONTEXT §17.5, §17.14 — базовая модель + Skyrim UX.
- docs/TD-6c-appcontext-slices.md — slices.
- КР2 — образец журнала.
- Скайрим — образец UX (tracking, HUD-компас).
