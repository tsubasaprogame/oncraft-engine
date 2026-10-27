# ACTIVITY — разбивка работ: универсальный движок квестов уровня SR2

> **Статус:** план. Источник правды по фазам — [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md).
> Этот документ разбивает на задачи то, что roadmap называет «универсальность»:
> способность выразить **любой** текстовый квест «Космических рейнджеров 2» —
> от «поговори с капитаном» до бомбардировки города с ветром и таблицей 5×5.
> **Дата ревизии:** 2026-10-27. Все утверждения о коде проверены чтением файлов.

---

## 0. Главный вывод: SR2-квесты — это три разных класса, а не один

Разбор 34 квестов SR2 (полный список в прилагаемом конспекте) показывает, что они
распадаются на три класса, и **третий класс ваш движок не выражает вообще**:

| Класс | Примеры SR2 | Что нужно | Есть сейчас |
|---|---|---|---|
| **A. Сюжетный граф** | Министерство, Водитель, Легкая работа, Амнезия, Ксенолог | шаги, условия, выборы, предметы, флаги | ~90% есть |
| **B. Сюжет + гейтинг опций** | Банкет, Наркотики, Пицца, Выборы, Сваркок | + условие на **выборе**, счётчики посещений, пороги | нет `Choice.condition` |
| **C. Мини-игра** | **Бомбер**, Мастер Иике-Бааны, Глубина, Цитадели, Плазмошашки, Элус, Олимпиада, Лыжный курорт | собственная симуляция с **состоянием, ходами и правилами** | **нет** |

Ключевой пример класса C — «Бомбер»: карта 5×5 с типами урона по секторам,
**ветер со сносом по диапазонам скорости**, смена ветра по таймеру, бюджет топлива,
время на выстрел, мгновенный проигрыш за один сектор. Это не «шаг с выбором».
Это игра с циклом «ход → разрешение → проверка цели».

**Вывод:** четыре примитива из конспекта (Choice.condition, StepVisited, INPUT, Step.next)
закрывают классы A и B. Для класса C нужен пятый элемент — **мини-игра как
подключаемый слой**, и это архитектурное решение, а не «ещё одно поле в Step».

Хорошая новость: **класс C не требует правки `ActivityEngine`**. Он требует
`Step.minigameId` + отдельного реестра игр. Движок квестов остаётся событийным.

---

## 1. Что подтверждено кодом (и что конспект преувеличил)

### 1.1. Уже сделано — начинать не нужно

| Утверждение | Факт |
|---|---|
| «Кость захардкожена, d100 требует правки .kt» | **Ложно.** `StatRollSpec.dieSize` (`stat-model/.../StatRollSpec.kt:17`), `StatEngine.roll` → `rng.nextInt(1, spec.dieSize + 1)`. `content/stats/corelib.json` → `statRollSpec.dieSize = 20`. **d100 = правка JSON.** |
| «Пороги в коде» | **Ложно** для кубика: `critMin/critBonus/failMax/failPenalty/minBonus/maxBonus` — все в `StatRollSpec`. |
| «Проверь, приходит ли `ShipKilled` в квест» | **Приходит.** `SessionSlices.kt:142` — `activitySlices.enqueue(event)` на все `GameEvent`; `ActivityEngine.kt:505` обрабатывает `ShipKilledEvent`. |

### 1.2. Реально отсутствует

Проверено чтением: `Choice.kt` (15 строк), `Step.kt` (53), `ConditionType.kt` (15),
`ActionType.kt` (32), `ActiveActivity.kt` (43), `Activity.kt` (158).

- `Choice` = `id`, `text`, `nextStepId`, `onComplete`. **Условия нет.**
- `ConditionType` = `TALK_TO, KILL, VISIT, DELIVER, WAIT, CHOICE, FLAG_NOT_SET`. **7 типов.**
- `StepVisited` есть **только в `FinaleCondition`** (`FinaleCondition.kt:133`), в `ConditionType` — нет.
- `Step` без `locationId`, `objective`, `minigameId`.
- `ActiveActivity` без `stage`; `Activity` без `stageRules`/`minigameSpec`.
- `socialEnabled`/`diceEnabled`/`resources` — ноль совпадений по проекту.

