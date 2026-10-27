# OnCraft — мастер-промт по фазам (v17, объединённый)

> **Роль документа (ревизия согласования 2026-10-21):** ACTIVITY-ROADMAP — **источник правды
> по активности/квестам**. Фазы 0–7, panel registry, `imageId`, `linked-write` — его зона.
> Согласование с другими роадмапами — в [Часть 5](#часть-5-согласование-с-другими-roadmap).
> Вне квестов: бой → [`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md); слоты/статы → [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md);
> мир → [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md); общий порядок блоков → [`ROADMAP.md`](ROADMAP.md).
>
> **Срез 1.0:** [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3 и §8. Кратко: в 1.0 входят
> **фазы 0–3 полностью**, Фаза 4a — частично (инвентарь в квестах полезен уже в Playable Slice),
> **фазы 4b, 5, 6, 7 — пострелиз** (сеть, LLM, linked-write).

## Состояние фаз (проверено 2026-10-26)

| Фаза | Статус | Где |
|---|---|---|
| **0** Стабилизация | ✅ **СДЕЛАНО** | TD-140, TD-213/216/217 закрыты |
| **1** KSP-каталог | ✅ **СДЕЛАНО** | `:primitive-annotation` + `:primitive-catalog` + `:primitive-catalog-ksp`, 4 примитива, 5 тестов |
| **2** Дни как данные | ✅ **СДЕЛАНО** | `ActionType.ADVANCE_DAY`, `current_day`, 8 тестов |
| **3** Финалы как данные | ✅ **СДЕЛАНО** | `FinaleCondition` (13 типов), `DataDrivenFinaleResolver`, 32 теста |
| **4a** Панели + инвентарь | ✅ **СДЕЛАНО** | Этапы 1–3 + каталог картинок |
| **4b–7** | ❌ не начато | Пострелиз |

**Фаза 2 — что именно изменилось:** день больше не выводится из имени шага.
`ADVANCE_DAY` (с `toDay` или без) пишет `questStats["current_day"]`, а
`questStats["night_simulated_day"]` не даёт симулировать ночь дважды за
один день. Старый путь по `_morning` остаётся **fallback** для 8 активностей
без этого действия.

**Этапы 4a:**

| Этап | Что | Статус |
|---|---|---|
| 1 | `ItemSource`, `QuestInventory`, `QuestQuery` — инвентарь квеста | ✅ +41 тест |
| — | `ImageManifest` + `FileImageManifestSource` + проводка `verify()` в bootstrap | ✅ +15 тестов |
| 2 | `PanelType`, `PanelConfig`, `ScreenConfig`, `ViewType`, `Step.imageId` | ✅ +14 тестов |
| 3 | `ViewSwitcher`, `ImageView`, рендер панелей в `QuestActivityScreen` | 🟠 в работе |

**Важно:** `content/images/` и `manifest.json` **созданы 2026-10-26** — каталог картинок
(`ImageManifest` + `FileImageManifestSource`, 9 тестов) и раскладка «одна папка на квест»
(`corelib/`, `test/`). `ImageView` (пункт 7 Фазы 4a) теперь есть чем наполнять.

---

Ниже — единый документ. Сначала обоснования (ViewSwitcher, linked-write, imageId), потом сводка фаз, потом мастер-промт целиком с уже вклеенными правками по imageId, потом «что значит сегодня».

---

## Часть 1. Обоснования решений

### ViewSwitcher — почему в 4a, а не после

Страх про TD-36 снимается: ViewSwitcher — это не сериализация `@Composable` и не «UI в JSON». Тот же panel registry, что в 4a, просто панель-контейнер с табами. Если когда-нибудь захочется позиционирование и стили в данных — это отдельный разговор через год.

В группе на 4 чат становится шумным — игрок захочет переключиться на карту/изображение, пока чат копится. Это базовая эргономика, и она дешевле сейчас, пока 4a всё равно переписывает `QuestActivityScreen`.

Две закрытых sealed-иерархии:

```
PanelType → ChatLog, TerminalStream, Actions, SocialWizard, Stats,
            StatusAlerts, Inventory, PlayerList, ViewSwitcher
ViewType  → ChatView, ImageView, MapView, TerminalView
```

ViewSwitcher — панель, внутри — табы из ViewType. Незарегистрированный ViewType → ошибка валидации. ImageView берёт `currentStep.imageId` (см. ниже), MapView — `SystemMapView` (TD-76, 8 файлов уже вынесены), ChatView — существующий ChatLog. LLM-генерация картинок — не в этой фазе.

Почему это не раздувает 4a: реестр уже есть, ViewSwitcher — ~80 строк Compose, ImageView — тонкий рендер по `currentStep.imageId` (~40 строк), MapView — встраивание существующего. +1 день к 4a, не больше.

### imageId живёт в шаге, не в панели

Панель одна на весь квест, а картинок — сколько сцен. Если `imageId` в панели, картинка не сменится при шаге. Поэтому `imageId` — поле шага, как `sceneText`:

```json
{
  "id": "d1_morning",
  "sceneText": "…",
  "imageId": "corelib.d1_morning",
  "variants": {
    "group": { "imageId": "corelib.d1_morning_group" }
  }
}
```

Панель декларирует только тип:

```json
{ "id": "main_view", "type": "ViewSwitcher", "config": {
    "defaultTab": "chat",
    "tabs": [
      { "id": "image", "type": "ImageView", "title": "Сцена" },
      …
] } }
```

ImageView читает `currentStep.imageId` → `content/images/manifest.json` → путь. Никакого конфига, кроме fallback:
- `imageId` нет на шаге → `content/images/quests/{questId}/default.png` или placeholder;
- `imageId` есть, файла нет → **ошибка валидатора при сборке контента**, не пустая панель в рантайме.

Почему это дешевле:
- `imageId` едет через `Activity/Step` как `sceneText`, мержится `variants` автоматически, попадает в сейв и реплей без отдельной работы.
- Смена картинки при шаге — бесплатно (Compose reactive на `currentStep`). Не нужен EventBus, не нужна синхронизация — это производная от `currentStepId`, которая уже синхронизируется в Фазе 5.
- `variants` для картинок работает так же, как для choices: мерж по верхнему уровню шага, replace.

```json
// content/images/manifest.json
{
  "corelib.d1_morning": "quests/corelib/d1_morning.png",
  "corelib.d1_morning_group": "quests/corelib/d1_morning_group.png",
  "corelib.d2_night": "quests/corelib/d2_night.png"
}
```

На будущее: при 200+ картинок манифест сгруппировать по questId (`content/images/quests/corelib/manifest.json`). Валидатор и ImageView это переживут.

### linked-write — место: Фаза 7, после сети

Правильно — после Фазы 5, и вот почему:

1. **Кооп-семантика без сети не решается.** `GrantShipModule` в группе на 4 — кому? Хосту? Каждому? Команде? Пока нет `Participant`+`TeamState` (4b) и сети (5), будешь гадать.
2. **Каждый PlayerEngine отдельный.** Хост пишет в свой, а клиентские — как? Нужна синхронизация записи (5) до linked-write.
3. **Транзакции и откат.** linked-write требует transaction log: квест упал на шаге 5 → откатить выдачу шага 2. Без seq и snapshot (5) откатывать некуда.
4. **Сейв-рассинхрон.** Квест-сейв и player-сейв — разные файлы. Загрузка в порядке: player → ship → quest. Если квест ссылается на награду, которой ещё нет в player — нужен `PendingRewards`. Это дизайн, а не «+строчка».

Итог: quest + linked-read в 4a, linked-write — Фаза 7, Milestone M7.

---

## Часть 2. Обновлённая сводка

| Фаза | Дней | Milestone | Что нового |
|---|---|---|---|
| 0. Стабилизация | 1–2 | мерж v0.14.2 | — |
| 1. Каталог KSP | 2–3 | — | panelTypes, viewTypes, itemSources, @ImageRef |
| 2. Дни — данные | 2 | M2 | — |
| 3. Финалы — данные | 3 | M3 | condition tree |
| 4a. Panel Registry + ItemSource + ViewSwitcher | 4–5 | — | панели, табы, инвентарь quest/ship-read, imageId в шаге |
| 4b. SOLO/GROUP | 4–5 | M4 | Participant, TeamState |
| 5. Сеть MVP | 5–7 | M5 | host-authoritative, seq, AutoCloseable |
| 6. LLM + voices/NPC | 6–8 | M6 | кэш, bible, npcRef, imageId только из манифеста |
| 7. linked-write | 4–5 | M7 | транзакции, идемпотентность, кооп-награда |
| **Итого** | **31–40** | | |

После Фазы 3 (~8 дней) — «финалы без кода». После 4a (~13 дней) — «панели/табы/инвентарь/картинки из JSON». Остальное — надстройка.

---

## Часть 3. Мастер-промт v17 (копировать целиком)

```
# OnCraft — мастер-промт по фазам (v17)

ПРОЕКТ: Kotlin 2.1.20, JVM 17, Gradle 8.13, 59 модулей, ~2263 тест.
ПУТЬ: C:\Users\User\IdeaProjects\oncraft. Терминал: PowerShell 5.1, UTF-8 (chcp 65001).

## ГЛОБАЛЬНЫЕ ИНВАРИАНТЫ (в каждый промт)
- Не выдумывать поля/классы. Сверить сигнатуру по коду. GigaCode/flash галлюцинируют.
- Иммутабельные состояния. ActiveActivity и PlayerState — в одном updateActive.
- PlayerState.flags — глобальные. Локальные — в questStats. Квестовые групповые — в TeamState.
- FinaleResolver — чистый, без UI.
- Новое поле в сериализуемом классе → default value. @get:JsonIgnore на computed getters.
- После правки data-класса: ./gradlew test --rerun-tasks.
- 1 баг = 1 коммит. Push после TD. ASCII в CLI/.properties. Не PowerShell для .properties/JSON/.kt/.md.
- Подписки/сетевые ресурсы — AutoCloseable (образец: SessionSlices). TD-22 закрыт, не повторять.
- LLM пишет JSON против каталога, НЕ Kotlin. Никакого Kotlin scripting.
- Логика квеста НЕ подписана на EventBus. EventBus — только UI-нотификации.
- Износ модулей тикает МЕЖДУ боями, не в бою. Бой = чистая функция `state → resolveFire → List<Shot>`.
- UI: PanelType/ViewType — закрытые sealed-иерархии в коде, НЕ сериализуются из JSON.
  Незарегистрированный type → ошибка валидации, не пустая панель.
- imageId живёт в шаге, НЕ в панели. Панель декларирует тип, шаг — картинку.
  Мерж через variants работает как для sceneText/choices.
- ImageView без config. Читает currentStep.imageId → content/images/manifest.json.
  Валидатор ловит отсутствие файла на сборке контента, не в рантайме.

## ФАЗА 0 — Стабилизация (1–2 дня) — ✅ **СДЕЛАНО 2026-10-23**

> Закрыто: TD-140 (init `questStats`), TD-213 (задержка в настройки), TD-216/217.
> Стражи: `CorelibWalkthroughUiTest`, `FinaleBalanceTest`, `QuestWalkthroughTest`.

## ФАЗА 1 — Каталог примитивов, KSP (2–3 дня)
1. object Flags — константы для всех флагов, читаемых кодом. FinaleResolver и условия — на константах.
2. Аннотации: @PrimitiveDoc, @Range, @StatRef, @FlagRef, @ItemRef, @ImageRef,
   @Ref("content/stats"|"content/social"|"content/voices"|"content/items"|"content/shipStats"|
        "content/images").
   @ImageRef — на Step.imageId (включая variants). KSP включает imageId в каталог
   как валидируемое поле, ссылающееся на content/images/manifest.json.
3. Модули:
   - `:primitive-annotation` — чистая аннотация `@PrimitiveDoc` (без тестов, без KSP)
   - `:primitive-catalog` — `PrimitiveEntry` + тесты каталога
   - `:primitive-catalog-ksp` — KSP-процессор (генерирует `GeneratedPrimitiveCatalog`)
   Генерирует content/catalog/primitives.json в build/. Поле без аннотации → "doc":"MISSING" → валидация падает.
4. Секции: actions, conditions, flags (read-set из кода), stats, socialActions,
   characters, itemSources, panelTypes, viewTypes, images.
5. Diff-тест: перегенерация == закоммиченный файл.
6. Тест обратной связности: каждый флаг из read-set FinaleResolver кем-то записывается.
7. catalogVersion в каждом Activity.
DoD: каталог генерируется, diff-тест, валидатор отвергает неизвестное, FinaleResolver на константах.

## ФАЗА 2 — Дни как данные (2 дня) → M2
1. Примитив ADVANCE_DAY: инкремент questStats["day"], nights_without_sleep,
   триггер ночного лора событием (не regex по stepId).
2. NO_SLEEP читает nights_without_sleep; порог из content/stats, не хардкод 4.
3. Миграция corelib.json: d0..d5 → граф с ADVANCE_DAY. stepId — ID, не день.
4. Ночной лор: выбор по day/seed, триггер ADVANCE_DAY.
DoD: квест за 3/5/7 дней правкой только JSON; NO_SLEEP без d4; тест ADVANCE_DAY x7;
миграция сейвов.

## ФАЗА 3 — Финалы как данные — ✅ **СДЕЛАНО 2026-10-25** → M3

**Что вошло в код:**
- `FinaleCondition` sealed (13 типов) в `:activity-model`: `FlagSet`, `FlagNotSet`,
  `StatAbove`, `StatBelow`, `StatBetween`, `TeamSumAtLeast`, `TeamSumAtLeastOffset`,
  `And`, `Or`, `Not`, `RandomChance` (seeded), `StepVisited`, `ItemHeld`.
  Плюс `evaluateFinaleCondition` — чистая функция.
- `FinaleRule` + `FinaleOutcome` — правило финала с `priority` и текстом.
- `Activity.finaleRules` — поле в JSON, пустое по умолчанию (обратная совместимость).
- `DataDrivenFinaleResolver` — сортировка `priority desc` + `id` для детерминизма,
  первый `true` побеждает. **Пустые правила → старый `FinaleResolver`** (защита corelib).
- 7 финалов мигрированы в `content/activities/corelib.json` секцией `finaleRules`.
- Подключено в `ActivityDetailHost` одной точкой — `resolveFinale(...)`.

**Тесты:** +32.
- `FinaleConditionTest` (20) — все типы, границы, детерминизм `RandomChance`.
- `FinaleResolverParityTest` (12) — паритет старого и нового по каждому финалу,
  падение на пустые правила, **8-й финал только данными**, приоритет важнее
  порядка, SOLO == GROUP(1), два прогона идентичны.

**Стражи corelib зелёные без правки ожиданий:** `QuestWalkthroughTest`,
`FinaleBalanceTest`, `CorelibValidatorTest`, `CorelibWalkthroughUiTest`.

**Отклонения от плана (обосновано):**
- `Condition` уже занят условием **шага** (`TALK_TO`/`KILL`/`VISIT`).
  Имя `Condition` в документе не годится — используются `FinaleCondition`/`FinaleRule`.
- `FinaleSpec` уже существует как **декоративный** (строка-описание для author-lines).
  Не тронут; новый тип называется `FinaleRule`.
- Добавлены `TeamSumAtLeast` и `TeamSumAtLeastOffset` — без них правила
  TOGETHER/CRACKED/ALMOST требуют прокидывать teamSum через `questStats`,
  а это ложная зависимость резолвера от формы состояния.

**Известная проблема (не регрессия):** `QuestMonteCarloTest` падает на
`distribution is not degenerate` и `every finale is reachable`. Проверено
через `git stash`: падает и **до** этой фазы — это баланс генератора
случайного прохождения, а не резолвер. Задача отдельная.

## ФАЗА 4a — Panel Registry + ItemSource + ViewSwitcher + ImageView (4–5 дней). ДО 4b.

### Этап 2 — модель панелей — ✅ **СДЕЛАНО 2026-10-26**

**Что вошло в код:**
- `PanelType` enum (`chat`/`image`/`map`/`inventory`/`stats`/`text`) —
  строгий `@JsonCreator`: опечатка `"imgae"` падает при чтении контента,
  а не даёт пустую панель в рантайме.
- `ViewType` enum (`single` / `switcher`). `switcher` без единой панели
  отвергается в `init` — пустой экран с полосой табов не нужен никому.
- `PanelConfig` (`type`, `id`, `title`, `source`, `columns`).
  `source` — **строка, а не `ItemSource`**: у MAP это `"system"`,
  у CHAT его нет; единый enum заставил бы `ItemSource` знать про карту.
- `ScreenConfig` (`view`, `panels`, `variants`) + `panelsFor(mode)`:
  приоритет `variants[mode]` → `panels`. Неизвестный режим даёт набор
  по умолчанию — квест не ломается от незнакомого `questMode`.
- `Activity.screenConfig: ScreenConfig?` — `null` = вёрстка до 4a.
  Это **часть контракта**, а не временная заглушка: 8 активностей в контенте
  не знают о панелях и должны работать вечно.
- `Step.imageId: String?` — `id` из `manifest.json`, **не путь к файлу**.
  Путь живёт в манифесте, чтобы переименование не ломалo контент молча.

**Контент:** `screenConfig` добавлен в `content/activities/corelib.json`
(отдельный `quest-screen.json` не создавался — `FileActivitySource` читает
«один JSON = одна Activity», лишний файл дал бы ошибку загрузки).

**Тесты:** 14 (`ScreenConfigTest`) — строгий парсинг, обратная совместимость
на 8 реальных активностях, `variants`, `imageId`. Проверено удалением
`@JsonProperty` и сменой `id` у `PanelType`: тест падает (6 из 14).

### Этап 3 — UI панелей — ✅ **СДЕЛАНО 2026-10-26**

**Что вошло в код:**
- `activity/ViewSwitcher.kt` — табы + контент выбранной панели.
  Зажим индекса: при `selectedTab` вне диапазона показывается **первая**
  панель (не последняя): при смене solo → group игрок ожидает увидеть
  основную, а не техническую (статы/инвентарь).
  Контент обязан получать высоту через `weight(1f)` —`fillMaxSize`
  внутри `Column` схлопывается в ноль и панель исчезает.
- `activity/ImageView.kt` — панель картинки. Свой загрузчик из
  `content/images`, а не `render/AssetLoader` (у того корень `content/assets`).
  Три состояния без падений: нет `imageId` / нет в манифесте / файл не
  читается (включая битый PNG).
- `QuestActivityScreen` — ветка по `screenConfig`:
  - `null` → **старая вёрстка без изменений** (7 активностей в контенте);
  - иначе → панели через `ViewSwitcher`. `CHAT`/`TEXT`/`STATS` переиспользуют
    существующие компоненты, `INVENTORY` читает `questStats["inventory.*"]`,
    `MAP` — честная заглушка (встраивание `SystemMapView` требует сессии
    и камеры — отдельная задача).
- `ActivityDetailHost` — прокидывает `imageManifest` и `imagesBaseDir`.

**Тесты:** 9 (`ViewSwitcherUiTest` 4, `ImageViewUiTest` 5). Регресс проверен:
замена текстов заглушек на одинаковый маркер валит 3 из 5 тестов `ImageView`.

**Ограничение:** сквозной UI-тест `QuestActivityScreen` **не написан** —
экран содержит бесконечные анимации (`TypewriterText`), и `runSkikoComposeUiTest`
не доходит до завершения кадра, тест виснет. Проверять обе ветки настоящим
UI-тестом нужно после того, как печатная машинка получит отключаемый режим
для тестов.

### Этап 1 — инвентарь квеста — ✅ **СДЕЛАНО 2026-10-25**

**Что вошло в код:**
- `ItemSource` enum (`quest` / `player` / `ship`) в `:activity-model`.
  Строгий `@JsonCreator` бросает исключение на опечатке: `[null]` в списке
  источников сдвинул бы падение в рантайм. Отдельный `fromIdOrNull` — для валидатора.
- `Activity.inventorySources: List<ItemSource>` — пустой по умолчанию
  (старый JSON читается без миграции).
- `QuestInventory` — инвентарь **внутри `questStats`**, не отдельным полем:
  ключи `inventory.<itemId>`, `applied.<stepId>.<commandId>`, `check.<stepId>.<query>`.
  Сериализация бесплатна, миграция сейвов не нужна.
- `QuestQuery` / `QueryType` — три проверки: `CHECK_ITEM`,
  `CHECK_SHIP_STAT`, `CHECK_PLAYER_RESOURCE`.
- `QuestCommand` sealed — только `GrantQuestItem` / `TakeQuestItem`,
  мутирует **только** инвентарь квеста.
- `QuestPrimitives` в `:activity-engine` — `evaluate`, `evaluateCached`,
  `applyCommand`. Внешние источники — через функции-параметры (как `ItemChecker`),
  чтобы не тянуть `:slices-player` в модель (LayerRulesTest).

**Решения, принятые по ходу:**
- `take` больше, чем есть → списывает сколько есть, **не уходит в минус**
  и не возвращает отказ: команда уже исполнена (шаг пройден), откатить нельзя.
- Кэш проверок ключуется `stepId` — при переходе на шаг старые записи
  становятся недостижимыми, отдельная инвалидация не нужна.
- Источник `ship` пока возвращает `0`: подключение к слотам — этап 2.

**Тесты:** +45 (`QuestInventoryTest` — 26 в модели, `QuestPrimitivesTest` — 19 в движке).
Покрыто: идемпотентность, отсутствие минуса, **проверки не мутируют** внешние
источники, кэш по шагу, обратная совместимость JSON, детерминизм.

**Стражи corelib зелёные без правки ожиданий.**

### Этап 2 — Panel Registry / ViewSwitcher / UI (НЕ НАЧАТ)
1. ItemSource interface + QuestInventory (Map в questStats) + LinkedInventory (read-only:
   PlayerEngine.current().inventory + ShipInstance). linked-write НЕ делать — Фаза 7.
2. Activity.inventorySources: ["quest", "ship"|"player"]. Валидатор: itemId из content/items,
   statId из content/stats.
3. Query-примитивы (на входе в шаг, кэш в questStats, детерминизм):
   CHECK_ITEM(itemId, source), CHECK_SHIP_STAT(statId), CHECK_PLAYER_RESOURCE(resourceId).
4. Command-примитивы (только quest): GRANT_QUEST_ITEM/TAKE_QUEST_ITEM,
   атомарно, идемпотентно по stepId.
5. PanelType sealed: ChatLog, TerminalStream, Actions, SocialWizard, Stats, StatusAlerts,
   Inventory, PlayerList, ViewSwitcher.
   ViewType sealed: ChatView, ImageView, MapView, TerminalView.
   Реестры: Map<PanelType, @Composable(PanelSpec)>, Map<ViewType, @Composable(ViewSpec)>.
   Незарегистрированный type → ошибка валидации.
6. content/ui/quest-screen.json: { columns, panels:[{id,type,title,column,order,config}] }.
   Inventory config: { source: "quest"|"ship"|"player", filter }.
   ViewSwitcher config: { defaultTab, tabs:[{id,type,title,config}] }.
   variants для режимов: "variants":{"group":{"panels":[...]}}.
7. ImageView: БЕЗ config.imageId. Читает currentStep.imageId → content/images/manifest.json → путь.
   Fallback: нет imageId → content/images/quests/{questId}/default.png или placeholder;
   imageId есть, файла нет → ОШИБКА ВАЛИДАТОРА при сборке контента (не пустая панель в рантайме).
   Смена картинки при шаге — автоматически (Compose reactive на currentStep).
   MapView: встроить SystemMapView (TD-76), source: "system".
   Валидатор: каждый step.imageId (включая variants) есть в manifest.json.
8. QuestActivityScreen читает конфиг, рендерит через реестры. Захардкоженные 3 колонки убрать.
9. EventBus QuestItemGrantedEvent — ТОЛЬКО UI-нотификация. Логика не подписана.
   Тест: событие не меняет questStats.
10. Валидатор: type из реестров, statIds/itemId/imageId существуют, column<=columns,
    order уникален, source:"ship" требует inventorySources.

    **Решение 2026-10-26 — где живёт проверка.** Валидатор **падает на
    сборке контента** (это его работа). Видимый игроку индикатор
    «контент сломан» — **не отдельная задача, а часть UGC-платформы**
    (TD-BACKLOG-UGC): до неё контент лежит в репозитории и проверяется CI.
    Рантайм-индикатор имеет смысл только тогда, когда контент приходит извне.
    Дублирующей задачи в бэклоге **нет** — см. `TD-REGISTRY` §«Content Health».
DoD: панели/табы из JSON; группа = variants; Inventory quest работает без PlayerEngine/ShipEngine;
Inventory ship читает и НЕ мутирует (тест); ViewSwitcher переключает chat/image/map;
картинка меняется при смене шага (тест); CHECK_SHIP_STAT в questStats и реплее;
EventBus не влияет на логику.
Риски: runBlocking на горячем пути (как TD-154) — CHECK_* один раз на шаг.

## ФАЗА 4b — SOLO/GROUP (4–5 дней) → M4
1. Participant sealed (Bot(id)/Player(id)). SocialSessionOrchestrator на List<Participant>.
   Соло — три Bot, группа — Player. Модель help/lie/steal/silent/witness (TD-204) не менять.
2. TeamState (flags, агрегаты burnout/caught_lying). FinaleResolver GROUP читает только TeamState,
    SOLO — только PlayerState. НЕ смешивать.
    Финал мира = FinaleResolver(GROUP) на TeamState (вычисляется, не выбирается хостом).
    Финал игрока = FinaleResolver(SOLO) на PlayerState. Личные последствия (репутация, награда) — в PlayerState, не в TeamState.
3. botStats → participantStats (Map<participantId, Map<statId, Int>>) + миграция сейва.
4. Inline variants в шагах: мерж по полям верхнего уровня, массивы replace (не append),
   запрет нового stepId, валидатор обоих режимов. Работает и для imageId.
5. FinaleResolver.mode: SOLO|GROUP. Приоритет 7 финалов. НЕ вводить сумму stability/speed/compat.
6. SocialWizardPanel/PlayerList: цели из Participant.
DoD: один corelib.json в обоих режимах; флаги изолированы; тест паритета (1 участник);
миграция botStats; WitnessResolver на Participant; панели через 4a.

## ФАЗА 5 — Сеть MVP (5–7 дней) → M5, host-authoritative
Инварианты: AutoCloseable на RoomSession/NetworkClient (TD-22 не повторять); seq:Long,
клиент применяет seq==lastSeq+1 иначе snapshot; playerId стабилен между реконнектами
(snapshot TeamState + PlayerState с диска); LLM-кэш на хосте, клиенты читают;
pendingChat — событие, flush — подтверждение, hiddenIndex локальный.
1. RoomSession: комнаты, playerId, host election, seq, snapshot/restore, AutoCloseable.
2. NetworkClient/NetworkServer интерфейсы (host-authoritative, отдельный :network-server НЕ нужен).
3. StepChanged(seq, nextStepId): хост шлёт, клиенты chooseStep() без выбора.
   currentStep.imageId едет как часть StepChanged — отдельной синхронизации не требуется.
4. ChatMessage по WS; pendingChat/flush отдельными событиями.
5. SocialSessionOrchestrator на Participant комнаты; lie → WitnessResolver по игрокам
   на том же stepId → caught_lying.
6. LLM-кэш: хост пишет, клиенты читают.
НЕ трогать: бой, общие статы (заглушка), LLM-генерацию, linked-write.
DoD: 2–4 игрока, шаги+чат синхронны; картинка меняется у всех при смене шага;
реконнект сохраняет playerId и флаги; seq монотонен; тест close();
pendingChat синхронен; ViewSwitcher переключается во время активного чата.

## ФАЗА 6 — LLM + voices/NPC (6–8 дней) → M6
1. Кэш на хосте (saves/llm-cache/ или в сейве), ключ (questId, stepId, day, seed).
   Клиенты читают, LLM не зовут.
2. content/voices/{k0s,mur1,gr1m}.json: tone, vocabulary, taboo, 5–10 примеров.
3. content/voices/corelib.json: participants.solo:[{slotId, voiceId, npcRef}].
   npcRef → голос из живого NPC (NpcBrain/RoleWeights + voiceProfile).
   Fallback: npcRef → voiceId → дефолт. Не молчаливый 0.
4. Контракт LLM-выхода: stepId, day, author, characterId, kind:TEXT|STICKER (TD-212 закрыть здесь),
   text, maxLen, forbidden (эхо sceneText, спойлер финала, имена статов, выдуманный imageId).
5. Каталог content/catalog/primitives.json — в промт. Неизвестный примитив → отказ.
6. :content-validator прогоняет LLM-выход до записи в кэш.
7. Fallback на рукописный corelib.json при недоступности LLM.
8. Граф-валидатор: у каждого шага ≥1 достижимый выход, финал достижим.
9. LLM НЕ генерирует PNG. Только выбирает imageId из манифеста. Валидатор: imageId из манифеста.
НЕ подключать Kotlin scripting. НЕ звать LLM на клиентах.
DoD: шаг валидируется, кэшируется, реплей воспроизводится; группа видит одно;
голоса стабильны после 50 реплик; npcRef резолвится с fallback; fallback работает.

## ФАЗА 7 — linked-write (4–5 дней) → M7
Только после Фаз 4b и 5: кооп-семантика и синхронизация записи уже есть.
1. Примитивы: GRANT_SHIP_MODULE(moduleId, target), REMOVE_SHIP_MODULE,
   GRANT_PLAYER_ITEM(itemId, qty, target), REMOVE_PLAYER_ITEM,
   GRANT_CREDITS(amount, target). target: participantId | "team" (в группе).
2. Transaction log: questStats["transactions"] = List<QuestTransaction>.
   Каждая: { transactionId, stepId, action, applied }. Idempotent по (stepId, transactionId):
   повторный apply — no-op, не двойная выдача.
3. Атомарность: запись в PlayerEngine/ShipEngine — под mutex, идемпотентно.
   Падение на середине → транзакция в статусе "pending", при загрузке — resolve.
4. Откат: при reset/restart квеста — inverse-операции по applied-транзакциям.
   При падении — "pending" resolve.
5. Кооп: target participantId — награда одному; target "team" — каждому в TeamState.
   Хост применяет к PlayerEngine каждого, клиенты получают event.
6. PendingRewards: при загрузке order player → ship → quest. Если квест ссылается на награду,
   которой нет — pending до синхронизации, не молчаливый 0.
7. Rollback в реплее: seed транзакций = (questId, stepId, transactionId), детерминизм.
DoD: GRANT_SHIP_MODULE в соло выдаёт модуль в ShipInstance (тест); повторный apply — no-op
(тест); откат при reset возвращает состояние (тест); в группе target participantId выдаёт
одному, "team" — каждому; PendingRewards резолвится при загрузке; реплей воспроизводится.

## СВОДКА
0: 1–2 | 1: 2–3 | 2: 2 (M2) | 3: 3 (M3) | 4a: 4–5 | 4b: 4–5 (M4) |
5: 5–7 (M5) | 6: 6–8 (M6) | 7: 4–5 (M7). Итого 31–40 дней.
После Фазы 3 (~8 дней) — «финалы без кода».
После 4a (~13 дней) — «панели/табы/инвентарь/картинки из JSON».
Фазы 4b–7 используют структуры 1–4a, не добавляют работы.
```

---

## Часть 4. Что это значит сегодня

1. **Фаза 0** — TD-140 + TD-217 (полчаса каждый), мерж в main, тег `v0.14.2-quest-playable`.
2. **Фаза 1 (KSP)** — в каталог сразу заложи `panelTypes`, `viewTypes`, `itemSources`, `@ImageRef` на `Step.imageId`. Потом не будешь дописывать.
3. **Фаза 4a** — ViewSwitcher + ImageView по `currentStep.imageId` (без config). Это дешевле, чем переделывать UI в Фазе 5, когда сеть добавит шум в чат.
4. **linked-write** — Фаза 7. Не соблазняйся «заодно в 4a»: транзакции без seq и Participant — это TD-218 в кубе.
5. **Контент уже можно размечать сейчас**: `imageId` в шагах `corelib.json` — это данные, они не ждут кода. Размечай сцены, какие картинки где (`manifest.json`), — `ImageView` догонит в 4a, контент будет готов.

Открытых вопросов по 4a больше нет: ImageView однозначно иллюстрация сцены по шагу, галерея — не в этой фазе.

---

## Часть 5. Согласование с другими roadmap

### 5.1. Роли документов

| Документ | Роль | Что решает |
|---|---|---|
| [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md) (этот) | **источник правды по активности** | фазы 0–7, `PanelType`/`ViewType`, `ItemSource`, `Step.imageId`, `linked-write`, `FinaleResolver` |
| [`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md) | **источник правды по бою** | фактическое состояние боевого кода, порядок 20.x, фазовая машина (TD-156) |
| [`ROADMAP.md`](ROADMAP.md) | **общий план/статус проекта** | порядок блоков A/B/C, чеклист, известные баги |
| [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md) | подчинён бою и активности | слоты, статы, `install/uninstall`, ивентарь; шаги 0–2 — предпосылка боя, шаг 4 (эффекты) — общий с боем |
| [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) | подчинён всем трём | берёт зависимости у боя/инвентаря/активности, ничего не назначает первым |

### 5.2. Что изменилось здесь после согласования

1. **Фаза 4a — инвентарь в квестах НЕ зависит от `INVENTORY-ROADMAP`.**
   `ItemSource` работает на `questStats`-мапе внутри `ActiveActivity` и на read-only
   чтении `PlayerEngine.current().inventory`. Ни `ShipStatsCalculator` (INV шаг 1),
   ни доменные операции над слотами (INV шаг 2) **не блокируют** 4a.
   Критерий DoD 4a «Inventory quest работает без PlayerEngine/ShipEngine» — уже это гарантирует.
2. **Фаза 7 — единственная точка стыка с `INVENTORY-ROADMAP`.**
   `GRANT_SHIP_MODULE` / `REMOVE_SHIP_MODULE` вызывают доменные операции из INV шага 2
   (`ShipInstance.install(...)`), а не правят слоты напрямую. Если INV шаг 2 не сделан —
   Фаза 7 выполняется только для `GRANT_PLAYER_ITEM`/`REMOVE_PLAYER_ITEM`/`GRANT_CREDITS`,
   а модульные примитивы ждут INV шаг 2. **Не наоборот** — INV шаг 2 не ждёт Фазу 7.
3. **Фазы 0–6 не требуют ни боя, ни инвентаря.** Квесты живут в `questStats`/`PlayerState.flags`,
   EventBus — только UI-нотификации. Это зафиксировано инвариантом
   «Логика квеста НЕ подписана на EventBus».
4. **Связь с Living World — только через события ([`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) Фаза 3.5).**
   `PUBLISH_EVENT`/`TriggerEvent` — примитив квестов, `WorldEventEngine` — источник.
   Прямой зависимости `:activity-model` → `:world-model` нет и не будет.
5. **Variant/`imageId` и боевые статы не пересекаются.** `Step.imageId` — только картинка сцены;
   статовые бонусы квестов идут через `pendingRewards`/`linked-write` (Фаза 7), а не через `Step`.

### 5.3. Где этот план стоит в общем порядке

Определяет [`ROADMAP.md`](ROADMAP.md), здесь — только справка:

```
INVENTORY шаги 0–2  →  COMBAT (фазовая машина, 20.x)  →  ACTIVITY фазы 0–3
   → ACTIVITY 4a/4b  →  INVENTORY шаг 4 (эффекты)  →  ACTIVITY 5–7
   →  ECONOMY (блок C)  →  LIVING WORLD
```

Приоритет при конфликте: **боевой баг, ломающий игру, важнее любой фазы активности.**

---

## Часть 6. Ревизия TD-237 и «универсальности» (проверено по коду 2026-10-27)

Вход: конспект (TD-237 «Пространство и время квеста» + четыре «дыры универсальности»
+ тезис о трёх дырах конфигов). Ниже — что подтвердилось кодом, что уже **ложно**,
и что по-прежнему реально отсутствует. Проверено чтением файлов, не по памяти.

### 6.1. Сверка «дыр универсальности» с кодом

| Утверждение из конспекта | Факт в коде | Вердикт |
|---|---|---|
| `Choice.condition` — блокер №1 | `Choice.kt` (15 строк): только `id`, `text`, `nextStepId`, `onComplete` | ✅ **Дыра реальна** |
| `StepVisited` — счётчик посещений | `FinaleCondition.StepVisited` есть (`FinaleCondition.kt:133`) | ❌ **Только для финалов**, в `ConditionType` его нет |
| `INPUT` — ввод числа/строки | `ConditionType` (15 строк) и `ActionType` его не содержат | ✅ **Дыра реальна** |
| `Step.next` + условие (автопереход) | `Step.nextStepId` безусловен, `Choice` — единственный ветвитель | ✅ **Дыра реальна** |
| `locationId` в `Step` | `Step.kt` (53 строки): поля нет | ✅ **Дыра реальна** |
| `objective` в `Step` | `Step.kt`: поля нет | ✅ **Дыра реальна** |
| `QuestStage` / `stageRules` | `ActiveActivity` (43 строки): ни `stage`, ни `stageRules` | ✅ **Дыра реальна** |
| `CHECK_LOCATION` | `ConditionType`: `TALK_TO, KILL, VISIT, DELIVER, WAIT, CHOICE, FLAG_NOT_SET` — нет | ✅ **Дыра реальна** |

### 6.2. Уже сделано — конспект здесь **опаздывает**

| Утверждение | Что в коде |
|---|---|
| «Кость захардкожена, d100 требует правки .kt» | **Ложно.** `StatRollSpec.dieSize` (`StatRollSpec.kt:17`) — параметр конфига; `StatEngine.roll` делает `rng.nextInt(1, spec.dieSize + 1)`. В `content/stats/corelib.json` → `statRollSpec: {"dieSize":20,...}`. **d100 — это правка JSON.** |
| «Пороги critMin/failMax в коде» | **Ложно.** `critMin`, `critBonus`, `failMax`, `failPenalty`, `minBonus`, `maxBonus` — все в `StatRollSpec`, все в JSON. |
| «Проверь, приходит ли `ShipKilled` в квест» | **Да, приходит.** `SessionSlices.kt:142` — `activitySlices.enqueue(event)` на **все** `GameEvent`; `ActivityEngine.kt:505` обрабатывает `ShipKilledEvent`. Ничего добавлять не нужно. |

### 6.3. Что реально отсутствует (из конспекта)

| Пробел | Уровень |
|---|---|
| `resources: []` / `socialEnabled` / `sleepEnabled` в конфиге квеста | ❌ **Нет** — `grep` по `socialEnabled`/`diceEnabled` даёт ноль совпадений. Сейчас `StatConfig` = `statSchema + resourceSchema + statRollSpec`; выключить механику нельзя, можно лишь не ссылаться на неё. |
| Валидатор «квест ссылается на выключенный ресурс» | ❌ Нет — следствие предыдущего |
| Порог `NO_SLEEP` / `burnout > N` в `.kt` | ⚠️ **Требует проверки при реализации** — часть порогов в `corelib.json`, часть в коде (`BURNOUT_CAP = 200` в `ActivitySlices`) |

### 6.4. Приоритет (пересобран по фактам кода)

Порядок из конспекта «dieType → resources → валидатор → TD-237» **неверен**: первый
пункт уже сделан. Фактический порядок по «сколько квестов разблокирует»:

1. **`Choice.condition`** — гейтинг опций. Блокер детектива и основной приём SR2. ~1 день.
2. **`StepVisited` в `ConditionType`** (сейчас есть только в `FinaleCondition`) — циклы/повторы. ~0.5 дня.
3. **TD-237 A+B** — `Step.locationId` + `ObjectiveSpec` + `QuestStage` + `stageRules` + `CHECK_LOCATION` + `LocationResolver`. ~1 день.
4. **TD-237 C** — `ADVANCE_DAY` двигает стадию. ~1 день.
5. **`resources`/`socialEnabled` + валидатор** — «квест без выгорания». ~1.5 дня.
6. **`INPUT`**, **`Step.next` + условие** — по потребности конкретного сценария.

### 6.5. Правила, которые стоит зафиксировать

- **Число, влияющее на исход, живёт в JSON.** Уже соблюдено для кубика; нарушено для
  `BURNOUT_CAP` и порогов `NO_SLEEP`. Это дефект data-driven, а не «пока так».
- **Квест не импортирует боевые/мировые классы.** Реагирует на события, не вызывает методы.
  Проверяется `LayerRulesTest`.
- **Правило остановки движка:** правка движка — только если без неё квест физически
  невозможен. Всё «с этим лучше» — в бэклог. Иначе 2 месяца превращаются в 6.

**Разбивка на задачи:** [`ACTIVITY-UNIVERSALITY-PLAN.md`](ACTIVITY-UNIVERSALITY-PLAN.md) —
три класса SR2-квестов (сюжет / гейтинг / мини-игра), шесть аддитивных надстроек,
порядок работ на 11.5 дней и тест-страж «`resources: []` → burnout не появляется».

**Сверка справочника примитивов с кодом:** [`ACTIVITY-PRIMITIVES-AUDIT.md`](ACTIVITY-PRIMITIVES-AUDIT.md) —
где внешний справочник устарел (3 примитива уже сделаны), где ошибается
(`Step.onEnter`, `CommandKind.QUEST_*` не существуют) и актуальный порядок работ.

