# TD-21 design note — промт.

Документ длинный. Дам через маркеры `FILE_START`/`FILE_END` — GigaCode запишет verbatim.

```
TASK: Создать docs/TD-21-activities-design.md — design note.
Один новый файл. Больше ничего не трогать.

ПРОЕКТ: C:\Users\User\IdeaProjects\oncraft

ПРАВИЛА:
- Создать файл, записать содержимое между маркерами FILE_START/FILE_END.
- Маркеры в файл НЕ писать.
- Не менять ничего больше.
- Не коммитить.

ПУТЬ: docs/TD-21-activities-design.md

>>> FILE_START
# TD-21 — Activities: единая модель заданий

**Статус:** design ready, реализация не начата.
**Оценка:** design note 1 вечер + реализация 4-6 дней + миграция 1-2 дня.
**Приоритет:** следующий большой блок после TD-6c.
**Связано:** TD-6c (slices), TD-22/23 (экономика), TD-35 (кооп), TD-XX (моды).

---

## 1. TL;DR

Три параллельные системы (Mission, Quest .qm/.qmm, Dialogue) свести
в **одну модель Activity**. Один объект, один движок, один UI.
Источники (диалог, станция, планета, событие) порождают Activity.
Прогресс двигает EventBus. Кооп — per-player. Моды и LLM — тот же формат.

---

## 2. Проблема

| Система | Формат | Кто даёт | Многоступенчатость |
|---|---|---|---|
| Mission | JSON | Facility (MARKET, BAR) | Нет |
| Quest | .qm / .qmm | Dialogue, файлы | Есть |
| Dialogue | JSON | NPC | Нет (реплики) |

**Итог:**
- Игрок видит TasksScreen с 3 тегами (Сюжет/История/Работа).
- За тегами — три разных движка, три формата.
- Квест из диалога не может дать Mission.
- Mission не может перейти в Quest.
- Dialogue не знает про Mission/Quest.

**Симптомы на практике:**
- Дублирование логики прогресса.
- Дублирование UI.
- Невозможно сделать «диалог → многоступенчатый квест → награда».
- Невозможно сделать мод-совместимый квест одного формата.
- Невозможно LLM-генерацию в один формат.

---

## 3. Цель

Один объект **Activity** покрывает всё:

- Story-квест с ветвлениями (бывший .qmm).
- Простая миссия доставки (бывшая Mission).
- Lore-запись (бывший lore mission).
- Работа на станции (бывший contract).
- Ветка диалога с последствиями.

**Что это даёт:**
- Один движок прогресса.
- Один UI (TasksScreen).
- Один формат JSON + адаптеры для .qm/.qmm/Mission.
- Моды пишут Activity JSON.
- LLM генерирует Activity JSON.
- Многоступенчатость — везде.

---

## 4. Модель Activity

### 4.1 Activity (immutable, из registry)

```kotlin
data class Activity(
    @JsonProperty("id") val id: String,
    @JsonProperty("kind") val kind: ActivityKind,
    @JsonProperty("title") val title: String,           // i18n key или строка
    @JsonProperty("description") val description: String = "",
    @JsonProperty("steps") val steps: List<Step>,
    @JsonProperty("reward") val reward: Reward = Reward.EMPTY,
    @JsonProperty("source") val source: ActivitySource,
    @JsonProperty("repeatable") val repeatable: Boolean = false,
    @JsonProperty("version") val version: Int = 1,
    @JsonProperty("tags") val tags: List<String> = emptyList(),
)

enum class ActivityKind {
    STORY,   // Сюжет — основной сюжет
    LORE,    // История — раскрывает лор
    WORK,    // Работа — bounty, delivery, patrol
    EVENT,   // Событие — одноразовое, из мира
}

enum class ActivitySource {
    DIALOGUE,   // диалог с NPC
    STATION,    // facility на планете
    PLANET,     // при заходе на планету
    EVENT,      // из мира (EventBus)
}
```

**Правила:**
- Immutable. Один JSON = одна Activity.
- Загружается в `ActivityRegistry` при bootstrap.
- ID уникален глобально.
- Version — для будущего пиннинга (правило версионирования).

### 4.2 Step (immutable, внутри Activity)

```kotlin
data class Step(
    @JsonProperty("id") val id: String,
    @JsonProperty("condition") val condition: Condition,
    @JsonProperty("onComplete") val onComplete: List<Action> = emptyList(),
    @JsonProperty("choices") val choices: List<Choice> = emptyList(),
)
```

**Типы Condition (sealed interface, Jackson через @JsonTypeInfo):**

```kotlin
sealed interface Condition

// Поговорить с NPC
data class TalkTo(
    @JsonProperty("npcId") val npcId: String,
    @JsonProperty("dialogueId") val dialogueId: String? = null,
) : Condition