---

## 2. Целевая модель: шесть надстроек, не переписывание

Каждая надстройка — аддитивна, с `null`-дефолтом. Старый `corelib.json` читается без миграции.

### 2.1. `Choice.condition` — гейтинг опций (класс B)

```kotlin
// Choice.kt
@JsonProperty("condition")     val condition: Condition? = null,
@JsonProperty("hideIfLocked")  val hideIfLocked: Boolean = false, // false = показать серым
```

Закрывает: Банкет (охмурить принца/принцессу), Наркотики, Пицца, Выборы,
Сваркок (нож/дубина/кнаши), Лабиринт (манишка), Ксенопарк.

### 2.2. `ConditionType.STEP_VISITED` — циклы и повторы (класс B)

```kotlin
// Condition.kt — новое поле
@JsonProperty("visitedStepId") val visitedStepId: String? = null,
@JsonProperty("visitedMin")    val visitedMin: Int = 0,
@JsonProperty("visitedMax")    val visitedMax: Int = Int.MAX_VALUE,
```

Счётчик посещений живёт в `ActiveActivity.visitedCounts: Map<String, Int>`,
инкремент — в `ActivityEngine` при входе в шаг. Это **второй** счётчик после
`questStats`, и он нужен именно потому, что `questStats` автор может испортить.

Закрывает: Борзухан (повтор при капкане), Лабиринт (обход тупиков),
Ксенолог («спросить про диски» трижды), Министерство (мусорка дважды).

### 2.3. `INPUT` — ввод значения (класс B)

```kotlin
// ConditionType.INPUT + Condition.inputVar / inputPrompt / inputMask
// ActionType задаёт ожидаемое значение через SET_QUEST_STAT или сравнение в STEP_VISITED
```

Нужен для: Амнезия (код замка по формуле), Ксенолог (пароль «8»),
Легкая работа (головоломка с цифрами), Фараон (имя бога из букв братьев).

**Важно:** «Фараон» и «Амнезия» — это не свободный ввод, а **проверка вычисленного
значения**. Достаточно `INPUT` с `expectedQuestStat` — сравнение с `questStats`.

### 2.4. `Step.nextStepId` + `nextCondition` — автопереход (класс A/B)

```kotlin
@JsonProperty("nextStepId")      val nextStepId: String? = null,
@JsonProperty("nextCondition")   val nextCondition: Condition? = null,
@JsonProperty("nextOnFalse")     val nextOnFalse: String? = null,
```

Мир поворачивает квест без игрока: «есть предмет X → шаг Y, иначе Z».
Закрывает Ксенолог (выиграл/проиграл в игру акабосов → две ветки),
Легкая работа (профессор жив/мёртв).

### 2.5. `locationId` + `objective` + `QuestStage` — TD-237 (пространство/время)

Уже расписано в `ACTIVITY-ROADMAP.md` §6 и в исходном TD-237. Здесь не дублирую,
включаю в порядок работ как **пункт 5**.

### 2.6. `Step.minigame` — слой мини-игр (класс C) ← **новое, ключевое**

```kotlin
// Step.kt
@JsonProperty("minigame") val minigame: MinigameRef? = null,

data class MinigameRef(
    @JsonProperty("gameId")   val gameId: String,             // "bomber", "citadels"
    @JsonProperty("configId") val configId: String? = null,   // ключ в content/minigames/
    @JsonProperty("onWin")    val onWin: List<Action> = emptyList(),
    @JsonProperty("onLose")   val onLose: List<Action> = emptyList(),
    @JsonProperty("onAbort")  val onAbort: List<Action> = emptyList(),
)
```

**Контракт мини-игры** (чистая функция, как `resolveFire`):

```kotlin
interface Minigame<C, S, M> {
    fun initial(config: C, seed: Long): S
    fun legalMoves(state: S): List<M>
    fun apply(state: S, move: M): S
    fun outcome(state: S): MinigameOutcome?   // null = игра продолжается
}

sealed interface MinigameOutcome { object Win; object Lose; object Abort; data class Score(val value: Int) }
```

Три следствия, которые делают это правильным решением:

