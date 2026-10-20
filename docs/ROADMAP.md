# OnCraft — Roadmap

Дата: 2026-10-20
Версия: v14.1
Статус: **Фаза 2 завершена** (TD-110..TD-125). EXE собран, квесты работают end-to-end. ChatMessage UI (TD-164..TD-218).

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
- **Blueprint'ы:** 11 blueprints, 32 модуля, 5 hulls, 8 factions, 6 AI profiles, 2 диалога
- **Маркет:** MarketEngine + MarketSlices (buy/sell), MarketScreen
- **Save/Load:** GameSaveService, SaveMigrator, 2 секции (player + instances)
- **i18n:** 10 языков (EN, RU, ZH, JA, KO, DE, FR, IT, ES, PT-BR)
- **Аудио:** AudioEngine (combat, planets, UI, music)
- **UI:** Compose Desktop — MainMenu, Galaxy, System (SystemMapView 8 файлов), Planet, Facility, Dialogue, ShipScreen (689 строк, install/uninstall/swap/move/unlock), MarketScreen, QuestActivityScreen (терминал КР2, 3 колонки), SocialWizardPanel, StatusPanel, SettingsDialog, HUD
- **ChatMessage UI (TD-164..TD-218):** TypewriterText, TerminalStream, ChatLog (40 msgs window), bubble анимации, night banter, flushPendingChat с фоллбэком
- **58 Gradle-модулей**, **1321 тест в ~40 модулях, 0 падений** (проверено 2026-10-20, `./gradlew test`)
- EXE собран: `./gradlew :ui-desktop:createDistributable`

Не работает / не замкнуто:

- **Living World:** Мир не живёт без игрока — NPC только в Active-системе. AggregateTicker = NOOP.
- **Бой:** MVP, нет инерции per-ship, overdrive, per-weapon targeting (weaponTargets — заглушка), energy per-weapon.
- **Экономика:** Static catalog, нет dynamic pricing, used goods, reputation gate для MarketSlices.
- **Co-op:** Только интерфейсы (MultiplayerEngineSingle), нет сетевого кода.
- **Effect-слой:** TD-108a/b/c (EffectSpec, ActiveEffect, DamageDistributor) — 0 вхождений в проекте.
- **Модули:** ShipStatsRecomputer перезаписывает поля целиком (не WC3-модель "+2 к скорости").

Цель следующих 2 месяцев: замкнуть core loop: мир → бой → экономика → рост → новый бой.

## 2. Что закрыто в последних сессиях

| Дата | Что | Коммит |
|---|---|---|
| 2026-10-20 | **v14.1: Ревизия документов** — ROADMAP/AI_CONTEXT/GALAXY обновлены по коду | — |
| 2026-10-19 | **TD-164..TD-218:** ChatMessage UI — живой терминал с пузырями, печатной машинкой, night banter, flushPendingChat фоллбэк | — |
| 2026-10-18 | **v14.0: Фаза 2 завершена** ✅ | 56b6797 |
| 2026-10-18 | **Ревизия техдолга:** починен полный `./gradlew test` (1308 тестов, 40 модулей — TD-144, TD-145) | — |
| 2026-10-18 | **`docs/COMBAT-MAP.md`:** аудит боевого кода — выяснено, что `:combat-model` на 70% состоит из NPC AI, а бой не покрыт тестами | — |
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

## 3. Ближний план — 2–3 недели

> **⚠️ Пересмотрено 2026-10-18 по итогам ревизии** ([`TD-REGISTRY.md`](TD-REGISTRY.md)).
> Реальный порядок: **инвентарь → фазовая машина боя → effect-слой**.
> Ниже — старые пункты, часть из них уже неактуальна (см. пометки).

### 3.0. Актуальный порядок (v15)

| # | Что | Оценка | Почему первым |
|---|---|---|---|
| 1 | `INVENTORY-ROADMAP` шаг 0-1: тест резолвера оружия + единый расчёт статов | 1–1.2 нед | Блокирует бой: боевые параметры приходят из модулей |
| 2 | Фазовая машина боя `IDLE→PLANNING→RESOLVING` (TD-156) | 3–5 дней | `CombatState.tickRemaining` есть, переходов нет |
| 3 | TD-108a (effect-слоты) — после шага 1 инвентаря | 2–3 нед | Без него нет аур/баффов = нет WC3-героя |
| 4 | TD-88 TickScheduler | 3–4 ч | Дешёвая победа, разгружает `CombatEngine.tick` |
| 5 | Переименовать `TD-22-f3-economy-design.md` → `TD-22-f3-economy-design.md` | 5 мин | Имя вводит в заблуждение: внутри экономика, а не бой |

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

Итого ближний план: 2–3 дня работы.

## 4. Средний план — 6–9 недель

### Блок A — Living World MVP (3–4 недели)

| # | Что | Оценка |
|---|---|---|
| 20.7a | LOD skeleton: SimulationTier, LodManager, NpcDescriptor, tier transitions. Без симуляции движения. | 3–5 дней |
| 20.7b | Агрегированный симулятор: transit, агрег. бой, materialize/dematerialize через ShipFactory. | 1–1.5 нед |
| 20.7c | NPC schedules: NpcBlueprint, behaviors (patrol/trade/hunt/explore/escort), spawn/despawn. | 1 нед |
| 20.7d | WorldEventEngine: триггеры, лог, эффекты. + news log в станциях. | 1 нед |

