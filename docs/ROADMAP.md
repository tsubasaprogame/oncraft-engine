# OnCraft — Roadmap

Дата: 2026-10-21
Версия: v15.0
Статус: **Фаза 2 завершена** (TD-110..TD-125). EXE собран, квесты работают end-to-end. ChatMessage UI (TD-164..TD-218). Квесты v17 — см. §5.

> **Что читать первым:** [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) — что значит «игра готова»,
> контентный минимум, что вне 1.0, milestone **Playable Slice**. Этот файл — статус и порядок блоков;
> RELEASE-SCOPE — объём и цель. Роли всех роадмапов — [`INDEX.md`](INDEX.md) «Роли роадмапов».


## 1. Где мы сейчас

Работает:

- **Архитектура:** 7 slices (core → content → registry → domain → player → session → root), immutable data classes
- **Activity-квесты:** 9 activity JSON (corelib — 5 дней, 91 шаг, 7 финалов; delivery_run, bounty_pirate, patrol_sol и др.)
- **Статы:** d20 rolls, crits (19-20), fails (1-2), thresholds, burnout (max 200, lethal >105)
- **Социалка:** help, lie, steal, silent, witness — SocialEngine + SocialSessionOrchestrator, 3 бота (k0s, mur1, gr1m)
- **Author Lines:** [author], [customer], [compiler] — fallback chain по stepId
- **Галактика:** 6 систем (sol, alpha_centauri, sirius, tau_ceti, ironhold, blackwater), маршруты, топливо, прыжки, автопилот
- **Полёт:** 2D-пространство, FlightEngine (thrust/turn/autopilot), инерция, TimeScale, WorldPhase (PLANNING/RESOLVING)
- **Бой:** CombatEngine (197 строк) — resolveFire (resolve-then-render), repair_droid regen (TD-161), retarget каждый тик
- **NPC:** SystemSpawner (populate + hangars), NpcBrain + RoleWeights, PursueConsideration, PatrolConsideration, Reservation
- **Blueprint'ы:** 11 blueprints, 35 модуля, 5 hulls, 8 factions, 6 AI profiles, 2 диалога
- **NPC-корабли:** все 9 собраны по образцу корабля игрока — полный комплект под сетку корпуса,
  всегда с реактором. Роли: пираты (aggressive, 4 оружия), патруль (defensive, щиты+реактор mk3),
  традеры (trader, легкое вооружение, большой трюм). Баланс энергии закреплён тестом
  `NpcLoadoutBalanceTest` (читает реальный JSON).
- **Маркет:** MarketEngine + MarketSlices (buy/sell), MarketScreen
- **Save/Load:** GameSaveService, SaveMigrator, 2 секции (player + instances)
- **i18n:** 10 языков (EN, RU, ZH, JA, KO, DE, FR, IT, ES, PT-BR)
- **Аудио:** AudioEngine (combat, planets, UI, music)
- **UI:** Compose Desktop — MainMenu, Galaxy, System (SystemMapView 8 файлов), Planet, Facility, Dialogue, ShipScreen (689 строк, install/uninstall/swap/move/unlock), MarketScreen, QuestActivityScreen (терминал КР2, 3 колонки), SocialWizardPanel, StatusPanel, SettingsDialog, HUD
- **ChatMessage UI (TD-164..TD-218):** TypewriterText, TerminalStream, ChatLog (40 msgs window), bubble анимации, night banter, flushPendingChat с фоллбэком
- **58 Gradle-модулей**, **~1554 тест в ~43 модуле, 0 падений** (проверено 2026-10-24, TD-88 добавил 93 теста)
- **UI-логика вынесена из `Main.kt`:** `loadout/ShipLoadoutHandlers.kt`,
  `combat/CombatHandlers.kt`, `activity/ActivityDetailHost.kt`,
  `market/MarketHost.kt`, `storage/StorageHost.kt`.
  `Main.kt` — 1624 строки вместо 2388.
- **`:combat-engine` теперь покрыт тестами:** `CombatEngineResolveFireTest` — 9 тестов на `resolveFire`; `CombatTickTaskTest` — 4 теста; `CombatRepairIntegrationTest` — 4 теста (TD-88)
- EXE собран: `./gradlew :ui-desktop:createDistributable`

Не работает / не замкнуто:

- **Living World:** Мир не живёт без игрока — NPC только в Active-системе. AggregateTicker = NOOP.
- **Бой:** MVP. Работает: фазовая машина, per-weapon targeting (`weaponTargets`), энергия модулей, очередь залпа (TD-109c). Не сделано: effect-слой (TD-108a/b/c), PIERCE/SPLASH/CHAIN (TD-109b).
- **Экономика:** рынок со скатами тиров и репутационным гейтом (`MarketAccess`), корпуса в продаже. Не сделано: dynamic pricing, used goods, restock.
- **Co-op:** Только интерфейсы (MultiplayerEngineSingle), нет сетевого кода.
- **Effect-слой:** TD-108a/b/c (EffectSpec, ActiveEffect, DamageDistributor) — 0 вхождений в проекте.
- **Модули:** ShipStatsRecomputer перезаписывает поля целиком (не WC3-модель "+2 к скорости").

Цель следующих 6–8 недель: **Playable Slice** — одна замкнутая петля
(квест → бой → награда → модуль → новый квест) на живом мире. Не «все системы».
Подробно: [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §4.

Цель следующих 2 месяцев (с прежнего плана): замкнуть core loop: мир → бой → экономика → рост → новый бой.

## 2. Что закрыто в последних сессиях

| Дата | Что | Коммит |
|---|---|---|
| 2026-10-24 | **TD-88 TickScheduler** — `ScheduledTask` + `TickScheduler` + `CombatTickTask` + `RepairDroidTask`, 93 теста, Stage B (scheduler вызывает onTick) | — |
| 2026-10-23 | **TD-230 (лог команд + автосейв + реплей), TD-140, TD-213/214** — 1624 теста. Новые модуль `:replay-model`. Два дефекта класса «домен меняется — UI не знает» найдены ревью | `a74bad8` |
| 2026-10-23 | **TD-22 Ф3a: `MarketAccess`** — гейт `minTier` в домене, 22 оффера получили тиры, UI показывает причину блокировки | — |
| 2026-10-21 | **INVENTORY шаги 0, 2; combat tests; WeaponFiredEvent fix; TD-219..234** | — |
| 2026-10-20 | **v14.1: Ревизия документов** — ROADMAP/AI_CONTEXT/GALAXY обновлены по коду | — |
| 2026-10-19 | **TD-164..TD-218:** ChatMessage UI — живой терминал с пузырями, печатной машинкой, night banter, flushPendingChat фоллбэк | — |
| 2026-10-18 | **v14.0: Фаза 2 завершена** ✅ | 56b6797 |
| 2026-10-18 | **Ревизия техдолга:** починен полный `./gradlew test` (1308 тестов, 40 модулей — TD-144, TD-145) | — |
| 2026-10-18 | **`docs/COMBAT-ROADMAP.md`:** аудит боевого кода — выяснено, что `:combat-model` на 70% состоит из NPC AI, а бой не покрыт тестами | — |
| 2026-10-18 | TD-110: legacy quests (quest-model, parser-qm, parser-qmm, mission-model, mission-engine, ui-cli) ПОЛНОСТЬЮ УДАЛЕНЫ | 56b6797 |
| 2026-10-18 | TD-116: social-model + social-engine (help, lie, steal, silent, witness) | 56b6797 |
| 2026-10-18 | TD-117: stat-model + stat-engine (d20 rolls, crits, fails, thresholds) | 56b6797 |
| 2026-10-18 | TD-118: Activity fields extended (statConfigId, socialConfigId, botStats) | 56b6797 |
| 2026-10-18 | TD-119: SocialEngine, SocialApplier, SocialSessionOrchestrator | 56b6797 |
| 2026-10-18 | TD-120: StatEngine (d20 rolls, stat deltas, aggregation) | 56b6797 |
| 2026-10-18 | TD-121: FinaleResolver (7 endings with strict priority) | 56b6797 |
| 2026-10-18 | TD-122: UI QuestLog/Row (terminal KR2 style, 3 columns) | 56b6797 |
| 2026-10-18 | TD-123: UI Stats/Sleep (StatusPanel, burnout alerts) | 56b6797 |
| 2026-10-18 | TD-124: Playtest (corelib end-to-end verified) | 56b6797 |
| 2026-10-18 | TD-125: Lore/Replay/HUD (night lore, replay feature, HUD access) | 56b6797 |
| 2026-10-18 | EXE собран: `./gradlew :ui-desktop:createDistributable` | 56b6797 |
| 2026-10-18 | `*.zip` добавлен в `.gitignore` | 56b6797 |

## 3. Ближний план — Playable Slice (6–8 недель)

> **Источник правды по ролям (ревизия согласования 2026-10-21):**
> бой → [`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md) · активность → [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md) ·
> слоты/статы → [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md) (подчинён бою и активности) ·
> мир → [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) (подчинён всем, ничего не назначает первым) ·
> **объём и цель → [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md)**.
> Этот раздел задаёт **только общий порядок блоков**.
> Конфликтов больше нет: LIVING-WORLD больше не назначает первым ни `TD-88`, ни рынок.

> **⚠️ Самопроверка сроков (2026-10-21).** Раньше здесь стояло «2–3 недели», и оценки внутри
> противоречили друг другу: `INVENTORY` шаг 1 у себя в документе = 4–6 дней, а здесь шаги 0–1 = 1–1.2 недели.
> Правило теперь: **один шаг — один срок**, владелец срока — [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md).
> Сумма по этому разделу — **6–8 недель**.



> **⚠️ Пересмотрено 2026-10-18 по итогам ревизии** ([`TD-REGISTRY.md`](TD-REGISTRY.md)).
> Реальный порядок: **инвентарь → фазовая машина боя → effect-слой**.
> Ниже — старые пункты, часть из них уже неактуальна (см. пометки).

### 3.0. Актуальный порядок (v15)

> Полная таблица с оценками и составом — [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §4.1.
> Здесь — только последовательность.

| # | Что | Оценка | Почему первым |
|---|---|---|---|
| 1 | ~~`INVENTORY-ROADMAP` шаги 0–2: тест резолвера оружия + единый расчёт статов + доменные операции над слотами~~ ✅ **СДЕЛАНО 2026-10-21** (шаги 0, 2) | — | `ModuleWeaponResolverTest` (8), `ShipLoadoutService` |
| 2 | `INVENTORY-ROADMAP` шаг 1: единый расчёт статов | 2–2.5 дня | Миграция Recomputer + 33 JSON, сейвы НЕ нужны (версия 1) |
| 3 | ~~Тест-якорь `resolveFire` + фикс дубля `WeaponFiredEvent`~~ ✅ **СДЕЛАНО 2026-10-21** | — | `CombatEngineResolveFireTest` (9 тестов), дефект §5 исправлен |
| 4 | Фазовая машина боя `IDLE→PLANNING→RESOLVING` (TD-156) + debug-вход в бой | 3–5 дней | `CombatState.tickRemaining` есть, переходов нет |
| 5 | `ACTIVITY-ROADMAP` фазы 0–3 (стабилизация, каталог KSP, дни/финалы в данных) | ~8 дней | Идёт параллельно бою — квесты в `questStats`, никаких статов/слотов |
| 6 | `MarketAccess` (Ф3a) — награда конвертируется в покупку | 1–1.5 дня | Замыкает петлю: квест → кредиты → модуль |
| 7 | LOD минимум: NPC не исчезают при выходе из системы (LIVING-WORLD Фазы 0–1.1) | 1–1.5 нед | Критерий «мир виден без игрока» |
| 8 | **Playtest ×3** — незнакомые люди, записанные впечатления | 2–3 дня | Решение о приоритетах, а не галочка |

**Вне Playable Slice (пострелиз, см. [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3):**
`INVENTORY` шаг 4 (эффекты) и шаг 5 (способности); `ACTIVITY` фазы 4a–7 (panel registry, сеть, LLM, linked-write);
`LIVING-WORLD` фазы 2–6 (войны, события, gossip).

**`TD-88 TickScheduler`** — не отдельный пункт плана. Делается один раз в том блоке,
который дойдёт раньше: для боя или для мира (гейт в [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) Фаза 0).

> **Переименование TD-22-f3:** файл `TD-22-f3-economy-design.md` уже имеет правильное имя
> (содержимое — экономика, имя соответствует). Отдельного пункта «переименовать» больше нет —
> он был ошибкой предыдущей ревизии.

### 3.0a. Энергия модулей — ✅ закрыто 2026-10-21

Полный цикл управления энергией, в порядке из плана:

1. **Данные** — `Slot.enabled`, `Slot.energyAllocation` (0..200), `ModuleBlueprint.wearRate`,
   `ItemInstance.isBroken/withWear`; `canStackWith` учитывает прочность.
2. **Расчёт** — `ShipStatsCalculator`: недокорм/норма/форсаж; выключенный модуль не даёт
   статов, но весит.
3. **Бюджет** — `LoadoutRules.demandOf/canRaiseAllocation` (реактор — источник, не потребитель).
4. **Бой** — `ModuleWeaponResolver` пропускает выключенные/обесточенные/сломанные,
   масштабирует урон по эффективности.
5. **Износ** — `LoadoutRules.wearPerTick` (только >100%), `SystemSession.applyModuleWear()`
   раз за боевой ход → `GameEvent.ModulesWorn` → `SessionSlices` уменьшает
   `ItemInstance.durability`. Изнашивается только модуль **в слоте**.
6. **HUD** — `ModuleEnergyPanel` + цвета гексов (`slotAccent`), одиночный клик — панель,
   двойной — снятие.

Тесты: `ModuleEnergyAllocationTest`, `EnergyBudgetTest`, `ModuleWearTest`,
`WeaponEnergyResolverTest`, `SlotBrokenTest` — 46 тестов на механику.

### 3.1. TD-22-reputation-adapter-leak (2–3 ч) — ✅ вероятно закрыт

Что: ReputationEngineAdapter подписки без unsubscribe.

**Проверка:** в реестре TD-80-design отмечен ЗАКРЫТ (`WitnessResolver`, 158 вхождений).
Перед работой — перепроверить, есть ли `unsubscribe` в `ReputationEngineAdapter`.

### 3.2. TD-22-mass-ui — ShipScreen (2–3 ч)

Что: строка «Масса 65/100», красный при overload, disabled install в strict.

Коммит: TD-22-mass-ui — ShipScreen mass indicator.

### 3.3. TD-86b — диагностика пиратов (1–2 ч) — ⚠️ проверить актуальность

Что: почему пираты в Sol не ловят TRADER.

**Проверка:** в реестре TD-86 отмечен **ЗАКРЫТ** (`reservedBy` + `reservationExpiresTick` в `NpcState.kt:47-60`, `ReservationTest`).
Скорее всего пункт устарел — оставлен для истории, пока не подтверждено обратное.

### 3.4. Расширение контента corelib (1–2 дня)

Что: второй квест, новые реплики, новые ночные лоры.

Коммит: content — expand corelib quest.

Итого ближний план: **6–8 недель** до Playable Slice (см. [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §4).

## 4. Средний план — после Playable Slice

> **Срез релиза:** ниже — блоки роадмапов. **Не все они входят в 1.0.**
> Что именно входит — [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3 и §5.
> Сумма четырёх роадмапов целиком = **~20–27 недель**; в 1.0 из них входит **~11–15 недель**.
> Считать надо по RELEASE-SCOPE, а не по сумме блоков ниже.

### Блок A — Living World MVP (3–4 недели; в 1.0 — только фазы 0–1)

> **В 1.0 входит:** фазы 0–1 (LOD, Warm/Cold, материализация) + минимум фаз 2/5/6
> (isHostile в спавне, 5–7 named NPC, минимальный view ленты).
> **Пострелиз:** Фаза 4 (gossip), Фаза 3.5, полные Faction Wars.

> **Подробный план:** [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) (6 фаз + опциональная 3.5, 21.5–28 дней без экономики).
> **Границы:** экономика (рынок, condition, Repair, MarketAccess) — НЕ в Living World, а в блоке C ниже.
> Живой мир только публикует события `ShipKilledEvent`/`ItemSoldEvent`; Living World берёт зависимости
> у боя, инвентаря и активности и ничего не назначает первым.

| # | Что | Оценка |
|---|---|---|
| 20.7a | LOD skeleton: SimulationTier, LodManager, NpcDescriptor, tier transitions. Без симуляции движения. | 3–5 дней |
| 20.7b | Агрегированный симулятор: transit, агрег. бой, materialize/dematerialize через ShipFactory. | 1–1.5 нед |
| 20.7c | NPC schedules: NpcBlueprint, behaviors (patrol/trade/hunt/explore/escort), spawn/despawn. | 1 нед |
| 20.7d | WorldEventEngine: триггеры, лог, эффекты. + news log в станциях. | 1 нед |

После блока A — playtest + первая волна контента (2–3 дня): 1 новая система, 3–5 NPC, 3 activities, 2 диалога, 5 модулей.

> **Порядок без конфликтов:** блок A стартует **после** INVENTORY шагов 0–2 (иначе агрегатный бой
> считается по несуществующим статам) и в любой момент **после** боевой фазовой машины — параллельно ей.
> `TD-88 TickScheduler` делается один раз в том блоке, который дойдёт раньше: для боя — п.3 §3.0,
> для мира — Фаза 0 LIVING-WORLD (с гейтом «тикаем только мир»).

### Блок B — Бой (3.5–5 недель; в 1.0 — шаги 0–4 из COMBAT-ROADMAP §8)

> **⚠️ Пересмотрено 2026-10-18.** См. [`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md):
> в коде только `CombatEngine.kt` (172 строки, **0 тестов**) и 374 строки боевой модели.
> `TD-108a/b/c`, `TD-109b` и `TD-20-design.md` **не реализованы**.
> Пересмотренная оценка: **3.5–5 недель** вместо 2–3.
>
> Первым шагом — тест-якорь на `resolveFire` и фикс дубля `WeaponFiredEvent`
> (см. `COMBAT-ROADMAP.md` §5).

Продолжение TD-20.2..20.6:

- 20.2 — инерция, скорость per-ship.
- 20.3 — ремонт модулей в бою (регенератор, робот).
- 20.4 — overdrive: параметры PowerProfile, перегрев.
- 20.5 — расширенный AI: priority targets, retreat logic.
- 20.6 — энергия per-weapon, ползунки.

После блока B — playtest.

> **Вне 1.0:** 20.4 (overdrive) и 20.5 (расширенный AI) — только если playtest покажет,
> что бой плоский без них. Эффекты/способности (INVENTORY шаги 4–5) — пострелиз.


### Блок C — Экономика (1–1.5 недели; в 1.0 — только Ф3a)

> **Единственный владелец динамического рынка.** LIVING-WORLD больше его не дублирует
> (см. [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) §6.1 и §7). Полный дизайн —
> [`TD-22-f3-economy-design.md`](TD-22-f3-economy-design.md).
> **В 1.0 — только Ф3a (MarketAccess)**: она замыкает петлю «квест → кредиты → модуль».
> **Ф3b (барахолка, б/у) — пострелиз** либо обмен на effect-слой по итогам playtest.


TD-22-Ф3a: MarketAccess. Репутационные тиры:
  - MarketAccess.Reputation с tiers (minRep, maxPurchasesPerRestock, restockHours=168).
  - PlayerState.reputationPurchases: Map<facilityId, ReputationPurchaseState>.
  - Restock по TimeAdvancedEvent.
  - UI: кнопка 🏪 активна при minRep; счётчик; "через N часов".
  Оценка: 1-1.5 дня.

TD-22-Ф3b: Барахолка (б/у, динамическая). ~3-4 дня.
  - MarketOffer.condition + instanceId.
  - Источники: ShipKilledEvent → модули на станцию.
  - Цена = base * (0.3 + 0.7 * cond/100).
  - Repair-механика.

Итого блок C: 1–1.5 недели.

После блока C — цикл замкнут.

## 5. Квесты — мастер-промт по фазам (v17)

> **Источник правды по активности — [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md)** (фазы 0–7,
> panel registry, `imageId`, `linked-write`). Здесь — только сводка для общего плана.
> При любом расхождении прав ACTIVITY-ROADMAP.

### 5.1. Сводка фаз

| Фаза | Дней | Milestone | Что нового |
|---|---|---|---|
| 0. Стабилизация | 1–2 | мерж v0.14.2 | TD-140, TD-216, TD-217, TD-213 |
| 1. Каталог KSP | 2–3 | — | panelTypes, viewTypes, itemSources, @ImageRef |
| 2. Дни — данные | 2 | M2 | ADVANCE_DAY, NO_SLEEP, ночной лор |
| 3. Финалы — данные | 3 | M3 | condition tree, FinaleResolver generic |
| 4a. Panel Registry + ItemSource + ViewSwitcher | 4–5 | — | панели, табы, инвентарь, imageId в шаге |
| 4b. SOLO/GROUP | 4–5 | M4 | Participant, TeamState, variants |
| 5. Сеть MVP | 5–7 | M5 | host-authoritative, seq, AutoCloseable |
| 6. LLM + voices/NPC | 6–8 | M6 | кэш, bible, npcRef, imageId из манифеста |
| 7. linked-write | 4–5 | M7 | транзакции, идемпотентность, кооп-награда |
| **Итого** | **31–40** | | |

После Фазы 3 (~8 дней) — «финалы без кода».
После 4a (~13 дней) — «панели/табы/инвентарь/картинки из JSON».

### 5.2. Ключевые решения

**ViewSwitcher — в 4a, а не после.** Панель-контейнер с табами: ChatView, ImageView, MapView, TerminalView. Незарегистрированный ViewType → ошибка валидатора. ImageView читает `currentStep.imageId` → `content/images/manifest.json` → путь.

**imageId живёт в шаге, не в панели.** Панель декларирует тип, шаг — картинку. Мerging через `variants` работает как для `sceneText`/`choices`. Fallback: `content/images/quests/{questId}/default.png` или placeholder. Отсутствие файла → ошибка валидатора при сборке контента.

**linked-write — Фаза 7, после сети.** Без `Participant`+`TeamState` (4b) и сети (5) кооп-семантика не решается. Каждый PlayerEngine отдельный, транзакции требуют seq и snapshot (5). PendingRewards — при загрузке: player → ship → quest.

### 5.3. Глобальные инварианты квестов

- Не выдумывать поля/классы. Сверить сигнатуру по коду.
- Иммутабельные состояния. ActiveActivity и PlayerState — в одном update.
- PlayerState.flags — глобальные. Локальные — в questStats.
- FinaleResolver — чистый, без UI.
- Новое поле в сериализуемом классе → default value. @get:JsonIgnore на computed.
- После правки data-класса: `./gradlew test --rerun-tasks`.
- 1 баг = 1 коммит.
- Подписки/сетевые ресурсы — AutoCloseable.
- LLM пишет JSON против каталога, НЕ Kotlin.
- Логика квеста НЕ подписана на EventBus. EventBus — только UI-нотификации.
- PanelType/ViewType — закрытые sealed-иерархии в коде, НЕ сериализуются из JSON.
- ImageView без config.imageId. Читает currentStep.imageId → manifest.json.

### 5.4. Что значит сегодня

1. **Фаза 0** — TD-140 + TD-217, мерж в main, тег `v0.14.2-quest-playable`.
2. **Фаза 1 (KSP)** — в каталог сразу заложить `panelTypes`, `viewTypes`, `itemSources`, `@ImageRef`.
3. **Фаза 4a** — ViewSwitcher + ImageView по `currentStep.imageId` (без config).
4. **linked-write** — Фаза 7. Не в 4a: транзакции без seq и Participant — TD-218 в кубе.
5. **Контент можно размечать сейчас**: `imageId` в шагах `corelib.json` — это данные, они не ждут кода.

### 5.5. Детали по фазам (кратко)

**Фаза 0** — TD-140 (init questStats), TD-216 (ChatMessage формат), TD-217 (окно 40), TD-213 (1500 мс в настройки).

**Фаза 1** — `object Flags` (константы), аннотации (@PrimitiveDoc, @Range, @StatRef, @FlagRef, @ItemRef, @ImageRef), модуль `:primitive-catalog-ksp`, генерация `primitives.json`, diff-тест, read-set FinaleResolver.

**Фаза 2** — ADVANCE_DAY примитив, NO_SLEEP читает порог из stats, миграция corelib.json (d0..d5 → граф с ADVANCE_DAY), ночной лор по day/seed.

**Фаза 3** — Condition sealed (FlagSet, FlagNotSet, StatAbove, StatBetween, And, Or, Not, RandomChance, StepVisited, ItemHeld), FinaleSpec в JSON, Generic FinaleResolver (priority desc, first true), RandomChance seeded, тест паритета SOLO==GROUP(1).

**Фаза 4a** — ItemSource + QuestInventory + LinkedInventory (read-only), Query/Command примитивы (CHECK_ITEM, GRANT_QUEST_ITEM), PanelType/ViewType реестры, `quest-screen.json`, ViewSwitcher, ImageView, MapView, EventBus QuestItemGrantedEvent (только UI), валидатор.

**Фаза 4b** — Participant sealed (Bot/Player), SocialSessionOrchestrator на List<Participant>, TeamState (flags, aggregates), participantStats migration, inline variants, FinaleResolver.mode SOLO|GROUP.

**Фаза 5** — RoomSession (комнаты, host election, seq, snapshot, AutoCloseable), NetworkClient/NetworkServer, StepChanged(seq, nextStepId), ChatMessage по WS, WitnessResolver по stepId, LLM-кэш на хосте.

**Фаза 6** — Кэш на хосте (ключ: questId, stepId, day, seed), voices JSON, npcRef → голос с fallback, контракт LLM-выхода, :content-validator, граф-валидатор достижимости.

**Фаза 7** — GRANT_SHIP_MODULE, REMOVE_SHIP_MODULE, GRANT_PLAYER_ITEM, REMOVE_PLAYER_ITEM, GRANT_CREDITS. Transaction log (questStats["transactions"]), idempotent по (stepId, transactionId), атомарность под mutex, откат при reset, кооп target participantId|"team", PendingRewards при загрузке.

### 5.6. Отложенные фичи (после Фазы 7)

| TD | Название | Статус | Зависимости |
|---|---|---|---|
| TD-225 | Универсальный терминал (MessageType в ChatMessage) | ФИЧА НА БУДУЩЕЕ | TD-216 |
| TD-226 | UI Themes (Шкурки и кастомизация) | ФИЧА НА БУДУЩЕЕ | Фаза 4a, TD-213 |
| TD-227 | Сетевой чат игроков в ChatLog | ФИЧА НА БУДУЩЕЕ | Фаза 5, TD-225 |
| TD-228 | Бортовой компьютер (LLM) через ChatLog | ФИЧА НА БУДУЩЕЕ | Фаза 6, TD-225 |

**TD-225** — `ChatMessage.type: MessageType { CHAT, COMBAT, SYSTEM, NARRATIVE }`. `ChatLog` рендерит только CHAT (пузыри). COMBAT — моноширинный красный текст, SYSTEM — по центру серым. Переиспользовать `ChatLog` для боевого лога и сетевого чата.

**TD-226** — `data class UiTheme` (backgroundColor, bubbleColors, fontFamily, typewriterSpeedMs). `CompositionLocal` (LocalUiTheme) для доступа из любого Compose-компонента. Темы в JSON (`content/ui/themes/*.json`) — мододелы добавляют шкурки без перекомпиляции.

**TD-227** — Кооп-чат: игрок пишет → `ChatMessage(author=PLAYER, senderId="player_1")` → WebSocket → все в комнате → `ChatLog`. Выравнивание PLAYER — слева, BOT — справа.

**TD-228** — Панель «Связь с ИИ» (через ViewSwitcher). Ввод игрока → промт в LLM → ответ в `ChatMessage(author=NARRATOR, type=CHAT)` → `ChatLog`.

## 6. Решения, принятые в сессии v14.0

| Вопрос | Решение |
|---|---|
| Legacy квесты | ПОЛНОСТЬЮ УДАЛЕНЫ (TD-110). Осталась только Activity-система |
| Статы | d20 rolls, crits (19-20), fails (1-2), thresholds (stat-config) |
| Социалка | help (+15), lie (+5 self, risk caught), steal (-10..+15, risk), silent, witness |
| Выгорание | max 200, forced finale >100, sleep stability rolls |
| Финалы | 7 endings с strict priority в FinaleResolver |
| Author Lines | 3 голоса: [author], [customer], [compiler] с fallback chain |
| Боты | passive stat growth per day, botStats в ActiveActivity |
| UI | terminal KR2 style, 3-column layout, SocialWizardPanel, StatusPanel |
| EXE | `./gradlew :ui-desktop:createDistributable`, content/ alongside .exe |
| *.zip | Добавлен в .gitignore |

## 7. Технический долг

> Актуальный список — в [`AI_CONTEXT.md`](../AI_CONTEXT.md), раздел «ТЕХДОЛГ».
> Здесь только то, что влияет на план.

**Важно (2026-10-21):** полный `./gradlew test` — **1461 тест, ~41 модуль, 0 падений**.
`:combat-engine` больше не без тестов (было 0 файлов, теперь 9 тестов на `resolveFire`).
Модули БЕЗ тестов: audio-engine, market-engine, market-model,
reputation-engine, reputation-model, session-api, slices-content, slices-core,
slices-domain, slices-player, slices-registry, slices-root, slices-session, ui-desktop.

**Ревизия 2026-10-18:** полный фактический статус всех 58 TD — в
[`TD-REGISTRY.md`](TD-REGISTRY.md). Там же 9 случаев, где заявленный в документе
статус расходится с кодом (TD-63, TD-78, TD-79, TD-81-utility-ai, TD-110 и др.).
Таблица ниже — только то, что влияет на план.

**Добавлено 2026-10-22:** [`TD-230-command-log-and-autosave.md`](TD-230-command-log-and-autosave.md) —
лог команд + автосейв — подготовка к реплею. Единственный TD, который
разблокирует будущую сеть и даёт воспроизведение багов. ~1 неделя.

### Приоритет высокий

| TD | Что | Оценка |
|---|---|---|
| TD-22-reputation-adapter-leak | ReputationEngineAdapter подписки без unsubscribe | 2–3 ч |
| TD-22-mass-ui | ShipScreen: масса, overload indicator, strict mode guard | 2–3 ч |
| TD-86b | Пираты в Sol никого не ловят — диагностика | 1–2 ч |

### Приоритет средний

| TD | Что | Оценка |
|---|---|---|
| TD-22-cargo-playtest | Проверить реальный бой → спавн лута → RMB-подбор → inventory | 1–2 ч |
| TD-22 Ф2.4 (Market UI) | Статус под вопросом | 1–2 ч |
| TD-76 | Canvas-слои экрана системы | 4–6 ч |
| TD-6c-facade | RootSlicesFacade — удалять партиями по 5 | 4–5 ч |

### Приоритет низкий

| TD | Что | Оценка |
|---|---|---|
| TD-6c-session-cache | MutableMap в data class | 1 ч |
| TD-6c-layer-test | LayerRulesTest не проверяет .gradle.kts | 30 мин |
| TD-4.6 | Galaxy.systems: Map → List | 4 ч |

## 8. Известные баги

| Баг | Критичность | Оценка |
|---|---|---|
| Шрифт мерцает первые 3 секунды | низкая | Compose Desktop font fallback |
| Время не сохраняется в save | средняя | TD-59 |
| Пираты в Sol никого не ловят | средняя | TD-86b |
| HUD скрыт в MainMenu через if | низкая | оставить как есть |

## 9. Отложено (сознательно)

> **Два разных смысла «отложено» — не смешивать:**
> - **Вне 1.0** — [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3: не входит в релиз, но запланировано после.
> - **Ниже** — вообще не в плане ближайшего года (после Living World / после ядра).

| Что | Почему |
|---|---|
| TD-35 Co-op | **Вне 1.0.** Solo-first. Сеть — после релиза |
| TD-22 Ф3b экономика (барахолка) | **Вне 1.0.** Блок C, только Ф3a в релизе |
| TD-36 UI Blueprint | До массового UI (Фаза 7 активности) |
| TD-50/51 Blueprint Composition | Фичи, не блокеры |
| Мировая угроза (Доминаторы) | Фаза 8+. Hook заложен |
| LLM-директор | **Вне 1.0.** После ядра — ACTIVITY Фаза 6 |
| Hyperjump | После Living World. Место в дизайне есть |
| TD-52-polish (ShipScreen визуал) | Перед демо друзьям |
| TD-90 Named NPC | **В 1.0 частично** (5–7 NPC, §2 RELEASE-SCOPE). Полная система — после |
| TD-92/92b/92c Gossip | **Вне 1.0.** LIVING-WORLD Фаза 4 — пострелиз |
| TD-93 Captain Perks | **Вне 1.0.** LIVING-WORLD Фаза 5 |
| TD-22-Ф2.6 (Market визуал) | Перед демо друзьям |

## 10. Открытые вопросы

- Деление награды за групповые миссии — правило TBD.
- Reputation decay во времени — нужен ли?
- Мировые миссии: если A принял, B нет — эффект для кого?
- News log — точный формат, что показывать, где (бар/станция/борт).
- Карта активности на galaxy map — визуализация состояния мира.
- Save migration: world.json новый, player.json без изменений.

## 11. Порядок действий — чеклист

Сегодня / завтра (до Playable Slice):

- [ ] Прочитать [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) и ответить на §7 (5 открытых вопросов).
- [ ] `INVENTORY` шаг 0 — ~~тест `ModuleWeaponResolver`~~ ✅ **СДЕЛАНО** (8 тестов)
- [ ] `INVENTORY` шаг 1 — единый расчёт статов — 🟡 **СРЕЗ 1 СДЕЛАН** (`StatModifier`+`StatOp`, `ShipStatsCalculator`, 13 тестов, паритет со старым путём). Осталось: перевести `ShipStatsRecomputer`, миграция контента и сейвов.
- [ ] `INVENTORY` шаг 2 — доменные операции над слотами — ✅ **ЗАКРЫТ** (`ShipLoadoutService`, UI переведён, §3.8 закрыт возвратом модулей). Корпус — слот в центре (`HULL`), снимается только в доке. Реактор — обычный модуль с энергией, есть у всех корпусов и на рынке.
- [ ] Playtest TD-22c: реальный бой → лут → RMB-подбор → inventory.
- [ ] TD-22-reputation-adapter-leak, TD-22-mass-ui, TD-86b — быстрые фиксы по пути.
- [ ] Коммиты по одному.

В рамках Playable Slice (6–8 недель):

- [ ] ~~Тест-якорь `resolveFire` + фикс дубля `WeaponFiredEvent`~~ ✅ **СДЕЛАНО 2026-10-21**
- [ ] Фазовая машина `IDLE→PLANNING→RESOLVING` + debug-вход.
- [ ] `ACTIVITY` фазы 0–3 — параллельно.
- [ ] `MarketAccess` (Ф3a).
- [ ] LOD минимум (LIVING-WORLD фазы 0–1.1).
- [ ] **Playtest ×3** — и пересмотр §2/§3 RELEASE-SCOPE.

После Playable Slice:

- [ ] Полировка петли по итогам playtest.
- [ ] Контент до минимума §2 RELEASE-SCOPE (системы, квесты, модули, диалоги).
- [ ] Мир «виден без игрока» (LOD полный + события + лента).
- [ ] Одно из двух: Ф3b (барахолка) или effect-слой — по итогам playtest.
- [ ] Полировка, баги, баланс, EXE → 1.0.

## Как пользоваться

- Сохранить как docs/ROADMAP.md.
- Обновлять раз в 1–2 недели.
- Не пытаться закрыть всё сразу — идти по порядку.
- Playtest после каждого блока — обязательно.
- **Перед любым «давайте добавим ещё систему» — открыть [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3
  и проверить, входит ли она в 1.0.**

Главное правило: глубина > количество. 8–10 проработанных систем лучше 100 пустых.