1. **`ActivityEngine` не меняется.** Он видит только `outcome` и применяет `onWin`/`onLose`.
2. **Мини-игры детерминированы** — `seed` из сейва, как у `RandomChance`.
3. **Мини-игры не импортируют `activity-model`** и наоборот — проверяется `LayerRulesTest`.

### 2.7. Разбор «Бомбера» как доказательство полноты

| Правило SR2 | Чем выражается |
|---|---|
| Карта 5×5, тип урона по сектору | `config.grid: List<List<Set<DamageType>>>` в JSON |
| 8 отравляющих / 3 сейсмических / 4 термических | `config.ammo: Map<DamageType, Int>` — лимиты в JSON |
| Ветер 1-5 = снос 0; 6-7 = 0-1; 8-12 = 1; … | `config.windDrift: List<WindBand(min, max, drift)>` — **данные** |
| Ветер меняется ≥ 3 мин | `config.windChangeMinTicks` |
| Выстрел 3 мин, полёт на сектор 1 мин + 1 топливо | `config.shotTicks`, `config.moveTicks`, `config.moveFuel` |
| Д2 сейсмическим = мгновенный проигрыш | `config.hazardCells: List<Hazard(cell, damageType)>` |
| Повторное попадание не даёт эффекта | `config.noDoubleHit: Boolean` |

**Ни одного правила в `.kt`.** `BomberGame` — 40 строк арифметики над конфигом.
Это и есть тест универсальности: если «Бомбер» выражается целиком в JSON,
то и остальные 33 квеста выражаются.

---

## 3. Порядок работ (по «сколько квестов разблокирует»)

| # | Задача | Дней | Разблокирует | Зависит |
|---|---|---|---|---|
| **1** | `Choice.condition` + `hideIfLocked` | 1 | 8+ квестов (Банкет, Пицца, Выборы, Сваркок, Ксенопарк…) | — |
| **2** | `ConditionType.STEP_VISITED` + `visitedCounts` | 0.5 | 5+ (Борзухан, Лабиринт, Ксенолог, Министерство) | — |
| **3** | `Step.nextCondition` + `nextOnFalse` | 1 | 3+ (Ксенолог, Легкая работа, Амнезия) | — |
| **4** | `INPUT`-условие + проверка значения | 1 | 5 (Амнезия, Ксенолог, Легкая работа, Фараон, Пилот) | 2 |
| **5** | TD-237 A+B: `locationId`, `objective`, `CHECK_LOCATION` | 1 | 10+ (пространство) | — |
| **6** | TD-237 C: `QuestStage` + `ADVANCE_DAY` двигает стадию | 1 | 6+ (стареющие) | 5 |
| **7** | `resources`/`socialEnabled` + валидатор | 1.5 | «квест без выгорания» (детектив) | — |
| **8** | `Minigame` контракт + реестр + `BomberGame` | 2.5 | **класс C** — 8+ мини-игр | 3 |
| **9** | `Step.objective` UI + маркер карты + индикатор стадии | 1 | играбельность 5–6 | 5, 6 |
| **10** | Тесты всех уровней (§5) | 1.5 | — | 1–9 |

**Итого:** ~11.5 дней. MVP «любой сюжетный квест» (классы A+B) — пункты 1–4 = **3.5 дня**.
MVP «плюс пространство» (+5,6) — **5.5 дней**. Полный SR2 (включая мини-игры) — **11.5**.

### 3.1. Статус

| # | Задача | Статус |
|---|---|---|
| **1** | `Choice.condition` + `hideIfLocked` | ✅ **СДЕЛАНО** 2026-10-27 |
| **2** | `ConditionType.STEP_VISITED` + `visitedCounts` | ✅ **СДЕЛАНО** 2026-10-27 |
| **3** | `Step.nextCondition` + `nextOnFalse` | ✅ **СДЕЛАНО** 2026-10-27 |
| **4** | `INPUT`-условие + проверка значения | ☐ не начато |
| **5** | TD-237 A+B: `locationId`, `objective`, `CHECK_LOCATION` | ☐ не начато |
| **6** | TD-237 C: `QuestStage` + `ADVANCE_DAY` двигает стадию | ☐ не начато |
| **7** | `resources`/`socialEnabled` + валидатор | ☐ не начато |
| **8** | `Minigame` контракт + реестр + `BomberGame` | ☐ не начато |
| **9** | `Step.objective` UI + маркер карты + индикатор стадии | ☐ не начато |
| **10** | Тесты всех уровней (§5) | 🟠 частично (пункт 1 покрыт) |