// Убить N кораблей указанной фракции
data class Kill(
    @JsonProperty("factionId") val factionId: String? = null,
    @JsonProperty("count") val count: Int = 1,
) : Condition

// Посетить систему / планету / facility
data class Visit(
    @JsonProperty("systemId") val systemId: String? = null,
    @JsonProperty("planetId") val planetId: String? = null,
    @JsonProperty("facilityId") val facilityId: String? = null,
) : Condition

// Доставить предмет
data class Deliver(
    @JsonProperty("itemId") val itemId: String,
    @JsonProperty("count") val count: Int = 1,
    @JsonProperty("toFacilityId") val toFacilityId: String? = null,
) : Condition

// Подождать N игровых тиков
data class Wait(
    @JsonProperty("ticks") val ticks: Long,
) : Condition

// Выбор игрока (для ветвлений)
data class Choice(
    @JsonProperty("id") val id: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("nextStepId") val nextStepId: String? = null,
) : Condition
```

**Правила:**
- Condition — «что должно произойти».
- Step завершён → применяются `onComplete` actions.
- Step с `choices` — ждёт выбора игрока (UI).
- Step с `nextStepId = null` — конец Activity.
- Если Condition = null — step завершается автоматически (использовать для ветвления).

### 4.3 Action (что происходит при завершении шага)

```kotlin
sealed interface Action

data class GiveCredits(@JsonProperty("amount") val amount: Long) : Action

data class GiveItem(
    @JsonProperty("itemId") val itemId: String,
    @JsonProperty("count") val count: Int = 1,
) : Action

data class AddReputation(
    @JsonProperty("factionId") val factionId: String,
    @JsonProperty("delta") val delta: Int,
) : Action

data class UnlockActivity(
    @JsonProperty("activityId") val activityId: String,
) : Action

data class UnlockFacility(
    @JsonProperty("facilityId") val facilityId: String,
) : Action

data class SetFlag(
    @JsonProperty("key") val key: String,
    @JsonProperty("value") val value: String,
) : Action

data class PublishEvent(
    @JsonProperty("eventType") val eventType: String,
    @JsonProperty("payload") val payload: Map<String, String> = emptyMap(),
) : Action
```

**Правила:**
- Двигают PlayerState, репутацию, мир.
- Через EventBus — для каскадов.
- Идемпотентны (повторное применение не ломает).

### 4.4 Reward (что игрок получает при завершении Activity)

```kotlin
data class Reward(
    @JsonProperty("credits") val credits: Long = 0,
    @JsonProperty("items") val items: List<ItemReward> = emptyList(),
    @JsonProperty("reputation") val reputation: Map<String, Int> = emptyMap(),
    @JsonProperty("unlocks") val unlocks: List<String> = emptyList(),
    @JsonProperty("nextActivities") val nextActivities: List<String> = emptyList(),
) {
    companion object {
        val EMPTY = Reward()
    }
}

data class ItemReward(
    @JsonProperty("itemId") val itemId: String,
    @JsonProperty("count") val count: Int = 1,
)
```

**Правила:**
- Reward выдаётся один раз (кроме repeatable).
- nextActivities — цепочки квестов.
- unlocks — доступы (facility, jump point).

---

## 5. Источники Activities

### 5.1 Dialogue

Диалог **порождает** Activity или **продвигает** существующую.

**Новый диалоговый Action (в dialogue JSON):**
```json
{
  "action": "startActivity",
  "activityId": "shadow_over_jupiter"
}
```

**Продвижение:**
- Если игрок говорит с NPC, и у него активен `TalkTo(npcId)` — step завершается.
- EventBus: `DialogueCompleted(npcId, dialogueId)` → ActivityEngine матчит TalkTo.

### 5.2 Station (facility)

При заходе в facility (BAR, MARKET, GOVERNMENT):
- ActivityEngine ищет `ActivitySource.STATION` с подходящим facilityId.
- Показывает в TasksScreen.
- Игрок принимает → становится активной.

### 5.3 Planet

При посадке на планету:
- ActivityEngine ищет `ActivitySource.PLANET` с planetId.
- Показывает в TasksScreen.
- Аналогично станции.

### 5.4 Event (мир)

Из мира:
- Пират атаковал → EventBus `ShipAttacked`.
- ActivityEngine матчит `ActivitySource.EVENT` с condition = Kill.
- Показывает как emergency/срочное.

---

## 6. Прогресс через EventBus

**Правило: не polling. Только EventBus.**

| Событие | Condition |
|---|---|
| `ShipKilled(shooterId, targetId, factionId)` | Kill |
| `PlanetVisited(planetId)` | Visit |
| `FacilityEntered(facilityId)` | Visit |
| `DialogueCompleted(npcId, dialogueId)` | TalkTo |
| `ItemDelivered(itemId, facilityId)` | Deliver |
| `WorldTickAdvanced(tick)` | Wait |

**ActivityEngine** подписан на все. При событии:
1. Найти активные Activity игрока.
2. Проверить текущий Step: condition матчит?
3. Если да — advance: применить onComplete, перейти к nextStepId.
4. Если все steps завершены — выдать Reward.

---

## 7. Хранилище (PlayerState)

```kotlin
data class ActivityState(
    @JsonProperty("active") val active: Map<String, ActiveActivity>,
    @JsonProperty("completed") val completed: Set<String>,
    @JsonProperty("version") val version: Long,
)

