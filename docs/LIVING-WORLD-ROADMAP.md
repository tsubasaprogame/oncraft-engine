# Living World — Roadmap

Дата: 2026-10-21 (ревизия согласования 2026-10-21)
Версия: v1.1
Статус: **черновик**

> **Подчинённый документ.** Living World не назначает порядок работ и не спорит
> с другими роадмапами. Он только **потребляет** зависимости:
> - бой → [`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md) (источник правды по бою)
> - активность/квесты → [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md) (источник правды)
> - слоты/статы/инвентарь → [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md) (подчинён бою и активности)
> - общий порядок блоков → [`ROADMAP.md`](ROADMAP.md)
>
> Если этот документ противоречит любому из перечисленных — **правы они**, здесь правится.
> Боевые и квестовые параметры NPC берутся из их конвейеров, а не переопределяются
> в `:world-*`. Подробное согласование — §6.
>
> **Срез 1.0:** [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3. В 1.0 входят **фазы 0–1**
> плюс минимум из фаз 2, 5 и 6 (isHostile в спавне, 5–7 named NPC, минимальный view ленты).
> **Фаза 4 (gossip), Фаза 3.5 и полные Faction Wars — пострелиз.**

## 1. Что такое Living World

Living World — мир, который живёт без игрока. NPC летают, торгуют, воюют, умирают, появляются снова. Репутация фракций меняется. Рынок реагирует на события. Игрок наблюдает активную систему — там всё детально. Остальной мир симулируется агрегированно, но консистентно.

**Источники дизайна:**
- TD-20.7 / TD-79 — LOD, ангары, вылет, материализация
- TD-78 — NPC AI, состояния, поведение
- TD-80 — репутация, WitnessResolver
- TD-87 — Faction Wars

**Связанные документы:**
- [`RENDER-PERFORMANCE.md`](RENDER-PERFORMANCE.md) — **графический** LOD
  (что видно: FULL/SPRITE/DOT, куллинг). Не путать с здешним LOD **мира**
  (что считается: Active/Warm/Cold). Оба опираются на `tick`, но решают
  разные задачи: первый экономит кадр, второй — бюджет симуляции.
- TD-88 — TickScheduler
- TD-90 — Named/Generic NPC
- TD-92/92b/92c — Gossip / Memory / Propagation
- TD-93 — Captain Perks

> **Экономика здесь не источник.** Строка «TD-22-f3 — Экономика» из списка источников
> убрана: дизайн рынка живёт в [`TD-22-f3-economy-design.md`](TD-22-f3-economy-design.md)
> и в блоке C [`ROADMAP.md`](ROADMAP.md). Living World только потребляет `MarketState`,
> чтобы реагировать на события мира — см. §6.1.

## 2. Текущее состояние

### ✅ Реализовано

| Компонент | Статус | Ключевые классы |
|---|---|---|
| **NPC AI** | Готово | `NpcBrain`, `NpcState`, `NpcGoal` (7 приоритетов), `Consideration` ×6, `RoleWeights`; **с 2026-10-25 HP/кредиты/навыки влияют на выбор** |
| **Hangar cycle** | ЗАКРЫТ | `InstanceLocation.InHangar`, `NpcGoal.Landing/WaitInHangar/Takeoff`, `SystemSession.processHangarTransitions()`, `SystemSpawner.populateHangars()` |
| **InstanceRegistry** | ЗАКРЫТ | `getState`/`updateState`/`flushDirty`, `byId`/`all()`, `PersistentInstance` |
| **Reputation** | ЗАКРЫТ | `ReputationEngine` (4), `reputation` в `PlayerState:23`, `WitnessResolver` (158 вхождений) |
| **Faction hostility** | ✅ **ПОДКЛЮЧЕНО** | `SessionSlices` прокидывает `faction.isHostile` → `SystemSession` → `NpcContext.isHostile`; используется в Flee/Pursue |
| **Flight physics** | ЧАСТИЧНО | `autopilotTick` + `leadPositionFloat`, `ShipPhaseAlpha`, arrival mode |
| **SystemSpawner** | ЧАСТИЧНО | `populate()`, `populateHangars()`, `npcShipFactory` |
| **EventBus** | ЗАКРЫТ | 93+ подтипов `GameEvent`, `InMemoryEventBus` + `InMemoryEventStore` |
| **Save/Load** | ЧАСТИЧНО | `GameSaveService`, `SaveMigrator`, `InstanceRegistry` persisted |

### ✅ Реализовано (сверка с кодом 2026-10-27)

| Компонент | Факт в коде |
|---|---|
| **LOD tiers** | `world-engine/LodManager.kt` — **354 строка**, `WorldTier`, `tickSystem` |
| **NpcDescriptor** | `world-model/NpcDescriptor.kt` — есть |
| **AggregateTicker** | `WorldAggregateTicker.kt` — **подключён** в `SessionSlices.kt:371`, не `NOOP` |
| **Materialize/Dematerialize** | 38 и 25 вхождений — работают |
| **WorldEventEngine** | 4 вхождения — заготовка |
| **TickScheduler** | `CombatTickTask` + `RepairDroidTask` |

**Главное:** мир тикает без игрока — `WorldAggregateTicker` обходит
все системы кроме активной раз в `AGGREGATE_STEP_TICKS`, через
`LodManager.tickSystem`. Фаза 1 закрыта.

### ❌ Действительно не начато

| Компонент | Факт (грепом, 0 вхождений) | TD |
|---|---|---|
| **Gossip/Memory** | `GossipEngine` = 0, `NpcMemory` = 0 | TD-92/92b/92c |
| **News log** | `NewsLog` = 0 | TD-20.7d |
| **Faction Wars** | `FactionWar` = 0 | TD-87 |
| **Aggregate combat** | не найден отдельным движком | TD-20.7b |
| **Dynamic market** | **не здесь**, §6.1 | TD-22-f3 (владелец: [`ROADMAP.md`](ROADMAP.md) блок C) |
| **Named NPCs** | не начато | TD-90 |
| **Captain Perks** | не начато | TD-93 |
| **WorldEventEngine** | только заготовка (4 вхождения) | TD-20.7d |

## 3. Архитектура Living World

```
:world-model          — NpcDescriptor, SimulationTier, WarState
:world-engine         — LodManager, WarRegistry, WorldEventEngine, NpcBehavior (движок)
:slices-session       — SystemSession.processHangarTransitions(), SystemSpawner
:combat-model         — NpcBrain, NpcState, NpcGoal, Consideration (AI в бою)      ← владелец боя
:player-model         — PlayerState.flags, reputation
:inventory-model      — Inventory, ItemInstance                                    ← подчинён бою/активности
:market-model         — MarketOffer, MarketSlices (MVP)                             ← рыночные поля — блок C
```

**Правило владения типами:** Living World **не создаёт** собственных боевых или
рыночных структур. `MarketOffer`, `condition`, `instanceId` живут в `:market-model`
и меняются по [`ROADMAP.md`](ROADMAP.md) блок C; `:world-model` держит только
состояние мира (`NpcDescriptor`, `SimulationTier`, `WarState`).

### Ключевые инварианты

1. **NPC живёт в двух пространствах:** `InHangar` (без `ShipInSpace`) ↔ `InSystem` (с `ShipInSpace`)
2. **Позиция непрерывна:** никогда не телепортируем. При материализации — позиция из `NpcDescriptor`.
3. **State мутируется только владельцем:** WorldState → хост, PlayerState → PlayerEngine. Событие — факт для подписчиков.
4. **AggregateTicker = NOOP:** мир не тикает без игрока. Это главный блокер. Ждёт LIVING-WORLD Фаза 0–1.1. Не трогать до готовности. Это главный блокер Living World.
5. **Blueprint stateless, instance stateful:** `NpcBlueprint` (JSON) → `PersistentInstance` (state).
6. **Один конвейер статов.** Агрегированный бой обязан использовать тот же расчёт
   статов, что и настоящий бой ([`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md) шаг 1),
   а не собственный `Σ(dmg × hp × armor)`. Иначе агрегат и реальный бой дадут разное.