### 3.2. Что именно сделано в пункте 1

**Модель** — `Choice.kt`:

```kotlin
@JsonProperty("condition")    val condition: FinaleCondition? = null,
@JsonProperty("hideIfLocked") val hideIfLocked: Boolean = false,
@get:JsonIgnore val isAlwaysAvailable: Boolean get() = condition == null
```

**Ключевое решение:** тип условия — `FinaleCondition`, а **не** новый enum.
У него уже есть полное выражение-дерево (`FlagSet`, `FlagNotSet`, `StatAbove`,
`StatBelow`, `StatBetween`, `And`, `Or`, `Not`, `ItemHeld`, `StepVisited`,
`RandomChance`) и он уже сериализуется в JSON. Второй механизм условий
разошёлся бы с первым — это ровно тот класс дефектов, от которого уходили.

**Движок** — `ActivityEngine`:

- `isChoiceAvailable(activity, active, choice, playerFlags, itemHeldProvider, visitedStepsProvider)` —
  чистая функция, строит `FinaleConditionContext` и вызывает `evaluateFinaleCondition`.
- `chooseStep(..., playerFlags, itemHeldProvider)` — **отвергает** заблокированный
  выбор в самом начале.

**Почему проверка в движке, а не только в UI:** `choiceId` приходит из клиента
(и в будущем — из сета), то есть недоверенный. Скрыть кнопку недостаточно:
прямой вызов обязан быть отвергнут. Это и есть «проверка на дурака».

**Проводка** — `ActivitySlices.chooseStep` передаёт `currentState.flags`.
Без этого любой `FlagSet`/`FlagNotSet` в выборе давал бы `false` и блокировал
все условные выборы — фича выглядела бы рабочей, но не работала бы ни разу.

### 3.3. Тесты пункта 1

| Файл | Тестов | Что покрывает |
|---|---|---|
| `ChoiceConditionTest` | 13 | модель в коде: флаги, статы, `And`, `ItemHeld`, пустые флаги, round-trip JSON, отказ движка |
| `ChoiceConditionContentTest` | 5 | **реальный JSON с диска**: `content/activities/detective_case.json` через настоящий `ActivityRegistry` |

Тесты «на дурака» (проверяют, что обойти гейт нельзя):

- `locked choice is rejected even when its id is sent directly` — прямой `chooseStep`
  с заблокированным id не продвигает квест и не меняет состояние;
- `locked choice does not apply its onComplete actions` — побочные действия
  заблокированного выбора не уходят в очередь;
- `ItemHeld without provider is false not true` — без провайдера предметов
  выбор блокируется, а не открывается по ложному «предмет есть»;
- `blank player flags do not accidentally satisfy FlagNotSet` — пустая строка
  в наборе флагов не считается флагом.

**Найден и исправлен побочный дефект:** `ScreenConfigTest` фиксировал
`assertEquals(8, files.size)` — тест падал от добавления любой новой активности,
хотя проверяет лишь, что схема читает существующий контент. Заменено на `>= 8`.

### 3.4. Что именно сделано в пункте 2 (`STEP_VISITED`)

**Модель** — `ActiveActivity`:

```kotlin
@JsonProperty("visitedCounts") val visitedCounts: Map<String, Int> = emptyMap()
fun visitCount(stepId: String): Int
fun withVisit(stepId: String): ActiveActivity
```

**Модель** — `Condition` / `ConditionType`:

```kotlin
STEP_VISITED,
@JsonProperty("visitedStepId") val visitedStepId: String? = null,
@JsonProperty("visitedMin")    val visitedMin: Int = 0,
@JsonProperty("visitedMax")    val visitedMax: Int = Int.MAX_VALUE,
fun visitCountMatches(count: Int): Boolean = count in visitedMin..visitedMax
```

