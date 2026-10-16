# OnCraft — Roadmap

Дата: 2026-10-05
Версия: v8.13+
Статус: рабочее ядро замкнуто (магазин, корабли, бой-MVP, activities). Разрыв цикла — Living World / Бой / Экономика.

## 1. Где мы сейчас

Работает:

- Полёт, посадка, орбиты, луны, автопилот.
- Магазин (E2E: buy → inventory → install в ShipScreen).
- 33 модуля, 12 items, 6 систем, 8 activities (6 test + corelib), 8 фракций.
- Бой-MVP: пошаговый, инициатива, оружие, урон, щит.
- Диалоги, hub-диалоги, quests, TasksScreen.
- Сохранения (format v1), i18n EN+RU, аудио.
- 7 slices, EventBus 93+ события, content-validator, LayerRulesTest.

Не работает / не замкнуто:

- Мир не живёт без игрока — NPC только в Active-системе.
- Бой — MVP, нет инерции, ремонта, overdrive.
- Экономика — статичный каталог, не реагирует на мир.
- Нет коопа (только интерфейсы).

Цель следующих 2 месяцев: замкнуть core loop: мир → бой → экономика → рост → новый бой.

## 2. Что закрыто в последних сессиях

| Дата | Что | Коммит |
|---|---|---|
| 2026-10-04 | TD-22 Ф2.4 Market UI (MarketSlices + MarketScreen) | 5c1ad99 |
| 2026-10-04 | i18n табов маркета (en+ru) | внутри 5c1ad99 |
| 2026-10-04 | Cleanup: dead code, docs/modding/examples, contractMissions | aebcb3e |
| 2026-10-04 | Docs templates → docs/modding/examples | ec4f727 |
| 2026-10-04 | AI_CONTEXT v8.13 | 34a85be |
| 2026-10-16 | TD-22-quest-corelib ✅ (corelib end-to-end, CHOICE + Choice.onComplete, Step.day + sceneText, authorLines, AuthorLineResolver, extractFlag) | dd63307 |

## 3. Ближний план — 2–3 недели

### 3.1. Design doc TD-20.7 — финализировать (0.5 дня)

Что: внести решённые вопросы в docs/TD-20.7-design.md.

Решения этой сессии, которые надо зафиксировать:

- Event vs state: state мутирует только владелец. Событие — факт для внешних подписчиков. Правило одного владельца.
- Warm-радиус: 1 прыжок ∪ система-источник миссии ∪ система-цель миссии.
- Cold-тик: 1 игровой ход (90 тиков, 3 реальных сек при speed=1). Совпадает с Warm.
- Формула агрег. боя: side_power = Σ (dmgPerSec × effectiveHp × armorFactor). RNG ±15%, seeded (tick, actorA, actorB).
- Масштаб системы: 3000 px. Active 40–60 комфортно, 100 — хардлимит.
- Скорость vs пространство: с ростом скорости пересечение сжимается. Это норма — переход «контент в пространстве → контент в точках». Hyperjump — потом.
- Blueprint-границы NPC: «трогаем что болит». Data-driven после 3 паттернов.
- Мировая угроза: не сейчас. Hook GLOBAL_THREAT в WorldEventEngine.

Коммит: docs/TD-20.7-design.md.

### 3.2. TD-21.7 — Dialogue flag storage (2–3 ч)