7. **Агрегат — не бой.** Warm/Cold бой считается упрощённо и пишется только в
   `NpcDescriptor.hullPercent`. Фазовая машина боя (TD-156) и effect-слой (TD-108a)
   в агрегате **не участвуют**.

## 4. Фазы реализации

### Фаза 0 — Фундамент (3–5 дней)

**Цель:** TickScheduler + LOD skeleton. Без этого нельзя тикать мир.

> **Гейт TD-88.** [`TD-88-tick-scheduler.md`](TD-88-tick-scheduler.md) содержал пометку
> «не делать до TD-20.2/20.3 — не будет потребителей». Потребитель теперь есть — сам
> Living World (Warm/Cold тик). Если шедулер уже сделан для боя
> ([`ROADMAP.md`](ROADMAP.md) §3.0 п.4) — берём оттуда; если нет — задача 0.1 стартует здесь,
> но с одним обязательным потребителем: `TickScheduler` тикает **только мир**, `CombatEngine`
> не переводится на шедулер в рамках этой фазы.

| # | Задача | TD | Дней | Зависит от |
|---|---|---|---|---|
| 0.1 | ~~`TickScheduler` — `ScheduledTask`, `TickAccumulator`, `TickIntervals`~~ ✅ **СДЕЛАНО 2026-10-24** | TD-88 | — | — |
| 0.2 | `SimulationTier` (Active/Warm/Cold), `LodManager`, tier transitions — **СДЕЛАНО 2026-10-25**: `LodManager` + `WorldAggregateTicker` (`WorldTier` был готов раньше) | TD-20.7a | — | — |
| 0.3 | `NpcDescriptor` — LOD-сущность: location, hullPercent, cargo, state, transit — **СДЕЛАНО 2026-10-25** (world-model; `hullPercent` добавлен в `NpcState`) | TD-20.7a | — | — |
| 0.4 | `materialize`/`dematerialize` - ✅ **ЗАКРЫТО 2026-10-25**: материализация через `SystemSpawner.populate`, общая запись — `LodManager.dematerialize` + `SessionSlices.dematerializeSystem` (вызов на `onBack` и при прыжке) | TD-20.7a | 1.5 | - |