**Почему отдельный счётчик, а не `questStats`:** в `questStats` пишет и автор
квеста (`SET_QUEST_STAT`/`ADD_QUEST_STAT`). Счётчик посещений мог бы быть
перетёрт из JSON — и цикл «на третий раз откроется» молча сломался бы.
В `visitedCounts` пишет **только движок**.

**Где инкрементится:** три реальные точки входа в шаг — `start()` (включая
пропуск пролога по `FLAG_NOT_SET`), `chooseStep()` и `progress()`.

**Оценка условия:** `conditionHoldsNow` — отдельная ветка, а не `matchCondition`,
потому что `STEP_VISITED` не привязан к событию: он читает счётчик из состояния.
Смешивать их значило бы протаскивать `ActiveActivity` туда, где он не нужен.
Публичный `isStepConditionMet(activity, active)` — для UI и валидатора.

### 3.5. Найден второй «мёртвый» дефект

`FinaleCondition.StepVisited` существовал с Фазы 3, но **никогда не получал данных**:
`visitedStepsProvider` везде по умолчанию `null`, а без провайдера условие
всегда даёт `false`. То есть финал на посещении не сработал бы **никогда**,
и это было бы неотличимо от «условие не выполнено».

Исправлено: `ActivityDetailHost.resolveFinale` теперь передаёт
`visitedStepsProvider = { stepId -> active.visitCount(stepId) > 0 }`.

Аналогично закрыта ловушка в `isChoiceAvailable`: если провайдер не передали,
он берёт счётчик прямо из `active` — иначе `StepVisited` в `Choice.condition`
блокировал бы выбор всегда.

### 3.6. Тесты пункта 2

| Файл | Тестов | Что покрывает |
|---|---|---|
| `StepVisitedTest` | 10 | счётчик при старте/переходах/многократных возвратах, `min`/`max`, `only min without upper bound`, старый сейв, round-trip, гейт выбора на посещении |
| `ChoiceConditionContentTest` | +1 | цикл в реальном JSON (`witness_loop`: `STEP_VISITED` + гейт `Not(StepVisited)`) |

Тест «на дурака» в цикле: повторный выбор сверх лимита отвергается движком,
и счётчик при этом **не растёт** — иначе обход через прямой вызов `chooseStep`
накрутил бы посещения и выключил защиту.

### 3.7. Что именно сделано в пункте 3 (`nextCondition`)

**Модель** — `Step`:

```kotlin
@JsonProperty("nextCondition") val nextCondition: FinaleCondition? = null,
@JsonProperty("nextOnFalse")   val nextOnFalse: String? = null,
@get:JsonIgnore val hasConditionalTransition: Boolean get() = nextCondition != null
```

**Движок** — `resolveNextStepId(step, active, playerFlags, itemHeldProvider)`:
чистая функция, три исхода: `nextStepId` (истина), `nextOnFalse` (ложь), `null` (ложь без ветки).

**Три дефекта, найденные тестами при реализации:**

| Симптом | Корневая причина | Исправление |
|---|---|---|
| Флаг из `onComplete` не виден `nextCondition` | `SET_FLAG` уходит в `pendingActions` и применяется слоем игрока **после** движка | `effectiveFlags = playerFlags + stepFlags` при оценке перехода |
| `advanced = true` даже когда шаг остался на месте | флаг выставлялся безусловно в конце итерации | `advanced = !isStalled` — иначе вызывающий публикует несуществующий `StepChanged` |
| Ложное условие без `nextOnFalse` завершало квест | `nextStepId == null` означало одновременно «терминал» и «нет перехода» | разведено через `isTerminalStep = nextStepId == null && nextCondition == null` |

**Семантика остановки:** шаг, чьё `nextCondition` ложно, а `nextOnFalse` не задан,
**не продвигается и не завершает квест** — он ждёт следующего события,
когда условие станет истинным. Это проверено тестом `stalled step still advances once the condition becomes true`.

**`playerFlags` в `progress()`:** добавлен параметр с дефолтом `emptySet()`.
Без него `FlagSet`/`ItemHeld` в `nextCondition` всегда давали бы `false` —
квест молча вставал бы на каждом условном шаге.

### 3.8. Тесты пункта 3

