# OnCraft — ACTIVITY-ROADMAP: единый источник правды по активности

> **Роль документа.** Это **единственный** документ по активности/квестам.
> Он объединяет три ранее раздельных файла (`ACTIVITY-ROADMAP.md`,
> `ACTIVITY-UNIVERSALITY-PLAN.md`, `ACTIVITY-PRIMITIVES-AUDIT.md`) — они
> дублировали друг друга и расходились в фактах.
>
> Вне квестов: бой → [`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md); слоты/статы →
> [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md); мир →
> [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md); общий порядок →
> [`ROADMAP.md`](ROADMAP.md).
>
> **Срез 1.0:** [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3 и §8. В 1.0 входят
> **фазы 0–3 полностью**, Фаза 4a — частично; **4b, 5, 6, 7 — пострелиз**.
>
> **Последняя сверка с кодом:** 2026-10-27. Все утверждения ниже проверены
> чтением файлов, а не по памяти. Текущее состояние: **2304 теста, 0 падений**.

---

## Часть 0. Навигация

| Что вам нужно | Куда смотреть |
|---|---|
| Статус фаз 0–7 | [Часть 1](#часть-1-состояние-фаз-07) |
| Что уже реализовано в движке (примитивы) | [Часть 2](#часть-2-примитивы-что-есть-в-коде) |
| Что ещё не сделано и в каком порядке | [Часть 3](#часть-3-порядок-работ) |
| Универсальность: классы SR2-квестов, мини-игры | [Часть 4](#часть-4-универсальность--мини-игры) |
| Сверка внешнего справочника примитивов | [Часть 5](#часть-5-сверка-внешнего-справочника-с-кодом) |
| Обоснования решений (ViewSwitcher, imageId, linked-write) | [Часть 6](#часть-6-обоснования-решений) |
| Мастер-промт по фазам (копировать целиком) | [Часть 7](#часть-7-мастер-промт-по-фазам) |
| Согласование с другими roadmap | [Часть 8](#часть-8-согласование-с-другими-roadmap) |
| Правила, тесты, риски | [Часть 9](#часть-9-правила-тесты-риски) |

---

## Часть 1. Состояние фаз (0–7)

| Фаза | Статус | Где |
|---|---|---|
| **0** Стабилизация | ✅ **СДЕЛАНО** | TD-140, TD-213/216/217 закрыты |
| **1** KSP-каталог | ✅ **СДЕЛАНО** | `:primitive-annotation` + `:primitive-catalog` + `:primitive-catalog-ksp`, 4 примитива, 5 тестов |
| **2** Дни как данные | ✅ **СДЕЛАНО** | `ActionType.ADVANCE_DAY`, `current_day`, 8 тестов |
| **3** Финалы как данные | ✅ **СДЕЛАНО** | `FinaleCondition` (14 типов), `DataDrivenFinaleResolver`, 32 теста |
| **4a** Панели + инвентарь | ✅ **СДЕЛАНО** | Этапы 1–3 + каталог картинок |
| **4b–7** | ❌ не начато | Пострелиз |
| **Фаза 5 (универсальность)** | 🟠 **в работе** | Пункты 1–3 сделаны, 4–15 нет — см. [Часть 3](#часть-3-порядок-работ) |

**Фаза 2 — что именно изменилось:** день больше не выводится из имени шага.
`ADVANCE_DAY` (с `toDay` или без) пишет `questStats["current_day"]`, а
`questStats["night_simulated_day"]` не даёт симулировать ночь дважды за
один день. Старый путь по `_morning` остаётся **fallback** для активностей
без этого действия.

**Этапы 4a:**

| Этап | Что | Статус |
|---|---|---|
| 1 | `ItemSource`, `QuestInventory`, `QuestQuery` — инвентарь квеста | ✅ +41 тест |
| — | `ImageManifest` + `FileImageManifestSource` + проводка `verify()` в bootstrap | ✅ +15 тестов |
| 2 | `PanelType`, `PanelConfig`, `ScreenConfig`, `ViewType`, `Step.imageId` | ✅ +14 тестов |
| 3 | `ViewSwitcher`, `ImageView`, рендер панелей в `QuestActivityScreen` | 🟠 в работе |

**Контент:** в `content/activities/` — 9 активностей (8 исходных + `detective_case.json`,
созданный для проверки гейтинга опций на реальном сценарии).

---

## Часть 2. Примитивы: что есть в коде

### 2.1. Два независимых механизма условий

Это ключ к пониманию движка. Условий **два**, и они не взаимозаменяемы:

| Механизм | Тип | Где | Что означает | Кто вычисляет |
|---|---|---|---|---|
| **Событийное условие** | `Condition` + `ConditionType` (8 типов) | `Step.condition` | «какое **событие** завершает шаг» | `ActivityEngine.matchCondition(condition, event, itemChecker)` |
| **Условие-выражение** | `FinaleCondition` (14 типов) | `Choice.condition`, `Step.nextCondition`, `FinaleRule.condition` | «истинно ли выражение **прямо сейчас**» | `evaluateFinaleCondition(condition, ctx)` |

Класса `ConditionEvaluator` **не существует** — это одна из ошибок внешнего
справочника (см. [Часть 5](#часть-5-сверка-внешнего-справочника-с-кодом)).
Разделение осознанное: `ConditionType` описывает ожидание события,
`FinaleCondition` — состояние. Слить их в один класс значило бы потерять
событийную семантику.

### 2.2. `ConditionType` — 8 типов (событийные)

```
TALK_TO, KILL, VISIT, DELIVER, WAIT, CHOICE, FLAG_NOT_SET, STEP_VISITED
```

`STEP_VISITED` — **единственный**, который вычисляется не по событию,
а по состоянию (`conditionHoldsNow`), потому что читает счётчик посещений.

### 2.3. `ActionType` — 15 типов

```
GIVE_CREDITS, GIVE_ITEM, ADD_REPUTATION, UNLOCK_ACTIVITY, UNLOCK_FACILITY,
SET_FLAG, PUBLISH_EVENT, ADD_QUEST_STAT, SET_QUEST_MODE, ROLL_QUEST_MODE,
STAT_ACTION, SET_RESOURCE, ADD_RESOURCE, NO_SLEEP, ADVANCE_DAY
```

### 2.4. `FinaleCondition` — 14 типов (выражения)

```
FlagSet, FlagNotSet, StatAbove, StatBelow, StatBetween,
TeamSumAtLeast, TeamSumAtLeastOffset, And, Or, Not,
RandomChance, StepVisited, ItemHeld
```

`RandomChance(chance: Int 0..100, rollId)` — детерминирован: ролл считается
хешем от `(questId, stepId, day, rollId)`, а не последовательным вызовом
`Random`. Порядок вычисления условий не влияет на результат.

### 2.5. Реализовано в «Фазе 5 универсальности» (2026-10-27)

| Примитив | Модель | Коммит |
|---|---|---|
| **`Choice.condition`** | `condition: FinaleCondition?`, `hideIfLocked: Boolean` | `c847eddc` |
| **`STEP_VISITED`** | `ConditionType.STEP_VISITED` + `visitedStepId/visitedMin/visitedMax`; `ActiveActivity.visitedCounts` | `6fe4a712` |
| **`Step.nextCondition`** | `nextCondition: FinaleCondition?`, `nextOnFalse: String?` | `19f72cf3` |
| **`INPUT` + `stringStats`** | `Step.input: InputSpec?`, `ActiveActivity.stringStats`, `FinaleCondition.StringEquals` | текущий |

**`INPUT` — ввод с шага (пункт 4).**
Ввод — **не** Action: Action мутирует состояние в момент `onComplete`,
а значение приходит от игрока **до** выбора и обязано быть видно условиям
этого же шага.

```kotlin
data class InputSpec(
    val stat: String,
    val prompt: String = "",
    val numeric: Boolean = false,   // числа → questStats, текст → stringStats
    val maxLength: Int = 0,         // 0 = без ограничения
)
```

**Почему две карты, а не одна:** `questStats: Map<String,Int>` уже обслуживает
числовые коды («3060») через `StatBetween`. Кодировать текст в число значило бы
завести второй способ сравнивать числа, и LLM генерировала бы то один, то другой.
`stringStats: Map<String,String>` — ровно для паролей («Сим-сим, откройся»).

**`StringEquals(key, value)`** сравнивает точно и **с учётом регистра**:
пароль, который принимается без учёта регистра — не пароль.

**Мусор не пишется:** буквы в числовом поле → `submitInput` возвращает
исходное состояние. Игрок видит поле, неверный символ — UX-фидбек, а не ошибка квеста.

**`INPUT_SEQUENCE` (пункт 5).** `InputSpec.sequenceLength > 0` превращает
поле в ввод последовательности (Эдельвейс: 2-3-1-2; Парк: четыре цвета).

Важное свойство: **разделители эквивалентны**. `2-3-1-2`, `2 3 1 2`,
`2,3,1,2` и `2 -> 3 -> 1 -> 2` дают одну и ту же каноническую строку
`"2-3-1-2"`. Игрок не должен провалить головоломку из-за запятой
вместо пробела — это не проверка знания, а проверка внимательности UI.

Неверная длина → `null` (состояние не меняется), а не «частичный зачёт»:
последовательность из трёх барабанов при четырёх — не почти верный ответ.

**`Choice.condition` — гейтинг опций.**
Тип условия — `FinaleCondition`, а не новый enum: у него уже есть полное
дерево (`FlagSet`, `StatAbove`, `And/Or/Not`, `ItemHeld`, `StepVisited`,
`RandomChance`) и сериализация.

Проверка стоит **в движке**, а не только в UI. `choiceId` приходит из клиента
(и в будущем из сета), то есть недоверенный — скрыть кнопку недостаточно,
прямой вызов обязан быть отвергнут. Закреплено тестом
`locked choice is rejected even when its id is sent directly`.

**`STEP_VISITED` — циклы и повторы.**
Счётчик живёт в `ActiveActivity.visitedCounts: Map<String, Int>`, а **не**
в `questStats` — потому что в `questStats` пишет и автор квеста
(`SET_QUEST_STAT`/`ADD_QUEST_STAT`), и цикл «на третий раз откроется»
мог бы молча сломаться. В `visitedCounts` пишет только движок.
Инкремент — в трёх реальных точках входа в шаг: `start()`, `chooseStep()`, `progress()`.

**`nextCondition` — автопереход без игрока.**
Мир поворачивает квест сам: «есть предмет X → шаг Y, иначе Z».
Реализована **пара** полей (`nextCondition` + `nextOnFalse`), а не список
`autoNext` из справочника: для сценариев «выиграл/проиграл» двух веток
достаточно, три и более выражаются через `And`/`Or`/`Not`.

**Семантика остановки (важно):** шаг, чьё `nextCondition` ложно, а `nextOnFalse`
не задан, **не продвигается и не завершает квест** — он ждёт следующего события.
Это принципиально отличается от «шаг завис — это баг контента» в справочнике.
Разведено через `isTerminalStep = nextStepId == null && nextCondition == null`.

### 2.6. Четыре «мёртвых» дефекта, найденных при реализации

Каждый был скрытым: фича выглядела рабочей, но не работала ни разу.

| Дефект | Корневая причина | Исправление |
|---|---|---|
| `FinaleCondition.StepVisited` никогда не давал `true` | `visitedStepsProvider` везде `null` по умолчанию; без провайдера условие — `false` | `ActivityDetailHost.resolveFinale` передаёт реальный счётчик |
| Флаг из `onComplete` не виден `nextCondition` | `SET_FLAG` уходит в `pendingActions` и применяется слоем игрока **после** движка | `effectiveFlags = playerFlags + stepFlags` |
| Ложное условие без `nextOnFalse` **завершало квест** | `nextStepId == null` означало одновременно «терминал» и «нет перехода» | `isTerminalStep` + `isStalled` |
| `advanced = true` при остановке | флаг выставлялся безусловно в конце итерации | `advanced = !isStalled` — иначе публикуется несуществующий `StepChanged` |

---

## Часть 3. Порядок работ

### 3.1. Что осталось (пересобрано по фактам кода)

| # | Задача | Дней | Разблокирует | Статус |
|---|---|---|---|---|
| ~~1~~ | ~~`Choice.condition` + `hideIfLocked`~~ | — | 8+ квестов | ✅ `c847eddc` |
| ~~2~~ | ~~`STEP_VISITED` + `visitedCounts`~~ | — | 5+ (Борзухан, Лабиринт, Ксенолог) | ✅ `6fe4a712` |
| ~~3~~ | ~~`Step.nextCondition` + `nextOnFalse`~~ | — | 3+ (Ксенолог, Легкая работа) | ✅ `19f72cf3` |
| **4** | `INPUT` + `stringStats` | 1 | Ксенолог (пароль 8), Парк, Психушка | ✅ **СДЕЛАНО** |
| **5** | `INPUT_SEQUENCE` | 1 | Эдельвейс, Парк, Амнезия | ✅ **СДЕЛАНО** |
| **6** | `PlayerState.attempts` (поверх `repeatable`) | 1–2 | все (повторы с вариациями) | ✅ **СДЕЛАНО** |
| **7** | `CommandKind.QUEST_*` + `ROLL_RANDOM` | 1.5 | 15 из 20 (без лога — половина пользы) | ✅ **СДЕЛАНО** |
| **8** | TD-237 A+B: `locationId`, `objective`, `CHECK_LOCATION` | 1 | 10+ (пространство) | ✅ **СДЕЛАНО** |
| **9** | TD-237 C: `QuestStage` + `ADVANCE_DAY` двигает стадию | 1 | 6+ (стареющие) | ✅ **СДЕЛАНО** |
| **10** | `weeklyReset` + `SUM_OF_STATS` | 1 | Таксист, Лыжный курорт, Выборы | ✅ **СДЕЛАНО** |
| **11** | `TICK_STAT` | 0.5 | Эдельвейс, Стелс, Музыка | ✅ **СДЕЛАНО** |
| **12** | `resources`/`socialEnabled` + валидатор | 1.5 | «квест без выгорания» | ✅ **СДЕЛАНО** |
| **13** | `Minigame` контракт + реестр + `BomberGame` | 2.5 | **класс C** — 8+ мини-игр | ☐ |
| **14** | UI: цель над сценой, маркер карты, индикатор стадии | 1 | играбельность | ☐ |
| **15** | `RandomChance.modifier` | 0.25 | Ралли, Пицца | ✅ **СДЕЛАНО** |
| **18** | Интерполяция текста + подсветка по типу | 2 | **все** квесты | ✅ **СДЕЛАНО** |
| **16** | `Step.sync: Boolean` + тест соло-паритета | 0.5 | разметка кооп-точек в контенте | ✅ **СДЕЛАНО** |
| **17** | Кооп-барьеры: `GroupActivity` + `TeamState` + `syncArrivals` | 3–4 | чередование PARALLEL/SYNC | **Фаза 4b** |
| — | `StatEquals` | **не делать** | выражается через `StatBetween [n,n]` | — |

**Остаток: ~14 дней.** MVP «любой сюжетный квест» (классы A+B) — пункты 4–8 ≈ 4.5 дня.

### 3.2. Почему `CommandLog` стоит раньше `ROLL_RANDOM`

**Проверено по коду:** `CommandKind` (`replay-model/.../LoggedCommand.kt`) содержал
12 констант, и **все про корабль и бой**. Ни одной квестовой команды не было.
Следствие: **ни одно квестовое действие не попадало в реплей-лог** — TD-230
закрыт для полёта и боя, активность в него не входила вообще.

**Сделано (пункт 7):** `QUEST_INPUT`, `QUEST_CHOICE`, `QUEST_STEP`, `QUEST_ROLL`.
Пишутся только после успешного действия (заблокированный выбор не оставляет
следа в логе), через общий хелпер `logQuestCommand`, который не бросает —
сбой записи это потеря реплея, а не сессии.

**Найден побочный дефект:** `AutoSaveCoordinator` получал **свежий** `CommandLog()`,
а `SystemSession` создавал свой собственный. То есть автосейв сохранял **пустой лог**.
Теперь экземпляр один на всю сессию: его пишут и сессия, и `ActivitySlices`,
и его же сохраняет автосейв. Закреплено `SharedCommandLogTest`.

**`ROLL_RANDOM`** — seeded-ролл в `questStats`. Seed — хеш от
`(activityId, текущий шаг, rollId)`, а не последовательный `Random`:
при последовательном вызове результат зависел бы от того, сколько
других действий стоит выше в списке, и реплей разошёлся бы.

### 3.3. `Activity.repeatable` уже работает

Справочник предлагает `ActivityAttempt` как новую сущность, но флаг уже есть
и уже работает (`ActivityEngine.start:120`):

```kotlin
if (!activity.repeatable && currentState.isCompleted(activityId)) {
    return currentState
}
```

В контенте `repeatable: true` стоит у 4 из 9 активностей.

**Чего действительно не хватает** — не флага, а **истории попыток**.
Добавлено (пункт 6): `ActivityAttempt` / `AttemptLog` в `PlayerState.attempts`.

```kotlin
data class ActivityAttempt(activityId, attemptNumber, closedAtTick, finaleId)
data class AttemptLog(attempts: List<ActivityAttempt>) {
    fun countFor(activityId): Int
    fun nextAttemptNumber(activityId): Int   // первая — 1
    fun isCooldownOver(activityId, nowTick, cooldownDays, ticksPerDay): Boolean
}
```

**Где пишется:** в единственной точке записи состояния — `ActivitySlices.writeActivities`.
Если бы вызов дублировался в `chooseStep`/`submitInput`/`processEvent`,
один из них обязательно забыли бы, и `attemptNumber` для части квестов
остался бы 1 навсегда. Запись идёт по **разнице** `completed` до и после,
поэтому повторный вызов дубля не даёт.

**Длина дня — не константа.** В проекте день — это
`GameTime.SECONDS_PER_DAY / secondsPerTick` тиков, а `secondsPerTick`
живёт в сейве. Поэтому `isCooldownOver` принимает `ticksPerDay` снаружи,
а не угадывает его — иначе magic-число разошлось бы с реальным временем.

**Скрытая связь:** при повторном старте создаётся новый `ActiveActivity` →
`visitedCounts` пуст. Это правильно, но означает, что `STEP_VISITED` **не может
отличить первое прохождение от второго**. Для «NPC помнит» нужен `attemptNumber`.

### 3.4. TD-237: пространство и время квеста (пункты 8–9)

Шаг теперь знает **где** он происходит и **что игрок должен сделать**,
а квест умеет **стареть**.

```kotlin
// Step
@JsonProperty("locationId") val locationId: String? = null,   // system:<id> | facility:<id>
@JsonProperty("objective")  val objective: ObjectiveSpec? = null,

// ActiveActivity
@JsonProperty("stage")               val stage: QuestStage = QuestStage.FRESH,
@JsonProperty("stageChangedAtTick")  val stageChangedAtTick: Long = 0L,

// Activity
@JsonProperty("stageRules") val stageRules: StageRules? = null
```

**Отдельного реестра локаций нет.** `system:<id>` и `facility:<id>` уже есть
в мире (`StarSystem`/`Facility`); третий список неизбежно разошёлся бы с ними.
Проверка «игрок здесь» — `ConditionType.CHECK_LOCATION` + предикат
`locationProvider`, который передаёт вызывающий слой. `:activity-engine`
от мира не зависит и зависеть не должен — иначе сломается `LayerRulesTest`.

**`objective` — только UI.** В проверке не участвует: логика живёт в
`condition`. Два источника правды разошлись бы при первой правке контента —
поправили условие, забыли текст, игрок видит одно, квест требует другого.

**Стадия — не в `questStats`.** Туда пишет и автор квеста (`SET_QUEST_STAT`),
и стадию можно было бы перетереть из JSON — «квест стареет» молча
перестало бы работать.

**Границы:** `freshDays = 2` означает, что дни 0 и 1 ещё `FRESH`,
а день 2 — уже `STALE`. Порог — «сколько полных дней прошло», а не
«какой сейчас номер дня»: так формула не зависит от нумерации.

**Пустые правила = не стареть.** Без явной ветки `!isEnabled -> FRESH`
`StageRules(0,0)` дал бы `CLOSED` на любой день (0 < 0 ложно, 0 < 0 ложно
→ `CLOSED`), и квест без объявленных правил закрывался бы сразу.
Поймано тестом `zero rules mean never stale`.

**Стадия двигается только на границе дня** — внутри `applyQuestActions`
после `ADVANCE_DAY`, а не на каждом событии. Иначе квест стал бы `STALE`
посреди того же дня, и игрок не понял бы почему.

**`stageChangedAtTick` обновляется только при реальной смене** — чтобы UI
отличил «только что стало STALE» от «висит в STALE третий день».

---

## Часть 3.5. Кооп-барьеры (`Step.sync`) — предложение и сверка с кодом

Предложена модель чередования: игроки идут **параллельно и независимо**,
периодически сходясь в **точки сбора** (`barrier`).

```
Шаг 1 (PARALLEL) — A собирает улики, B врёт свидетелю
Шаг 3 (SYNC)     — все у сейфа, общее действие: вскрыть
Шаг 5 (SYNC)     — финал, общий
```

**Модель правильная.** Но оценка «1 день» верна только для **модели**, и
проверка кода это подтверждает — с тремя важными оговорками.

### 3.5.1. Что подтверждено кодом

| Утверждение | Факт |
|---|---|
| `Step.sync` отсутствует | ✅ в `activity-model` нет ни одного поля со `sync` |
| `TeamState` отсутствует | ⚠️ есть **только в документах** (`WORK-BREAKDOWN`, этот файл); в коде нет |
| `acceptedPlayers` отсутствует | ✅ ноль совпадений по проекту |
| Сеть не готова | ✅ Фаза 5 не начата; `NetworkTransport` — интерфейс без реализации |

### 3.5.2. Что модель пропускает (важно)

**`ActivitySlices` — синглтон на одного игрока.** `playerId` захардкожен
как `"local_player"` (`SessionSlices.kt:142`), и весь слайс держит
**один** `PlayerEngine` и **один** `ActivityState`.

Следствие: `syncArrivals: Map<stepId, Set<playerId>>` некуда положить —
нет сущности «группа». Это не «+0.25 дня», это задача, которая
**не решается без Фазы 4b**: нужен `GroupActivity` с несколькими
`PlayerEngine` и `TeamState` как агрегатом.

`MultiplayerEngine` уже умеет `startTurnBased` / `startBg3` и знает
список `players`, но **квестовый слой о нём не знает вообще** —
связи нет ни в одну сторону.

### 3.5.3. Скорректированная оценка

| Часть | Реально | Зависит |
|---|---|---|
| `Step.sync: Boolean` + дефолт `false` | 0.25 дня | — |
| Тест соло-паритета | 0.25 дня | — |
| `GroupActivity` + `syncArrivals` | 2–3 дня | **Фаза 4b** (`TeamState`) |
| Правило активности `SYNC`-шага | 0.5 дня | предыдущее |
| Событие `quest.sync_reached` | 0.25 дня | EventBus есть |
| Реальная синхронизация | Фаза 5 | сеть |

**Можно сделать сейчас (0.5 дня):** поле `Step.sync` + тест, что оно
**не влияет ни на что** в соло. Это фиксирует структуру контента заранее,
и квесты можно размечать точками сбора уже сегодня.

**Нельзя сделать сейчас:** всю барьерную логику — она требует группы.

### 3.5.4. Четыре ловушки — с ответами

| Ловушка | Решение | Где |
|---|---|---|
| **Отвал на sync-точке** | Политика, не код. Для MVP: таймаут + `sync_reached(timeout)`. Записать в дизайн до кода | дизайн |
| **Отклонил приглашение** | Удалять из `acceptedPlayers` и **пересчитывать** барьер (не ждать вечно) | Фаза 4b |
| **Разные личные статы на входе** | sync-шаг читает **только `TeamState`**, не личные статы | Фаза 4b |
| **Соло-паритет** | Тест: квест с `sync`-шагами в соло проходит так же, как без них | **сейчас** |

Третья ловушка — та же, что уже ловили с `pendingChat` и `STEP_VISITED`:
если результат зависит от того, кто нажал первым, кооп недетерминирован.

### 3.5.5. Режимы общего действия

| Режим | Когда |
|---|---|
| **WAIT_ALL + хост решает** | ✅ MVP (Фаза 4b) |
| **VOTE** | отложить |
| **CONTRIBUTE** | отложить |

`WAIT_ALL` + общий `questStats` на sync-шаге покрывает большинство сценариев
(«все собрались, капитан решает»).

### 3.5.6. Что делать

1. ✅ **Сделано (пункт 16):** `Step.sync: Boolean = false` + `syncSatisfied(arrived, accepted)`
   + 9 тестов модели + сквозной тест соло-паритета на реальном контенте.
2. **Фаза 4b (3–4 дня):** `GroupActivity` + `TeamState` + `syncArrivals`
   + правило активности + событие.
3. **Фаза 5:** реальная синхронизация через сеть.

**Что даёт сделанное сейчас:** контент можно размечать точками сбора уже
сегодня (`"sync": true` в `detective_case.json` на шаге обвинения),
при этом поведение соло не меняется ни на байт — это закреплено тестом.

**Контракт, который обязана сохранить Фаза 4b:** `syncSatisfied` —
единственная точка ответа на вопрос «барьер пройден?». Второй способ
означал бы два источника правды для одного решения.

**Главное правило:** sync-шаг читает только `TeamState`. Иначе кооп будет
недетерминированным — тот же класс, что `pendingChat` и `STEP_VISITED`.

### 3.6. Менеджмент-квесты: `weeklyReset` + `SumOfStats` (пункт 10)

```kotlin
// Activity
@JsonProperty("weeklyReset") val weeklyReset: List<String> = emptyList()

// FinaleCondition
SumOfStats(stats: List<String>, min: Int, max: Int)
```

**`SumOfStats` — не дубль `StatBetween`.** `StatBetween` про **один** стат.
Проверить «ровно 104 страницы» через него нельзя: «каждая рубрика
от 0 до 104» допускает перекос (104 в одной, 0 в остальных).
Условие на сумму такого не допускает.

Кто хочет и баланс, и итог — комбинирует через `And`:
`And(SumOfStats(104), StatBetween(news, 0, 40))`. Это одна композиция,
а не два разных механизма.

**Пустой `stats` → `false`, а не «сумма 0».** Условие без статов ничего
не проверяет; молча давать `true` значило бы пропустить шаг по ошибке
контента.

**`weeklyReset` — только на границе недели** (дни 7, 14, 21…), и только
если день реально сменился. Иначе сброс стирал бы накопленное на каждом
шаге, и менеджмент-квест стал бы непроходимым.

**Системные статы защищены кодом:** `SYSTEM_QUEST_STATS = {current_day,
night_simulated_day}`. Обнуление `current_day` откатило бы календарь квеста
назад, и `ADVANCE_DAY` начал бы считать день заново.

Тесты: 8 в `SumOfStatsTest`, 9 в `WeeklyResetTest` — включая границы
(день 1, 5, 7, 14), идемпотентность повторного прохода и защиту
системных статов.

### 3.7. Убывающий ресурс: `TickStat` (пункт 11)

```kotlin
// Step
@JsonProperty("tickStats") val tickStats: List<TickStat> = emptyList()

// модель
data class TickStat(stat: String, amount: Int)
```

Нужен квестам с исчерпаемым ресурсом: «Эдельвейс» — кислород
на поверхности, «Стелс» — боеприпасы, «Музыка» — время.

**Почему не `ADD_QUEST_STAT` на каждом шаге:** при двенадцати шагах это
двенадцать действий в JSON, и вставка нового шага в середину молча
выпадает из цепочки.

**Главное свойство — защита от фарма.** Тик применяется только при
`visitCount == 0`, то есть до инкремента текущего входа. Без этой
проверки точка возврата стала бы источником ресурса: игрок ходит
туда-обратно и бесконечно восстанавливает кислород. Закреплено тестом
`many round trips never drain or refill the resource`: пять кругов —
один тик.

**Кламп в 0 снизу:** отрицательный кислород — это ошибка модели,
а не долг.

**Системные статы защищены:** `tickStat` на `current_day` сломал бы
и календарь, и стадию — отсекается тем же `SYSTEM_QUEST_STATS`,
что и `weeklyReset`.

Тесты: 9 в `TickStatTest`.

### 3.8. Шанс, зависящий от стата: `RandomChance` (пункт 15)

```kotlin
RandomChance(
    chance = 50,                 // базовый шанс, проценты
    rollId = "overtake",
    modifierStat = "car_speed",  // какой стат сдвигает шанс
    modifierPerPoint = 2,        // сколько пунктов за единицу стата
)
```

Без модификатора `RandomChance` умеет только «50% всегда», а в SR2 шанс
зависит от выбора игрока: обгон на лучшей машине должен проходить чаще.

**Кламп 0..100 обязателен.** Без него 10 пунктов стата при `perPoint = 15`
дают 150%, и условие становится «всегда истинно» там, где автор задумывал
рискованный бросок. Это тот же класс, что `BURNOUT_CAP`: число, влияющее
на исход, выходит за объявленную шкалу.

**Детерминизм сохранён:** `chanceFor` только сдвигает порог, а сам ролл
по-прежнему хеш от `(questId, stepId, day, rollId)` — порядок вычисления
условий на результат не влияет.

Тесты: 11 в `RandomChanceModifierTest`, включая статистическую проверку
«больше стата — не меньше успехов» на 200 разных seed'ах.

### 3.9. Отключаемые механики: `MechanicsConfig` (пункт 12)

```kotlin
// Activity
@JsonProperty("mechanics") val mechanics: MechanicsConfig? = null

// модель
enum class QuestMechanics { SLEEP, RESOURCES, DICE, SOCIAL }
```

**Что было сломано.** Движок **навязывал** механики: `NO_SLEEP` писал
`burnout` напрямую, минуя конфиг. Детектив с одним инвентарём выгорал,
хотя выгорание ему не нужно вовсе.

**Три уровня, а не один флаг:** `null` — всё включено (старый контент
не трогаем); заданный список — включается только перечисленное;
пустой список — выключено всё.

**Почему список, а не три булевых:** четвёртая механика в будущем —
это значение в списке, а не новое поле в каждом JSON.

**Страж универсальности:** тест `quest with sleep disabled never gains burnout`
прогоняет квест с `enabled = [DICE]` через `NO_SLEEP` и проверяет,
что в `questStats` **нет ни `burnout`, ни `energy`, ни `no_sleep_nights`**.
Плюс контрольные тесты: с `SLEEP` выгорание пишется, без конфига
поведение прежнее.

Это тот же класс, что `pendingChat` и `STEP_VISITED`: код пишет туда,
куда не должен, и ловится только конкретным тестом.

Тесты: 8 в `MechanicsIsolationTest`.

---

## Часть 3.10. Интерполяция текста и подсветка (пункт 18)

Текст шага показывает **живое состояние**: не «у вас есть кредиты», а
«у вас **350** кредитов», где 350 подсвечено золотым.

```
{credits}              деньги игрока           — золотым, жирным
{stat:burnout}         стат квеста             — циановым
{rep:pirates}          репутация, со знаком    — зелёным / красным
{flag:tutorial_done}   да / нет                — серым
{item:red_card}        есть / нет              — фиолетовым
{name:npc:sidorov}     имя NPC                 — циановым
{name:faction:pirates} имя фракции             — циановым
{day}                  день квеста             — серым
```

### Почему резолв при рендере, а не при загрузке контента

Если подставить значения один раз при создании шага, текст замрётся:
«350 кредитов» не изменится, когда игрок потратит 100. Резолв идёт на
каждый показ. Детерминизм сохраняется: состояние детерминировано
(`CommandLog`), значит одинаковый state даёт одинаковый текст.

Ключ `remember` в UI включает `credits` и `reputation` — иначе после
покупки текст остался бы прежним до смены шага.

### Почему `ResolvedText`, а не строка

Резолвер возвращает **фрагменты с типом**: UI красит по типу, тесты
проверяют по типу. Плоская строка потеряла бы информацию о том, что
именно было подставлено, и восстанавливать её пришлось бы разбором
обратно — хрупко.

### Неизвестный плейсхолдер **не исчезает**

`{credits_total}` остаётся в тексте как есть и попадает в `unknown`.
Молчаливая замена на пустую строку скрыла бы ошибку одновременно
от игрока и от валидатора.

`PlaceholderValidator` ловит в контенте: неизвестный тип, отсутствие
обязательного аргумента, лишний аргумент — всё **ERROR**, потому что
фигурные скобки в тексте видит каждый игрок.

### Что НЕ проверяется

Наличие данных на ошибку не считается: у игрока может не быть репутации
с фракцией — это состояние мира, а не дефект контента.

### Форма: пробел, которого не видно

Пробелы внутри скобок — часть форматирования, а не данных: `{ credits }`
разбирается как `credits`. Пустые скобки `{}` и незакрытая `{credits`
не ломают рендер: текст выводится как есть.

### Тесты

| Файл | Тестов | Что покрывает |
|---|---|---|
| `PlaceholderResolverTest` | 20 | все типы, знаки, `null` vs `0`, неизвестные, экранирование `{{...}}`, `extract` для валидатора |
| `PlaceholderValidatorTest` | 17 | ошибки формы, обход всех текстовых полей, что не является ошибкой |
| `PlaceholderRendererTest` | 12 | стили по типу, `AnnotatedString`, актуальность при смене состояния |

**Суммарно 49 тестов.**

---

## Часть 4. Универсальность + мини-игры

### 4.1. SR2-квесты — три класса, а не один

| Класс | Примеры SR2 | Что нужно | Есть |
|---|---|---|---|
| **A. Сюжетный граф** | Министерство, Водитель, Легкая работа, Амнезия | шаги, условия, выборы, предметы, флаги | ✅ есть |
| **B. Сюжет + гейтинг опций** | Банкет, Пицца, Выборы, Сваркок, Ксенопарк | + условие на **выборе**, счётчики | ✅ есть (пункты 1–3) |
| **C. Мини-игра** | **Бомбер**, Мастер Иике-Бааны, Глубина, Цитадели, Плазмошашки, Элус | собственная симуляция с ходами | ❌ **нет** |

**Вывод:** классы A и B закрыты. Для класса C нужен отдельный слой,
и это архитектурное решение, а не «ещё одно поле в Step».

### 4.2. `Step.minigame` — слой мини-игр

```kotlin
@JsonProperty("minigame") val minigame: MinigameRef? = null,

data class MinigameRef(
    val gameId: String,                        // "bomber", "citadels"
    val configId: String? = null,              // ключ в content/minigames/
    val onWin: List<Action> = emptyList(),
    val onLose: List<Action> = emptyList(),
    val onAbort: List<Action> = emptyList(),
)
```

**Контракт** (чистая функция, как `resolveFire`):

```kotlin
interface Minigame<C, S, M> {
    fun initial(config: C, seed: Long): S
    fun legalMoves(state: S): List<M>
    fun apply(state: S, move: M): S
    fun outcome(state: S): MinigameOutcome?   // null = игра продолжается
}
```

Три следствия, которые делают это правильным:

1. **`ActivityEngine` не меняется** — видит только `outcome`.
2. **Мини-игры детерминированы** — `seed` из сейва, как у `RandomChance`.
3. **Мини-игры не импортируют `:activity-model`** и наоборот — `LayerRulesTest`.

### 4.3. «Бомбер» как доказательство полноты

| Правило SR2 | Чем выражается |
|---|---|
| Карта 5×5, тип урона по сектору | `config.grid: List<List<Set<DamageType>>>` |
| 8 отравляющих / 3 сейсмических / 4 термических | `config.ammo: Map<DamageType, Int>` |
| Ветер 1-5 = снос 0; 6-7 = 0-1; 8-12 = 1; … | `config.windDrift: List<WindBand(min, max, drift)>` — **данные** |
| Ветер меняется ≥ 3 мин | `config.windChangeMinTicks` |
| Выстрел 3 мин, полёт на сектор 1 мин + 1 топливо | `config.shotTicks`, `config.moveTicks`, `config.moveFuel` |
| Д2 сейсмическим = мгновенный проигрыш | `config.hazardCells: List<Hazard(cell, damageType)>` |
| Повторное попадание не даёт эффекта | `config.noDoubleHit: Boolean` |

**Ни одного правила в `.kt`.** `BomberGame` — 40 строк арифметики над конфигом.
Это и есть тест универсальности: если «Бомбер» выражается целиком в JSON,
то и остальные 33 квеста выражаются.

### 4.4. Что НЕ делать

| Соблазн | Почему нет |
|---|---|
| Полноценный скриптовый язык (Ink/Twine) | Движок движка. Граница — «любой SR2-класс», не «любая проза» |
| Мини-игры **внутри** `ActivityEngine` | Станет god-object на 3000 строк |
| Списки/коллекции в `questStats` | 3 флага вместо списка из 3 — читаемо |
| Строковые переменные как тип | Int + один string-слот для пароля покрывают 95% |
| Универсальная физика для «Глубины» | Батискаф — один `Minigame` с 4 параметрами |
| «Прогресс-бар на каждый шаг» | Возвращает визуальную новеллу |
| `StatEquals` | Третий способ сказать то же, что `StatBetween [n,n]` |

---

## Часть 5. Сверка внешнего справочника с кодом

Внешний справочник примитивов разобран постатейно. Ниже — что из него
**можно** брать и что **нельзя**.

### 5.1. Сводка по 13 примитивам справочника

| # | Примитив | Справочник | Факт в коде | Вердикт |
|---|---|---|---|---|
| 1.1 | `Choice.condition` | 🔴 нет | `condition: FinaleCondition?` + `hideIfLocked` | ✅ **СДЕЛАНО** |
| 1.2 | `ROLL_RANDOM` | 🔴 нет | `ActionType` не содержит | ✅ отсутствует |
| 1.3 | `INPUT_SEQUENCE` | 🔴 нет | нет ни поля, ни типа | ✅ отсутствует |
| 1.4 | `ActivityAttempt` | 🔴 нет | `Activity.repeatable` **уже работает** | ⚠️ уточнение |
| 1.5 | `SUM_OF_STATS` | 🔴 нет | нет | ✅ отсутствует |
| 2.1 | `INPUT` + `STAT_EQUALS` | 🔴 нет | `stringStats` нет | ✅ отсутствует |
| 2.2 | `STAT_EQUALS` | 🟡 нет | `StatBetween [n,n]` покрывает | ⚠️ **не делать** |
| 2.3 | `StepVisited` | 🟡 нет | `ConditionType.STEP_VISITED` | ✅ **СДЕЛАНО** |
| 2.4 | `Step.next + condition` | 🟡 нет | `nextCondition` + `nextOnFalse` | ✅ **СДЕЛАНО** |
| 2.5 | `TICK_STAT` | 🟡 нет | нет | ✅ отсутствует |
| 2.6 | `weeklyReset` | 🟡 нет | нет | ✅ отсутствует |
| 2.7 | `RANDOM_CHANCE` + мод | 🟡 нет | `RandomChance(chance: Int, rollId)`, **без модификатора** | ⚠️ частично |
| 2.8 | `HAS_ITEM` | 🔴 нет | `FinaleCondition.ItemHeld` | ⚠️ **уже есть** |

### 5.2. Две фактические ошибки справочника

**`Step.onEnter` не существует.** Справочник ссылается на него пять раз
(§1.2, §1.5, §2.4, §2.5, таблица), и треть его примеров построена на нём.
Проверено поиском по `activity-model`: поля `onEnter` нет ни у `Step`,
ни у `Activity`. Есть только `Step.onComplete` и `Choice.onComplete`.
Примеры с `ROLL_RANDOM` на входе в шаг **не заработают** — их надо
переписывать на `onComplete` выбора, ведущего в шаг.

**`CommandKind.QUEST_*` не существует.** См. [Часть 3.2](#32-почему-commandlog-стоит-раньше-roll_random).

### 5.3. Расхождения по именам (брать из кода, не из справочника)

| Справочник | Код |
|---|---|
| `visitCounts` | **`visitedCounts`** |
| `"stepId"`, `"min"`, `"max"` в `STEP_VISITED` | **`visitedStepId`, `visitedMin`, `visitedMax`** |
| `"type": "HAS_ITEM"` | **`"type": "ItemHeld"`** |
| `ConditionEvaluator.evaluate(...)` | `evaluateFinaleCondition(...)` + `matchCondition(...)` |
| `buildVisibleChoices(step, state)` | `isChoiceAvailable(activity, active, choice, ...)` |
| `chance: 0.5` (дробь) | `chance: Int` (проценты 0..100) |
| `autoNext: [...]` (список) | `nextCondition` + `nextOnFalse` (пара) |

### 5.4. Что справочник упускает, но важно

- **`StepVisited` не должен срабатывать на первом прохождении после повтора.**
  Закрыто тем, что `visitedCounts` живёт в `ActiveActivity`: при повторном
  старте создаётся новый — счётчик обнуляется естественно, без кода сброса.
- **`HAS_ITEM` и `Choice.condition` — это не два примитива.** `ItemHeld`
  уже внутри дерева условий.
- **Нужен `stringStats`** для строкового ввода (`Map<String,String>` рядом
  с `questStats: Map<String,Int>`).

---

## Часть 6. Обоснования решений

### 6.1. ViewSwitcher — почему в 4a, а не после

Страх про TD-36 снимается: ViewSwitcher — это не сериализация `@Composable`
и не «UI в JSON». Тот же panel registry, что в 4a, просто панель-контейнер
с табами.

```
PanelType → ChatLog, TerminalStream, Actions, SocialWizard, Stats,
            StatusAlerts, Inventory, PlayerList, ViewSwitcher
ViewType  → ChatView, ImageView, MapView, TerminalView
```

Незарегистрированный ViewType → ошибка валидации. ImageView берёт
`currentStep.imageId`, MapView — `SystemMapView` (TD-76), ChatView — ChatLog.
~80 строк Compose + ~40 строк ImageView, +1 день к 4a.

### 6.2. imageId живёт в шаге, не в панели

Панель одна на весь квест, а картинок — сколько сцен.

```json
{
  "id": "d1_morning",
  "sceneText": "…",
  "imageId": "corelib.d1_morning",
  "variants": { "group": { "imageId": "corelib.d1_morning_group" } }
}
```

ImageView читает `currentStep.imageId` → `content/images/manifest.json` → путь.
- `imageId` нет → `content/images/quests/{questId}/default.png` или placeholder;
- `imageId` есть, файла нет → **ошибка валидатора при сборке контента**.

Смена картинки при шаге — бесплатно (Compose reactive на `currentStep`).
`variants` для картинок работает так же, как для choices.

### 6.3. linked-write — Фаза 7, после сети

1. **Кооп-семантика без сети не решается.** `GrantShipModule` в группе на 4 — кому?
2. **Каждый PlayerEngine отдельный.** Нужна синхронизация записи (5).
3. **Транзакции и откат.** Без seq и snapshot (5) откатывать некуда.
4. **Сейв-рассинхрон.** Квест-сейв и player-сейв — разные файлы, нужен `PendingRewards`.

Итог: quest + linked-read в 4a, linked-write — Фаза 7, Milestone M7.

---

## Часть 7. Мастер-промт по фазам

```
# OnCraft — мастер-промт по фазам (v17)

ПРОЕКТ: Kotlin 2.1.20, JVM 17, Gradle 8.13, 59 модулей, 2304 теста.
ПУТЬ: C:\\Users\\User\\IdeaProjects\\oncraft. Терминал: PowerShell 5.1, UTF-8.

## ГЛОБАЛЬНЫЕ ИНВАРИАНТЫ (в каждый промт)

- Не выдумывать поля/классы. Сверить сигнатуру по коду.
- Иммутабельные состояния. `ActiveActivity` и `PlayerState` — в одном update.
- `PlayerState.flags` — глобальные. Локальные — в `questStats`.
- `FinaleResolver` — чистый, без UI.
- Новое поле в сериализуемом классе -> default value. `@get:JsonIgnore` на computed.
- 1 баг = 1 коммит.
- Подписки/сетевые ресурсы — `AutoCloseable`.
- LLM пишет JSON против каталога, НЕ Kotlin.
- Логика квеста НЕ подписана на EventBus. EventBus — только UI-нотификации.
- `PanelType`/`ViewType` — закрытые sealed-иерархии в коде, НЕ сериализуются из JSON.
- ImageView без `config.imageId`. Читает `currentStep.imageId` -> `manifest.json`.

## ФАЗЫ

### Фаза 0 - Стабилизация (1-2 дня) - СДЕЛАНА
TD-140 (init questStats), TD-216 (ChatMessage), TD-217 (окно 40), TD-213 (1500 мс).

### Фаза 1 - Каталог примитивов, KSP (2-3 дня) - СДЕЛАНА
Модули:
  :primitive-annotation  - чистая аннотация @PrimitiveDoc (без тестов, без KSP)
  :primitive-catalog     - PrimitiveEntry + тесты каталога
  :primitive-catalog-ksp - KSP-процессор (генерирует GeneratedPrimitiveCatalog)
Генерирует content/catalog/primitives.json в build/.
Поле без аннотации -> "doc":"MISSING" -> валидация падает.
Секции: actions, conditions, flags, stats, socialActions, characters,
itemSources, panelTypes, viewTypes, images.
Diff-тест: перегенерация == закоммиченный файл.

### Фаза 2 - Дни как данные (2 дня) - СДЕЛАНА
ADVANCE_DAY примитив, NO_SLEEP читает порог из stats,
миграция corelib.json (d0..d5 -> граф с ADVANCE_DAY), ночной лор по day/seed.

### Фаза 3 - Финалы как данные (3 дня) - СДЕЛАНА
Condition sealed (FlagSet, FlagNotSet, StatAbove, StatBetween,
And, Or, Not, RandomChance, StepVisited, ItemHeld), FinaleSpec в JSON,
Generic FinaleResolver (priority desc, first true), RandomChance seeded,
тест паритета SOLO==GROUP(1).

### Фаза 4a - Panel Registry + ItemSource + ViewSwitcher (4-5 дней) - СДЕЛАНА
ItemSource + QuestInventory + LinkedInventory (read-only),
Query/Command примитивы (CHECK_ITEM, GRANT_QUEST_ITEM), PanelType/ViewType
реестры, quest-screen.json, ViewSwitcher, ImageView, MapView,
EventBus QuestItemGrantedEvent (только UI), валидатор.

### Фаза 4b - SOLO/GROUP (4-5 дней) - M4 - пост-релиз
Participant sealed (Bot/Player), SocialSessionOrchestrator на List<Participant>,
TeamState (flags, aggregates), participantStats migration,
inline variants, FinaleResolver.mode SOLO|GROUP.

### Фаза 5 - Сеть MVP (5-7 дней) - M5 - пост-релиз
RoomSession (комнаты, host election, seq, snapshot, AutoCloseable),
NetworkClient/NetworkServer, StepChanged(seq, nextStepId), ChatMessage по WS,
WitnessResolver по stepId, LLM-кэш на хосте.

### Фаза 6 - LLM + voices/NPC (6-8 дней) - M6 - пост-релиз
Кэш на хосте (ключ: questId, stepId, day, seed), voices JSON,
npcRef -> голос с fallback, контракт LLM-выхода, :content-validator,
граф-валидатор достижимости.

### Фаза 7 - linked-write (4-5 дней) - M7 - пост-релиз
GRANT_SHIP_MODULE, REMOVE_SHIP_MODULE, GRANT_PLAYER_ITEM,
REMOVE_PLAYER_ITEM, GRANT_CREDITS. Transaction log,
idempotent по (stepId, transactionId), атомарность под mutex,
откат при reset, кооп target participantId|"team", PendingRewards при загрузке.

## СВОДКА
0: 1-2 | 1: 2-3 | 2: 2 | 3: 3 | 4a: 4-5 | 4b: 4-5 | 5: 5-7 | 6: 6-8 | 7: 4-5.
Итого 31-40 дней.
После Фазы 3 (~8 дней) — «финалы без кода».
После 4a (~13 дней) — «панели/табы/инвентарь/картинки из JSON».
```

---

## Часть 8. Согласование с другими roadmap

### 8.1. Роли документов

| Документ | Роль | Что решает |
|---|---|---|
| [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md) (этот) | **источник правды по активности** | фазы 0–7, примитивы, `PanelType`/`ViewType`, `ItemSource`, `linked-write` |
| [`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md) | источник правды по бою | боевой код, порядок 20.x, фазовая машина (TD-156) |
| [`ROADMAP.md`](ROADMAP.md) | общий план/статус проекта | порядок блоков A/B/C, чеклист, известные баги |
| [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md) | подчинён бою и активности | слоты, статы, `install/uninstall` |
| [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) | подчинён всем трём | берёт зависимости, ничего не назначает первым |

### 8.2. Что изменилось после согласования

1. **Фаза 4a — инвентарь в квестах НЕ зависит от `INVENTORY-ROADMAP`.**
   `ItemSource` работает на `questStats` внутри `ActiveActivity` и read-only
   чтении инвентаря. Ни `ShipStatsCalculator`, ни операции над слотами не блокируют 4a.
2. **Фаза 7 — единственная точка стыка с `INVENTORY-ROADMAP`.** `GRANT_SHIP_MODULE`
   вызывает доменные операции, а не правит слоты напрямую. **Не наоборот** —
   INV шаг 2 не ждёт Фазу 7.
3. **Фазы 0–6 не требуют ни боя, ни инвентаря.** Квесты живут в
   `questStats`/`PlayerState.flags`, EventBus — только UI.
4. **Связь с Living World — только через события.** `PUBLISH_EVENT` — примитив квестов.
   Прямой зависимости `:activity-model` → `:world-model` нет и не будет.
5. **`imageId` и боевые статы не пересекаются.** `Step.imageId` — только картинка.

### 8.3. Место в общем порядке

```
INVENTORY шаги 0–2  →  COMBAT (фазовая машина, 20.x)  →  ACTIVITY фазы 0–3
   → ACTIVITY 4a/4b  →  INVENTORY шаг 4 (эффекты)  →  ACTIVITY 5–7
   →  ECONOMY (блок C)  →  LIVING WORLD
```

Приоритет при конфликте: **боевой баг, ломающий игру, важнее любой фазы активности.**

---

## Часть 9. Правила, тесты, риски

### 9.1. Правила

- **Число, влияющее на исход, живёт в JSON.** Соблюдено для кубика
  (`StatRollSpec.dieSize`, `critMin`, `failMax` — всё в `content/stats/corelib.json`).
  **Нарушено** для `BURNOUT_CAP = 200` в `ActivitySlices` и порогов `NO_SLEEP`.
  Это дефект data-driven, а не «пока так».
- **Квест не импортирует боевые/мировые классы.** Реагирует на события,
  не вызывает методы. Проверяется `LayerRulesTest`.
- **Action меняет состояние, Condition — нет.** Если проверка мутирует — это ошибка слоя.
- **Правило остановки движка:** правка движка — только если без неё квест
  **физически невозможен**. Всё «с этим лучше» — в бэклог.
- **Примитив — то, что повторяется в 3+ квестах.** Не добавлять, пока третий
  квест не потребует того же.
- **Проверку ставить в движке, не только в UI.** `choiceId`/ввод приходят
  из клиента и недоверенны.

### 9.2. Тесты, покрывающие сделанное

| Файл | Тестов | Что покрывает |
|---|---|---|
| `ChoiceConditionTest` | 13 | гейтинг: флаги, статы, `And`, `ItemHeld`, пустые флаги, round-trip, отказ движка |
| `ChoiceConditionContentTest` | 7 | **реальный JSON**: детектив, цикл `witness_loop`, развилка `professor_door`, совместимость всех 9 активностей |
| `StepVisitedTest` | 10 | счётчик при старте/переходах/возвратах, `min`/`max`, старый сейв, round-trip, гейт |
| `NextConditionTest` | 11 | безусловный переход, true/false, флаг из `onComplete`, остановка, терминал |
| `InputTest` | 15 | `InputSpec.normalize` (обрезка, `maxLength`, мусор), числа → `questStats`, текст → `stringStats`, гейтинг `StringEquals`/`StatBetween`, регистр, старый сейв |

Итого по Фазе 5: **57 тестов**.

**Тесты «на дурака»:**
- `locked choice is rejected even when its id is sent directly` — прямой вызов с
  заблокированным id не продвигает квест;
- `locked choice does not apply its onComplete actions` — побочные действия не уходят в очередь;
- `ItemHeld without provider is false not true` — без провайдера блокируем, а не открываем;
- в цикле: повторный выбор отвергается и **счётчик не растёт**.

### 9.3. Тесты, которые ещё нужны

| # | Тест | Что ловит |
|---|---|---|
| 1 | `INPUT` верный/неверный код | ввод |
| 2 | `CHECK_LOCATION` true/false | пространство |
| 3 | `FRESH → STALE` через `freshDays`, в логе `QUEST_STAGE` | стадия |
| 4 | Повторный `ADVANCE_DAY` в том же дне не двигает стадию | идемпотентность |
| 5 | `Minigame`: `initial → legalMoves → apply → outcome=Win` | контракт |
| 6 | `BomberGame`: ветер 10 → снос ровно 1 сектор | правила из конфига |
| 7 | `BomberGame`: Д2 + сейсмический → `Lose` | hazard |
| 8 | `resources: []` → `burnout` не появляется за прогон | **страж универсальности** |
| 9 | `LayerRulesTest`: `:minigame-*` не импортирует `:activity-model` | слои |

Тест 8 — самый важный: доказывает, что движок **не навязывает** механики.

### 9.2.1. Урок: измеряющий тест должен утверждать о числах, а не о времени

В ходе работы упал `ShipLodTest > lod makes the frame cheaper at a thousand ships`.
Разбор показал **два вложенных дефекта**, оба скрывались допуском.

**Дефект 1 — тест мерил не то.** `captureFrame()` в headless-режиме включает
растеризацию и синхронизацию Skia. При 1000 кораблях они доминируют
и полностью перекрывают разницу между 16 примитивами и одним:
замер дал **490.33 мс без LOD против 490.51 мс с LOD (1.0x)**.

**Дефект 2 — стенд был поставлен так, что LOD не работал вообще.**
Пороги считаются в пикселях от центра (`FULL` до 800px, `SPRITE` до 1200px),
а на канвасе 1280x720 максимальная дистанция — около 734px.
То есть **всё видимое попадало в `FULL`**, а `SPRITE`/`DOT` достигались
только за экраном, где куллинг всё равно убирает корабли.
По операциям было **16000 против 16000**.

**Исправление:**

1. Контракт — `estimateDrawOps(ships, useLod, viewport)` — детерминированное
   число операций отрисовки, без Skia и без CPU-шума.
2. Стенд расширен до 2600x2600, где все три уровня реально достижимы.
3. Время осталось в `build/lod-report.md` как наблюдение, не как утверждение.

**Результат:** 14416 → 5911 операций (**2.4x**), стабильно и воспроизводимо.

**Правило:** если тест утверждает о производительности — он должен считать
работу (операции, аллокации, вызовы), а не время. Время в CI означает
«насколько загружен агент», а не «насколько хорош код».

### 9.4. Риски

| Риск | Митигация |
|---|---|
| `visitedCounts` раздувает сейв | хранить только шаги, у которых есть `STEP_VISITED` |
| Мини-игра «протекает» в квест-логику | `MinigameOutcome` — единственный канал; `LayerRulesTest` |
| Мини-игра недетерминирована | `seed` из сейва; реплей сверяет только `outcome` |
| «Бомбер» окажется невыразимым | разобран по правилам в 4.3 — видно на этапе конфига |
| Рост `ActivityEngine` | новые примитивы — `when`-ветки по 5–10 строк; логика в резолверах |
| Квестовые действия не в реплее | 3.2 — `CommandKind.QUEST_*` обязателен |

---

## Приложение. История ревизий

| Дата | Что |
|---|---|
| 2026-10-21 | Ревизия согласования: роли документов, срез 1.0 |
| 2026-10-26 | Фаза 1: `@PrimitiveDoc` вынесен в `:primitive-annotation` |
| 2026-10-27 | Ревизия TD-237 и «дыр универсальности» по коду |
| 2026-10-27 | Пункт 1: `Choice.condition` (`c847eddc`) |
| 2026-10-27 | Пункт 2: `STEP_VISITED` (`6fe4a712`) |
| 2026-10-27 | Пункт 3: `nextCondition` (`19f72cf3`) |
| 2026-10-27 | Сверка внешнего справочника (`7da4c341`) |
| 2026-10-27 | **Объединение трёх документов в один** |