data class ActiveActivity(
    @JsonProperty("activityId") val activityId: String,
    @JsonProperty("currentStepId") val currentStepId: String,
    @JsonProperty("progress") val progress: Int = 0,           // для Kill count
    @JsonProperty("startedAtTick") val startedAtTick: Long,
    @JsonProperty("registryVersion") val registryVersion: Int, // пиннинг версии
)
```

**В PlayerState:**
```kotlin
data class Active(
    // ... существующие поля ...
    val activities: ActivityState = ActivityState.EMPTY,
) : PlayerState
```

**Правила:**
- Per-player. У каждого игрока свой ActivityState.
- `registryVersion` — пиннинг версии Activity (для будущего resolve(id, version)).
- completed — множество id завершённых (для non-repeatable).

---

## 8. Кооп

**Per-player Activities, shared world.**

- Игрок А и Б могут выполнять одну Activity параллельно.
- Прогресс — свой.
- Reward — каждому свой (кроме once_global, но мы его убрали).
- События мира (ShipKilled) идут всем, но матчатся на активные Activity каждого игрока.
- Диалог с NPC — инициируется каждым игроком, не глобально.

**Правило (уже в §6.2):** `once_global` убран. Есть `repeatable`, `once_per_player` (= non-repeatable).

---

## 9. Мод-совместимость + LLM

**Activity JSON = мод-формат.**

- `content/activities/<id>.json` — базовый.
- `content/mods/<modId>/activities/<id>.json` — оверлей.
- LayeredContent: custom → mod → base.
- Fallback chain уже есть (AssetRef).

**LLM генерирует Activity JSON:**
- Промт → JSON.
- Валидация (schema + resolvability).
- Сохранение на сервере.
- Раздача как мод.

**Правило:** LLM не удаляет id из persistent namespace. Только добавляет или deprecate.

---

## 10. Версионирование (заложить сейчас, реализовать потом)

**Правило:** Activity при создании пиннит версию реестра (`registryVersion`).

**Зачем:**
- Активная Activity может жить долго.
- Реестр может меняться (reload мода).
- Активная Activity должна продолжать работать по старой версии.

**Реализация:**
- `Activity.version: Int = 1` в JSON.
- `ActivityRegistry.resolve(id, version)` — находит по id+version.
- `resolve(id)` — возвращает latest.
- В TD-21 MVP: version = 1, resolve возвращает latest. Пиннинг — позже.

---

## 11. Миграция контента

### 11.1 Из Mission JSON

```json
// Было
{
  "id": "bounty_pirate_1",
  "title": "Bounty: Pirate",
  "objectives": [{"type": "kill", "target": "pirates", "count": 3}],
  "reward": {"credits": 500}
}