**DoD:** NPC в Cold тике меняет `transit.progress` → при входе игрока в систему — материализуется в Active с правильным HP и грузом.

> **Актуально на 2026-10-25.** `TickScheduler` готов и работает на двух потребителях
> (`CombatTickTask`, `RepairDroidTask`). `LodManager` **не начат** — `AggregateTicker`
> остаётся `NOOP`, мир без игрока не тикает. Это единственный незакрытый пункт
> Playable Slice (см. [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §4.1 п. 8).

### Фаза 0.5 — Своё состояние NPC в решениях ✅ СДЕЛАНО 2026-10-25

**Цель:** NPC перестают быть «слепыми» — HP, деньги и навыки влияют на выбор цели.

До этой фазы `NpcContext.hp` был `null`, `credits` всегда 0, `PilotBlueprint.skills`
не читались вообще. Решения принимались только по окружению.

| Что | Где | Эффект |
|---|---|---|
| `NpcContext.hp` / `maxHp` / `hpFraction` | `NpcBehavior` → `self.ship.ship.hullHp` | раненый видит, что ранен |
| `FleeConsideration` ×2.5 при HP < 30% | `NpcStateThresholds` | раненый бросает жертву и уходит |
| `PursueConsideration` ×0.25 при HP < 30% | там же | раненый не лезет в драку |
| `TradeConsideration` ×1.5 бедным / ×0.6 богатым | там же | нищий ищет работу, богатый не спешит |
| потолок TRADE 0.45 под угрозой | там же | торговля больше не перебивает бегство |
| `NpcContext.skills` из `EntityBlueprint.pilot.skills` | `SystemSession.pilotSkillsFor` (кэш) | опытный пилот патрулирует/преследует активнее |
| `NpcEconomy.tick()` | `SystemSession` (ангар) | кредиты двигаются: бедный +, богатый − |
| `NpcSpawnedEvent` | `SystemSpawner.populateHangars` | задел под `WorldEventEngine` |

**Детерминизм:** экономика считается от `(instanceId, objectId, tick)`, а не от `Random` —
иначе реплей (TD-230) расходился бы. Проверено тестами.

**Не входит:** память, слухи, намерения (Фазы 3–6).

### Фаза 0.6 — Три дефекта целостности NPC ✅ 2026-10-25

Владелец: «1, 2, 3 обязательно, иначе это абьюз механик, а при потере
цели он вообще ничего не будет делать. Также детерминизм следи».

| # | Дефект | Было | Стало |
|---|---|---|---|
| 1 | **АБЬЮЗ: HP терялся при посадке** | `withoutShip` удалял корабль, HP не записывались; `rebuildShip` лечил до максимума | `NpcState.hullPercent` пишется при посадке (оба места), `rebuildShip` восстанавливает из него |
| 2 | **Позиция не сохранялась** | при повторном входе `populate` раскладывал NPC заново | `NpcState.lastX/lastY` пишутся в `dematerialize`, `restoreInstance` их использует |
| 3 | **Застревание на мёртвой цели** | `goal` оставался `Pursue(труп)` / `TravelTo(удалённый)` | `NpcBehavior.invalidateDeadGoal` сбрасывает в `Idle` и снимает reservation |

**Единая точка формулы:** `world-model/HullPercent.kt` — `fromHp`/`toHp`,
целочисленно через `Long`, без Float. Используется в четырёх местах
(посадка ×2, вылет, dematerialize).

**`invalidateDeadGoal`** валидирует `Pursue`, `Escort`, `TravelTo`, `DockAt`,
`WaitAt`, `Landing`, `FleeFrom`; при потере цели снимает `lastWaypointGoal`
и `isFleeing`, чтобы NPC построил свежий путь.

**Тесты:** `HullPercentTest` (10), `NpcGoalInvalidationTest` (10),
`HangarHullPreservationTest` (4). Проверено, что тесты инвалидации **падают**
при отключении фикса (3 из 10).

**Детерминизм:** греп на `Random()`, `currentTimeMillis`, `nanoTime`,
`HashSet` в пяти изменённых файлах — чисто.

### Фаза 1 — Агрегированная симуляция (5–7 дней)

> **Сверка с кодом 2026-10-27:** `AggregateTicker.NOOP` — заглушка на месте
> (`SessionSlices.kt:359`), фаза **не начата**. Всё ниже — план, а не статус.
>
> **Реализовано раньше плана:** `NpcEconomy.tick()` уже двигает кредиты
> NPC (Фаза 0.5), `NpcBrain` (54 совпадения) и `WorldEventEngine`
> (4) существуют. Чего нет: `GossipEngine`, `NewsLog`, `FactionWar`,
> `NpcMemory` — **0 совпадений** в коде.
>
> **Про «игру, которая играет сама»:** база для этого есть — `NpcBrain`
> принимает решения по `NpcContext`, `NpcEconomy` двигает деньги.
> Но без Warm/Cold тиков (1.1–1.5) мир живёт **только пока игрок
> в системе**. Эмерджентность при отсутствии игрока — цель Фазы 1,
> не текущее состояние.

**Цель:** Warm/Cold тиры тикают, NPC летают, дерутся агрегированно.

| # | Задача | TD | Дней | Зависит от |
|---|---|---|---|---|
| 1.1 | Warm-тик: `NpcDescriptor.transit.progress` обновляется, при `>= 1.0` → смена системы | TD-20.7b | 1.5 | Фаза 0 |
| 1.2 | Aggregate combat: `side_power = Σ(dmgPerSec × effectiveHp × armorFactor)`, RNG ±15% seeded, статы — через единый расчёт (`INVENTORY-ROADMAP` шаг 1, инвариант 6) | TD-20.7b | 2 | 1.1, INV шаг 1 |
| 1.3 | Cold-тик: проверка state (transit, бой, смерть), O(N) цикл | TD-20.7b | 1 | 1.1 |
| 1.4 | Tier transitions: NPC вышел из радиуса Active → Warm; Warm → Active при входе игрока | TD-20.7a | 1.5 | 1.1, 1.2 |
| 1.5 | `AggregateTicker` — заменить NOOP на реальный тик LodManager | TD-20.7a | 1 | 1.1..1.4 |

**DoD:** NPC в Warm тике летит из Sol в Sirius, при входе игрока в Sirius — материализуется. Агрегированный бой: две фракции дерутся в Sol, результат записан в `hullPercent`.

### Фаза 2 — Faction Wars (3–4 дня)

**Цель:** Фракции воюют, спавнер учитывает войны.

| # | Задача | TD | Дней | Зависит от |
|---|---|---|---|---|
| 2.1 | `FactionWar`, `WarState` (PEACE/TENSE/WAR/TOTAL_WAR), `WarRegistry` | TD-87 | 1 | — |
| 2.2 | `SystemSpawner.shouldSpawnNPC()` — учёт активных войн, frontline | TD-87 | 1 | 2.1 |
| 2.3 | `FactionRegistry.isHostile` — применить в спавне и AI | TD-87 | 0.5 | 2.1 |
| 2.4 | Глобальный лимит NPC: `maxPirates = 3 * systemCount + 2 * activeWarCount` | TD-87 | 0.5 | 2.2 |
| 2.5 | Save/restore `WarRegistry` через `InstanceSaveSection` | TD-87 | 0.5 | 2.1 |

**DoD:** Pirates и Rangers воюют в Sol — на frontline спавнятся обе стороны. Вне фронта — мирные фракции не враждебны.

### Фаза 3 — События мира (2–2.5 дня)

**Цель:** мир порождает события, на которые реагируют рынок (блок C) и новостная лента.

> **Экономики здесь НЕТ.** Раньше эта фаза называлась «Экономика» и дублировала
> 5 задач блока C из [`ROADMAP.md`](ROADMAP.md) + `TD-22-f3-economy-design.md`.
> Рынок (`MarketOffer.condition`, `instanceId`, цена, `MarketAccess`, Repair) — **чужой**,
> он делается в блоке C. Здесь остаются только триггеры и лента.

| # | Задача | TD | Дней | Зависит от |
|---|---|---|---|---|
| 3.1 | `WorldEventEngine` — триггеры (Time, Faction state, Player/NPC action), эффекты | TD-20.7d | 1.5 | Фаза 1, Фаза 2 |
| 3.2 | Мост «мир → рынок»: `WorldEventEngine` публикует `ShipKilledEvent`/`ItemSoldEvent` в существующую шину; **получатель — блок C**, не этот документ | TD-20.7d | 0.5 | 3.1, блок C |

> **Все подписки WorldEventEngine — в одном AutoCloseable-слайце**, образец `SessionSlices` (TD-22-reputation-adapter-leak). НЕ размазывать по `MarketSlices`/`SystemSpawner`.

**DoD:** Убит пират в Warm-тире → `WorldEventEngine` зафиксировал событие и опубликовал его; лента в станции его показывает. Обновление `MarketState` — работа блока C.

### Фаза 3.5 — Квестовый хук (1–2 дня) — опционально

> Нужен только если к этому моменту [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md) дошёл
> хотя бы до Фазы 1 (каталог примитивов). Иначе — пропустить без потерь.

| # | Задача | TD | Дней | Зависит от |
|---|---|---|---|---|
| 3.5.1 | Реактивные активити: `WorldEventEngine` → `ACTIVITY`-примитив (`TriggerEvent`/`PUBLISH_EVENT`), без прямой зависимости `:activity-model` → `:world-model` | TD-89 | 1.5 | 3.1, ACTIVITY Фаза 1 |

### Фаза 4 — Gossip & Memory (5–7 дней)

**Цель:** NPC помнят события, сплетни распространяются.

| # | Задача | TD | Дней | Зависит от |
|---|---|---|---|---|
| 4.1 | `MemoryNode` — событие, timestamp, npcId, type, data | TD-92 | 1.5 | — |
| 4.2 | `gossipMemory: Map<npcId, List<MemoryNode>>`, decay во времени | TD-92 | 1.5 | 4.1 |
| 4.3 | Gossip propagation: NPC встречает другого → делится памятью | TD-92b | 1.5 | 4.2 |
| 4.4 | Gossip distortion: память искажается при передаче | TD-92c | 1 | 4.3 |
| 4.5 | `NpcBrain` читает gossipMemory для решений (aggression, dialogue) | TD-92 | 1.5 | 4.4 |

**DoD:** Игрок обманул k0s → mur1 узнал через 2 часа (gossip). k0s помнит событие, gr1m — искажённую версию.

### Фаза 5 — Named NPCs & Captain Perks (3–4 дня)

**Цель:** Именные NPC, captain perks.

| # | Задача | TD | Дней | Зависит от |
|---|---|---|---|---|
| 5.1 | `NpcSlot`, `namedNpc` — именные NPC из JSON | TD-90 | 1.5 | — |
| 5.2 | `CaptainPerk` — бонусы за капитана, читается в PlayerState | TD-93 | 1 | 5.1 |
| 5.3 | UI: отображение капитана в FacilityScreen | TD-90 | 0.5 | 5.1 |

**DoD:** В Sol есть именной NPC «Captain Vega» (Ranger). При разговоре — персональные реплики. Captain perks влияют на статы.

### Фаза 6 — News log & polish (2–3 дня)

**Цель:** News log в станциях, финализация.

| # | Задача | TD | Дней | Зависит от |
|---|---|---|---|---|
| 6.1 | `WorldEventLog` — append-only, фильтр по системе, рендер в станциях | TD-20.7d | 1.5 | Фаза 3 |
| 6.2 | Playtest Living World | TD-20.7 | 1 | Фаза 0–5 |

## 5. Сводка

| Фаза | Дней | Milestone | Что получаешь |
|---|---|---|---|
| 0. Фундамент | 3–5 | LOD skeleton | NPC живут в Warm/Cold, материализуются при входе |
| 1. Агрегация | 5–7 | Aggregate sim | NPC летают, дерутся, тиканье мира |
| 2. Wars | 3–4 | Faction Wars | Фракции воюют, спавнер учитывает |
| 3. События мира | 2–2.5 | WorldEventEngine | Триггеры, мост «мир → рынок» (без самого рынка) |
| 3.5. Квестовый хук | 1–2 | опционально | Реактивные активити на события мира (TD-89) |
| 4. Gossip | 5–7 | Memory system | NPC помнят, сплетни, distortion |
| 5. Named | 3–4 | Named NPCs | Именные NPC, captain perks |
| 6. News | 2–3 | News log | Лента событий в станциях |
| **Итого** | **21.5–28** | | **Мир живёт без игрока** (без экономики — она в блоке C) |

## 6. Зависимости от других roadmap

> Этот раздел — единственное место, где Living World говорит о чужих планах.
> Все ссылки — **входящие**: мы берём, нам не назначают.

### 6.1. Границы с другими документами

| Тема | Кто владеет | Что делает Living World |
|---|---|---|
| **Бой (фазовая машина, 20.2/20.3, `resolveFire`, `fireRate`)** | [`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md), TD-20.x | Не трогает. Агрегированный бой — упрощённый, в `NpcDescriptor.hullPercent`, фазы и effect-слой не участвуют |
| **Effect-слой (`TD-108a/b/c`)** | [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md) шаг 4 + `COMBAT-ROADMAP` | Не трогает. NPC-ауры в Warm/Cold не симулируются |
| **Слоты/статы/инвентарь** | [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md) шаги 0–3 | Только читает: `hullPercent` материализуется в `ShipInstance` через `ShipFactory` + единый расчёт статов (шаг 1) |
| **Квесты/активити, panel registry, `imageId`, linked-write** | [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md) | Только читает и публикует события. `PUBLISH_EVENT`/`TriggerEvent` — их примитивы (Фаза 3.5) |
| **Динамический рынок (`MarketOffer.condition`, цена, `MarketAccess`, Repair)** | [`ROADMAP.md`](ROADMAP.md) блок C + [`TD-22-f3-economy-design.md`](TD-22-f3-economy-design.md) | **Не дублирует.** Задача 3.2 — только публикация событий в шину |
| **`TD-88 TickScheduler`** | [`TD-88-tick-scheduler.md`](TD-88-tick-scheduler.md) | Потребитель. Если шедулер уже есть — берём; если нет — делаем под один потребитель (мир), `CombatEngine` не переводим |

### 6.2. Входящие зависимости (что должно быть сделано до нас)

| Зависит от | Почему |
|---|---|
| **INVENTORY-ROADMAP шаг 1** | Боевые параметры приходят из модулей; допустимо начать LOD без него (Фазы 0–1.1), агрегатный бой (1.2) — только после |
| **TD-88 TickScheduler** | Без scheduler'а нет тиканья Warm/Cold (см. гейт в Фазе 0) |
| **TD-79b Hangar cycle** | Материализация начинается с `InHangar` (ЗАКРЫТ) |
| **TD-80 Reputation** | ReputationEngine уже есть, нужно связать с WorldEventEngine |
| **ACTIVITY-ROADMAP Фаза 1** | Только для Фазы 3.5 (реактивные активити). Без неё — пропускаем |
| **ACTIVITY-ROADMAP Фаза 5 (сеть)** | Только для кооп-мира (мир на хосте, клиенты читают). Не блокирует solo |

### 6.3. Исходящие (что мы даём другим)

| Кому | Что |
|---|---|
| [`ROADMAP.md`](ROADMAP.md) блок C | События `ShipKilledEvent`/`WorldEventEngine` как источник мира для динамического рынка |
| [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md) Фаза 6 | `npcRef` → живой NPC (голос), из живого мира |

## 7. Что НЕ в Living World

| Что | Где |
|---|---|
| **Динамический рынок, condition, Repair, MarketAccess** | Блок C [`ROADMAP.md`](ROADMAP.md) — здесь только события мира (§6.1) |
| LLM-директор | Фаза 8+ |
| Кооп (сеть) | Фаза 5 |
| Hyperjump | После Living World |
| Surface scenes | TD-94 |
| Transport | TD-95 |
| Мировая угроза (Доминаторы) | Фаза 8+, hook GLOBAL_THREAT заложен |