| Файл | Тестов | Что покрывает |
|---|---|---|
| `NextConditionTest` | 11 | безусловный переход (совместимость), true→`nextStepId`, false→`nextOnFalse`, флаг из `onComplete`, остановка без завершения, продолжение после истины, терминал |
| `ChoiceConditionContentTest` | +1 | развилка в реальном JSON (`professor_door`: «жив/мёртв») |

---


## 4. Что НЕ делать (и почему)

| Соблазн | Почему нет |
|---|---|
| Полноценный скриптовый язык (Ink/Twine) | Это движок движка. Граница — «любой SR2-класс», не «любая проза» |
| Мини-игры **внутри** `ActivityEngine` | `ActivityEngine` станет god-object на 3000 строк. Мини-игра — соседний слой |
| Списки/коллекции в `questStats` | 3 флага вместо списка из 3 — читаемо, JSON проще |
| Строковые переменные как тип | Int + конвенция покрывают 95%; один string-слот для пароля |
| Универсальная физика для «Глубины» | Батискаф — один `Minigame` с 4 параметрами, не движок физики |
| «Прогресс-бар на каждый шаг» | Возвращает визуальную новеллу; прогресс — только в мини-игре |

**Правило остановки (записать в LESSONS.md):**
правка движка — только если без неё квест **физически невозможен**.
Всё «с этим лучше» — в бэклог. Иначе 2 месяца превращаются в 6.

---

## 5. Тесты — по одному на каждую дыру

| # | Тест | Что ловит |
|---|---|---|
| 1 | Старый `corelib.json` читается, все новые поля `null` | регресс сериализации |
| 2 | `Choice.condition` false → выбор недоступен; `hideIfLocked` → скрыт | гейтинг |
| 3 | `STEP_VISITED` min/max: 3-й заход недоступен при max=2 | циклы |
| 4 | `STEP_VISITED` счётчик переживает save/load | сейв |
| 5 | `nextCondition` true → `nextStepId`, false → `nextOnFalse` | автопереход |
| 6 | `INPUT` верный/неверный код | ввод |
| 7 | `CHECK_LOCATION` true/false | пространство |
| 8 | `FRESH → STALE` через `freshDays`, в логе `QUEST_STAGE` | стадия |
| 9 | Повторный `ADVANCE_DAY` в том же дне не двигает стадию | идемпотентность |
| 10 | `Minigame`: `initial → legalMoves → apply → outcome=Win` на «Бомбере» | контракт |
| 11 | `BomberGame`: ветер 10 → снос ровно 1 сектор | правила из конфига |
| 12 | `BomberGame`: Д2 + сейсмический → `Lose` | hazard |
| 13 | `BomberGame`: повторное попадание не снижает урон | noDoubleHit |
| 14 | `resources: []` → `burnout` не появляется за весь прогон | **страж универсальности** |
| 15 | `LayerRulesTest`: `:minigame-*` не импортирует `:activity-model` и UI | слои |

Тест 14 — самый важный: он доказывает, что движок **не навязывает** механики.

---

## 6. Риски

| Риск | Митигация |
|---|---|
| `Choice.condition` ломает существующий `corelib.json` | поле nullable, валидатор даёт warning при `null` — старый контент идёт по прежнему пути |
| `visitedCounts` раздувает сейв | хранить только шаги, у которых есть `STEP_VISITED` (фильтр при записи) |
| Мини-игра «протекает» в квест-логику | `MinigameOutcome` — единственный канал; `LayerRulesTest` |
| Мини-игра недетерминирована | `seed` из сейва, как `RandomChance`; реплей сверяет только `outcome` |
| «Бомбер» окажется невыразимым | он **уже** разобран в §2.7 — если какое-то правило не влезает, это видно на этапе конфига, а не в рантайме |
| Рост `ActivityEngine` | новые примитивы — `when`-ветки по 5–10 строк; логика в отдельных резолверах |

---

## 7. Первый шаг

Пункт 1 (`Choice.condition`) — **1 день**, разблокирует 8+ квестов и не трогает
`ActivityEngine` за пределами одного `filter`. Начать с него, а не с TD-237:
гейтинг опций — самый частый приём SR2 и самый дешёвый в реализации.

Порядок из конспекта («dieType → resources → валидатор → TD-237») неверен:
`dieType` уже сделан. Актуальный порядок — в §3.