Что: PlayerState.flags: Map<String, Boolean> + реализация SetFlag в PlayerDialogueActionApplier (сейчас no-op, // TODO: flag storage).

Зачем:

- Разблокирует guard для tutorial_intro (сейчас лезет из каждой facility).
- Разблокирует условные диалоги и actions.
- Простая победа, много открывает.

Коммит: TD-21.7: dialogue flag storage.

### 3.3. TD-20.11 — HP игрока в HUD в бою (2–3 ч)

Что: HUD читает playerShipRef (снапшот bootstrap), бой пишет в SystemState.ships. Расхождение.

Зачем: видимый баг каждый бой. Игрок не видит свой урон.

Коммит: TD-20.11: HUD reads ship from SystemState.

### 3.4. TD-73 шаг 1+2 — Main.kt navigation + shell (3 ч) — СДЕЛАНО

Что: вынести sealed Screen + navigateTo → Navigation.kt, DialogueHost overlay + HUD вызов + подписки → AppShell.kt.

Зачем: Main.kt = 2291 строк, правится руками в IDE. GigaCode ломает кириллицу. Снижаем до ~1500 за один заход.

**Статус: СДЕЛАНО** в рамках TD-73/TD-74 (Main.kt 2253→1835): Screen/AppState вынесены, DialogueHost вынесен, сигналы ввода вынесены.
Осталось: tick loop и роутинг экранов (см. TD-73).

Коммит: faf4227, 1cd1734, c07ede9, 9adbd2f.

Итого ближний план: 1.5–2 дня работы.

## 4. Средний план — 6–9 недель

Порядок — цикл по кусочку, не всё подряд.

### Блок A — Living World MVP (3–4 недели)

| # | Что | Оценка |
|---|---|---|
| 20.7a | LOD skeleton: SimulationTier, LodManager, NpcDescriptor, tier transitions. Без симуляции движения. | 3–5 дней |
| 20.7b | Агрегированный симулятор: transit, агрег. бой, materialize/dematerialize через ShipFactory. | 1–1.5 нед |
| 20.7c | NPC schedules: NpcBlueprint, behaviors (patrol/trade/hunt/explore/escort), spawn/despawn. | 1 нед |
| 20.7d | WorldEventEngine: триггеры, лог, эффекты. + news log в станциях. | 1 нед |

После блока A — playtest + первая волна контента (2–3 дня): 1 новая система, 3–5 NPC, 3 activities, 2 диалога, 5 модулей.

### Блок B — Бой (2–3 недели)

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

## 5. Решения, принятые в этой сессии

| Вопрос | Решение |
|---|---|
| Event vs State | State — только владелец. Событие — факт для подписчиков. Правило одного владельца |
| Тик Cold | 1 игровой ход (90 тиков = 3 сек). Совпадает с Warm |
| Тик Warm | 1 игровой ход, агрегированная симуляция без рендера |
| Радиус Warm | 1 прыжок ∪ система-источник ∪ система-цель активной миссии |
| Формула агрег. боя | Σ (dmgPerSec × effectiveHp × armorFactor), RNG ±15% seeded |
| Warm-радиус | 1 прыжок + буфер миссий |
| Масштаб системы | 3000 px. Active: 40–60 комфорт, 100 хардлимит |
| Скорость vs система | Сжатие с ростом скорости — норма. Hyperjump — потом |
| Blueprint NPC | «Трогаем что болит» + правило трёх |
| Мировая угроза | Не сейчас. Hook GLOBAL_THREAT |
| Рынок модулей | Барахолка (б/у, Public) + Официальный магазин (access по репутации). Текущий MarketEngine не переделывается |
| Миссии | Личные / групповые / мировые |
| Save | world.json (хост) + player.json (каждый) |
| Кооп | Solo-first. 3 интерфейса (HostAuthority, ClientView, Intent) заложить |
| Main.kt | Разбивать на Уровень 2 (15–16 файлов). Шаги 1+2 — сейчас, шаг 3 — по мере |

## 6. Технический долг

### Приоритет высокий

| TD | Что | Оценка |
|---|---|---|
| TD-73 | Main.kt decompose — СДЕЛАНО частично (шаги 1-4, 2253→1835). Осталось: tick loop + роутинг | — |
| TD-74 | SystemMapView decompose — СДЕЛАНО (1723→1160, 7 коммитов). Осталось: Canvas-слой (TD-76) | — |
| TD-20.11 | HP в HUD не синхронизирован с боем | 2–3 ч |
| TD-21.7 | Flag storage (SetFlag no-op) | 2–3 ч |
| TD-6c-follow-up | Save после рефакторинга не тестирован | 1–2 дня |
| TD-22-quest-corelib | ✅ ЗАКРЫТО (v11.4) — corelib quest end-to-end, CHOICE + Choice.onComplete, Step.day + sceneText, authorLines, AuthorLineResolver, extractFlag | — |

### Приоритет средний

| TD | Что | Оценка |
|---|---|---|
| TD-22.5 | Ship/Inventory hardening: атомарные транзакции, единый сервис | 1–2 дня |
| TD-22-Ф3a | MarketAccess (Reputation + purchase limits) | 1-1.5 дня |
| TD-22-detail-hide-future | Скрывать будущие шаги в ActivityDetail (сейчас видны все 12) | 2–3 ч |
| TD-22-roll-quest-mode | d20 вместо хардкода truth в corelib | 1 ч |
| TD-22-quest-endings | Разные reward по финалам (сейчас один +500cr) | 1–2 ч |
| TD-22-compiler-customer | Не реализованы Compiler (1 реплика) и Customer (2 письма) | 2–3 ч |
| TD-6c-facade | RootSlicesFacade — удалять партиями по 5 | 4–5 ч |
| TD-6b | QuestCli refactor («работает на костыле») | 4–6 ч |
| TD-6c-suspend-unify | 2 loader suspend, 11 sync | 2–3 ч |
| TD-21-dialogue-playerId | DialogueSession не хранит playerId | 2 ч |
| TD-61 | canLand дублирует старые формулы. SystemSession.canLand использует (planet.radius*0.52+2) в МИРОВЫХ единицах, клик — в ЭКРАННЫХ. При scale != 1 расходятся. Унифицировать через CelestialHit. | 1–2 ч |

### Приоритет низкий

| TD | Что | Оценка |
|---|---|---|
| TD-6c-session-cache | MutableMap в data class | 1 ч |
| TD-6c-layer-test | LayerRulesTest не проверяет .gradle.kts | 30 мин |
| TD-4.6 | Galaxy.systems: Map → List | 4 ч |
| TD-8.4a-gui | GUI не задаёт oncraft.modules.dir | 30 мин |
| TD-XX | AI_CONTEXT.md — реорганизация в markdown-разделы | 1–2 ч |

## 7. Известные баги

| Баг | Критичность | Оценка |
|---|---|---|
| tutorial_intro из любого facility | средняя | заблокирован TD-21.7 |
| HP в HUD не обновляется в бою | высокая | TD-20.11 |
| Время в паузе идёт | средняя | recon нужен |
| Mission accept из TaskMission screen | средняя | 1 ч |
| HUD скрыт в MainMenu через if | низкая | оставить как есть |
| Font flicker 3 сек | низкая | Compose Desktop, не чинибельно |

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
| TD-22a/b/c (Scanner/Locator/Grabber) | Механики модулей, не сейчас |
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

- [ ] Финализировать docs/TD-20.7-design.md (правки из §5).
- [ ] Коммит + push.
- [ ] TD-21.7 — flag storage (2–3 ч).
- [ ] TD-20.11 — HP в HUD (2–3 ч).
- [ ] Коммиты по одному.

Через 2–3 дня:

- [x] TD-73 шаг 1+2 — Navigation + AppShell (СДЕЛАНО).
- [ ] Recon под 20.7a: InTransit, :multiplayer-model, :system-state, InstanceRegistry.
- [ ] Start TD-20.7a — LOD skeleton (3–5 дней).

Через 1–2 недели:

- [ ] 20.7b — агрегированный симулятор (1–1.5 нед).
- [ ] Playtest 20.7a+b — потрогать, увидеть NPC, оценить.
- [ ] TD-22-detail-hide-future — скрыть будущие шаги в ActivityDetail.

Через 3–4 недели:

- [ ] 20.7c — NPC behaviors (1 нед).
- [ ] 20.7d — WorldEventEngine + news log (1 нед).
- [ ] Первая волна контента (2–3 дня).
- [ ] TD-22-quest-endings — разные reward по финалам corelib.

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