// Станет
{
  "id": "bounty_pirate_1",
  "kind": "WORK",
  "title": "Bounty: Pirate",
  "steps": [
    {
      "id": "s1",
      "condition": {"type": "Kill", "factionId": "pirates", "count": 3}
    }
  ],
  "reward": {"credits": 500},
  "source": {"type": "STATION"}
}
```

### 11.2 Из .qm

Парсер `:parser-qm` → модель Activity с linear steps. Adapter.

### 11.3 Из .qmm

Парсер `:parser-qmm` → Activity со steps + Choice. Adapter.

### 11.4 shadow_over_jupiter.qmm

Тестовый: мигрировать в Activity, проверить 3 концовки.

---

## 12. UI (TasksScreen)

**Единый экран.** Теги как фильтры:
- **Сюжет** — kind = STORY.
- **История** — kind = LORE.
- **Работа** — kind = WORK.
- **События** — kind = EVENT.

**Карточка Activity:**
- Title, description.
- Прогресс (шаги: выполнено / всего).
- Текущий шаг: «Поговорить с X», «Убить 3 пиратов (2/3)».
- Кнопка «Отслеживать» — pin на HUD.

**Диалог с NPC:**
- Если у NPC есть активная TalkTo — кнопка «Продолжить разговор».
- Если у NPC есть доступная Activity — диалог предлагает.

---

## 13. Что НЕ меняется

- Бой (CombatSession, AIPilot, всё).
- Полёт (FlightEngine, autopilot).
- Экономика (TD-22/23, отдельный TD).
- Save формат (Jackson, миграция через @JsonProperty).
- Dialogue UI (реплики, выборы) — только источник Activity.
- MissionsScreen может остаться на переходный период.

---

## 14. Что НЕ входит (Post-MVP)

- Сюжетные Activity с LLM-генерацией — TD-XX.
- Шаринг прогресса в коопе (кроме per-player).
- Кросс-системные Activity (арка между системами).
- Сложные условия (комбинации, OR/AND).
- Replay Activity.
- Activity в агрегатном тике (мир без игрока).

---

## 15. Открытые вопросы

1. **Новый модуль `:activity-model` + `:activity-engine` или один?**
   Мой голос: два, как у mission/quest/dialogue.

2. **Parser .qm → Activity: внутри `:parser-qm` или отдельный adapter?**
   Мой голос: адаптер в `:activity-engine`.

3. **ActivityRegistry: полная замена MissionRegistry/QuestRegistry или рядом?**
   Мой голос: полная замена. Mission/Quest — legacy.

4. **Dialogue source: activityId привязан к реплике или к узлу?**
   Мой голос: к узлу (один раз за разговор).

5. **TasksScreen: в ui-desktop или вынести UI-компонент в отдельный модуль?**
   Мой голос: в ui-desktop, MVP.

6. **Миграция: переименовываем Mission→Activity в content/ или оставляем папку missions/?**
   Мой голос: переименовать в content/activities/.

7. **EventBus: новые типы событий для Activity или использовать существующие?**
   Мой голос: переиспользовать ShipKilled, FacilityEntered и т.д.

---

## 16. Связь с другими TD

- **TD-6c** — slices. ActivityEngine встроится в `:slices-domain`.
- **TD-22/23** — экономика. Reward.credits → магазин.
- **TD-35** — кооп. Per-player Activities.
- **TD-XX** — моды. Activity JSON = мод-формат.
- **TD-XX** — LLM. Activity JSON = генерация.

---

## 17. Порядок реализации

1. **Модель `:activity-model`** — Activity, Step, Condition, Action, Reward. 1 день.
2. **ActivityEngine** — EventBus-подписки, advance. 1 день.
3. **ActivityRegistry + FileActivitySource** — загрузка JSON. 0.5 дня.
4. **Интеграция в RootSlices** — ActivitySlices. 0.5 дня.
5. **Migration adapters** — .qm, .qmm, Mission → Activity. 1 день.
6. **UI TasksScreen** — единый экран. 1 день.
7. **Миграция контента** — 4 mission + .qmm. 0.5 дня.
8. **Тесты** — EventBus, advance, миграция. 0.5 дня.

**Итого: 5-6 дней.**

---

## 18. Ссылки

- AI_CONTEXT §17.5 — Activities (базовая модель).
- AI_CONTEXT §6.2 — Mission scope (per-player).
- docs/TD-6c-appcontext-slices.md — slices архитектура.
- docs/TD-22-content-cleanup.md — экономика (связано).

---

*Design note. Реализация — после утверждения. Не начинать без ревью.*
>>> FILE_END

═══════════════════════════════════════════════════════════════════════════════
ПРОВЕРКА
═══════════════════════════════════════════════════════════════════════════════

    Test-Path docs/TD-21-activities-design.md
    (Get-Item docs/TD-21-activities-design.md).Length
    Get-Content docs/TD-21-activities-design.md | Select-Object -First 10

Ожидаемо:
- True
- Length > 8000 байт
- Первая строка: "# TD-21 — Activities: единая модель заданий"

Если Length < 8000 — СТОП, показать что записалось.

═══════════════════════════════════════════════════════════════════════════════
ЧЕГО НЕ ДЕЛАТЬ
═══════════════════════════════════════════════════════════════════════════════

1. Не коммитить.
2. Не менять другие docs/.
3. Не трогать код.
```

## Что делать с результатом

1. Проверь `Test-Path` + `Length`.
2. **Прочитай глазами.** Документ длинный, GigaCode мог что-то потерять.
3. Если ок — коммит:
   ```powershell
   git add docs/TD-21-activities-design.md
   git commit -m "docs(td-21): activities design note"
   git push origin main
   ```
4. Если GigaCode что-то испортил — правь вручную, это markdown, безопасно.

## После коммита

**Утро следующей сессии — TD-21 реализация по этапам §17:**
1. `:activity-model`
2. `:activity-engine`
3. Registry + FileSource
4. Интеграция в RootSlices
5. Adapters
6. UI
7. Миграция
8. Тесты

**Погнали.**