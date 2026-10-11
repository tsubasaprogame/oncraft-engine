# TD-80 — Репутация

Дата: 2026-10-08
Статус: design (v1 — на ревью)
Связанные: TD-78 (NPC AI), TD-81 (Utility AI), TD-79 (живой трафик)

## 0. Назначение

Документ-задел под систему репутации и связанные механики, которые на неё опираются
(агрессия пиратов, «умный маршрут» торговца, межсистемные перелёты). Реализация — позже.

Разделы ниже фиксируют **уже принятые решения** и **точки расширения** в текущем коде.

---

## 1. Единый источник враждебности — ✅ СДЕЛАНО (Шаг A, `6dd9792`)

**Было:** два источника враждебности — `FactionRelations` (хардкод, `world-model`) и
`FactionRegistry` (data-driven, `content/factions/*.json`). AIPilot использовал один,
NpcBrain — другой.

**Стало:** единственный источник — `FactionRegistry.isHostile(a, b)` (по `Faction.hostileTo`).
- `FactionRelations` **удалён**.
- `NpcContext.isHostile` (лямбда) прокидывается из `SystemSession` (тот же `registry.faction.isHostile`, что у AIPilot).
- `FleeConsideration` использует `ctx.hostile(...)`.

**Итог:** и бой (AIPilot), и мирное поведение (NpcBrain) считают враждебность одинаково.

---

## 2. Per-pirate aggression — ЗАДЕЛ

**Сейчас (TD-81 Step B, `a17a35d`):** все пираты одинаково агрессивны — gate `raidTendency`
убран из `PursueConsideration`. `NpcState.raidTendency` **сохранён** как задел:

```kotlin
@JsonProperty("raidTendency") val raidTendency: Float = 0.5f
// TODO: TD-80 reputation — per-pirate aggression via reputation.
//   Пока НЕ используется в решении (все пираты охотятся).
```

**План:** вернуть вариативность через **репутацию**, а не через статический `raidTendency`:
`PursueConsideration.score` учитывает персональную репутацию пирата/порог риска
(аналогично `FleeConsideration`).

**Точки интеграции:** `PursueConsideration.score`, `NpcContext.reputation`.

---

## 3. «Умный маршрут торговца» — ЗАДЕЛ

**Проблема:** торговец выбирает цель случайно из `hangarObjectIds()` — не оценивает риск.

**Видение:** маршрут выбирается с учётом:
- текущего **HP/shield** корабля (дотянет ли до ангара, если пират атакует);
- **известных пиратов** в системе (где видели, сколько);
- **стоимости груза** (риск × ценность);
- **репутации** в целевой системе (враждебная зона — не лететь).

**Логика:** «долечу ли до ангара, если нападут? Если нет — отказ от рейса / прыжок в другую систему».

**Зависимости (почему не сейчас):**
- **HP-система** (hull/shield уже есть в `ShipInstance`, но нет урона — бой — заглушка);
- **экономика** (груз, цены — нет);
- **репутация** (§4);
- **межсистемные перелёты** (§5).

**Точки интеграции:** `TradeConsideration.score` (риск-фактор цели), `NpcContext` (hp/cargo/reputation).

---

## 4. Модель репутации (черновик)

**Что уже есть (из разведки):**
- `Faction` / `FactionRegistry` (data-driven, рабочая);
- `PlayerState.reputation: Map<String,Int>` + `ReputationEngine` (движок есть, **не подключён** к EventBus);
- `PersistentInstance.relations: Map<String, NpcRelation>` + `NpcRelation.reputation` (−100..100),
  `effectiveOpinion` (формула `factionRep·0.6 + personal·0.4`);
- `ReputationChangedEvent`, `DialogueAction.AddReputation`, `MissionReward.reputation`.

**План:**
- faction-rep → `PlayerState.reputation`; personal-rep → `PersistentInstance.relations` (новых реестров не надо);
- подключить `ReputationEngine` к `InMemoryEventBus` + правила (`ReputationRule`) на атаку/бой/торговлю;
- `NpcContext.reputation` начинает заполняться → влияет на `FleeConsideration`/`PursueConsideration`.

---

## 5. Межсистемные перелёты (TD-79c) — ЗАДЕЛ

**Что уже есть:**
- `JumpPoint(id, targetSystemId, ...)` в `StarSystem`; заполнены у всех 6 систем;
- `Galaxy(routes)` — реальный граф в `milky_way.json`;
- `InstanceLocation.InTransit(fromSystemId, toSystemId, arrivalTick)` — **уже используется**
  (`SystemSession` пишет при выходе за карту/у jump point; `SystemSpawner` конвертирует при входе).

**Пробел:** `arrivalTick` вычисляется, но **нигде не читается** — прилёт по факту загрузки системы,
«догоняющей» симуляции нет. `NpcGoal.JumpTo` не существует.

**План:** `NpcGoal.JumpTo(fromSystemId, toSystemId, jumpPointId)` (по образцу `Pursue`) +
чтение `arrivalTick` + догоняющая симуляция. Отдельный ТД (15–20 ч).

---

## 6. Порядок

| # | Что | Статус |
|---|---|---|
| 1 | Единый источник враждебности (`FactionRegistry`) | ✅ сделано |
| 2 | Все пираты агрессивны (`raidTendency` gate убран) | ✅ сделано |
| 3 | Диагностика посадки трейдеров (баг прилипания) | 🔄 в работе |
| 4 | Per-pirate aggression через репутацию | задел |
| 5 | «Умный маршрут торговца» (HP + риск) | задел |
| 6 | Межсистемные перелёты (TD-79c) | задел |