После блока A — playtest + первая волна контента (2–3 дня): 1 новая система, 3–5 NPC, 3 activities, 2 диалога, 5 модулей.

### Блок B — Бой (2–3 недели)

> **⚠️ Пересмотрено 2026-10-18.** См. [`COMBAT-MAP.md`](COMBAT-MAP.md):
> в коде только `CombatEngine.kt` (172 строки, **0 тестов**) и 374 строки боевой модели.
> `TD-108a/b/c`, `TD-109b` и `TD-20-design.md` **не реализованы**.
> Пересмотренная оценка: **3.5–5 недель** вместо 2–3.
>
> Первым шагом — тест-якорь на `resolveFire` и фикс дубля `WeaponFiredEvent`
> (см. `COMBAT-MAP.md` §5).

Продолжение TD-20.2..20.6:

- 20.2 — инерция, скорость per-ship.
- 20.3 — ремонт модулей в бою (регенератор, робот).
- 20.4 — overdrive: параметры PowerProfile, перегрев.
- 20.5 — расширенный AI: priority targets, retreat logic.
- 20.6 — энергия per-weapon, ползунки.

После блока B — playtest.

### Блок C — Экономика (1–1.5 недели)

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

## 5. Решения, принятые в сессии v14.0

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

## 6. Технический долг

> Актуальный список — в [`AI_CONTEXT.md`](../AI_CONTEXT.md), раздел «ТЕХДОЛГ».
> Здесь только то, что влияет на план.

**Важно (2026-10-20):** полный `./gradlew test` — **1321 тест, ~40 модулей, 0 падений**.
169 TEST-*.xml файлов. 58 Gradle-модулей.
Модули БЕЗ тестов: audio-engine, combat-engine, market-engine, market-model,
reputation-engine, reputation-model, session-api, slices-content, slices-core,
slices-domain, slices-player, slices-registry, slices-root, slices-session, ui-desktop.

**Ревизия 2026-10-18:** полный фактический статус всех 58 TD — в
[`TD-REGISTRY.md`](TD-REGISTRY.md). Там же 9 случаев, где заявленный в документе
статус расходится с кодом (TD-63, TD-78, TD-79, TD-81-utility-ai, TD-110 и др.).
Таблица ниже — только то, что влияет на план.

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

## 7. Известные баги

| Баг | Критичность | Оценка |
|---|---|---|
| Шрифт мерцает первые 3 секунды | низкая | Compose Desktop font fallback |
| Время не сохраняется в save | средняя | TD-59 |
| Пираты в Sol никого не ловят | средняя | TD-86b |
| HUD скрыт в MainMenu через if | низкая | оставить как есть |

## 8. Отложено (сознательно)

| Что | Почему |
|---|---|
| TD-35 Co-op | После Living World + бой. Solo-first |
| TD-22 Ф3 экономика | После блока A (Living World) — нужно, чтобы реагировала |
| TD-36 UI Blueprint | До массового UI (Фаза 7) |
| TD-50/51 Blueprint Composition | Фичи, не блокеры |
| Мировая угроза (Доминаторы) | Фаза 8+. Hook заложен |
| LLM-директор | После ядра |
| Hyperjump | После Living World. Место в дизайне есть |
| TD-52-polish (ShipScreen визуал) | Перед демо друзьям |
| TD-22-Ф2.6 (Market визуал) | Перед демо друзьям |

## 9. Открытые вопросы

- Деление награды за групповые миссии — правило TBD.
- Reputation decay во времени — нужен ли?
- Мировые миссии: если A принял, B нет — эффект для кого?
- News log — точный формат, что показывать, где (бар/станция/борт).
- Карта активности на galaxy map — визуализация состояния мира.
- Save migration: world.json новый, player.json без изменений.

## 10. Порядок действий — чеклист

Сегодня / завтра:

- [ ] Playtest TD-22c: реальный бой → спавн лута → RMB-подбор → inventory.
- [ ] TD-22-reputation-adapter-leak — fix unsubscribe.
- [ ] TD-22-mass-ui — ShipScreen: масса, overload indicator, strict mode guard.
- [ ] TD-86b — диагностика пиратов.
- [ ] Коммиты по одному.

Через 2–3 дня:

- [ ] Расширение контента corelib (второй квест, новые реплики, новые ночные лоры).
- [ ] Playtest — потрогать, увидеть квест, оценить финалы.

Через 1–2 недели:

- [ ] Блок A — Living World MVP (3–4 нед).
- [ ] Первая волна контента (2–3 дня).

Через 3–4 недели:

- [ ] 20.7c — NPC behaviors (1 нед).
- [ ] 20.7d — WorldEventEngine + news log (1 нед).

Через 6–9 недель:

- [ ] Блок B — бой (2–3 нед).
- [ ] Блок C — экономика (1–2 нед).
- [ ] Цикл замкнут.

## Как пользоваться

- Сохранить как docs/ROADMAP.md.
- Обновлять раз в 1–2 недели.
- Не пытаться закрыть всё сразу — идти по порядку.
- Playtest после каждого блока — обязательно.

Главное правило: глубина > количество. 8–10 проработанных систем лучше 100 пустых.
