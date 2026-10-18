# TD-81 — Utility AI для NPC

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `NpcBrain`, `Consideration`, `RoleWeights`, `StubConsiderations` в `:combat-model` + тесты. В документе было «design (v1 — на ревью)».

Дата: 2026-10-08
Статус: design (v1 — на ревью)
Связанные: TD-78 (NPC AI), TD-79 (живой трафик / ангары), TD-80 (репутация)

## 0. TL;DR

Текущая модель «роль = программа поведения» (`decidePirate` / `decideTrader` / `decidePatrol`)
**не масштабируется**: каждая новая механика (репутация, экономика, бой) требует правок
в каждой роли, а роли дублируют логику (flee у TRADER, pursue у PIRATE — симметричные
проблемы, чинившиеся порознь).

Переходим на **Utility AI**: одна точка решения, независимые «оценки ситуации»
(considerations), веса по роли. Один фикс в `FleeConsideration` работает у всех ролей.

**Объём:** 10–15 ч. **Риск:** средний (центральный код, но с тестами — управляемо).

---

## 1. Проблема (текущая модель)

`combat-model/src/main/kotlin/org/oncraft/combat/model/NpcBehavior.kt`:

```
update() → decideNextGoal(role) → when(role) {
    TRADER   -> decideTrader(...)
    PIRATE   -> decidePirate(...)
    PATROL   -> decidePatrol(...)
    CIVILIAN -> decideCivilian(...)
    ALLY     -> Idle  // TODO
    RANGER   -> Idle  // TODO
}
```

Каждый `decideXxx` — свой `when(goal)` (Idle / TravelTo / DockAt / Landing / …).

**Симптомы (реальные, из истории TD-78/79):**

1. **Дублирование логики.** Flee живёт в `decideTrader` (блок `nearestThreat`), pursue —
   в `decidePirate`. Обе штуки завязаны на «пират рядом / торговец рядом» — но написаны
   **порознь**, поэтому фиксы приходилось делать дважды (гистерезис, bounds, faction check).

2. **Каждый фикс — новая ветка внутри роли.** «Трейдер не садится» → правим `decideTrader`;
   «пират летит за карту» → правим `decidePirate`. Это O(N ролей) правок на одну проблему.

3. **Нет композиции.** Нельзя выразить «трейдер, который стал пиратом» или «пират, который
   убегает от патруля» — роль жёстко задаёт программу.

4. **Не масштабируется.** TD-80 (репутация: «атаковать или нет»), экономика (груз, цена риска),
   бой (HP/hp-threshold flee) — всё это в текущей модели = правки в каждой роли + новые поля
   в каждой ветке.

---

## 2. Целевая модель — Utility AI

**Одна точка решения для всех NPC.** Каждое решение = взвешенная оценка нескольких
независимых «рассмотрений» (considerations).

```
                    NpcContext (снимок мира)
                            │
        ┌───────────────────┼───────────────────┐
   TradeConsideration  FleeConsideration  PursueConsideration  PatrolConsideration  Defend  Idle
        │  score()          │  score()          │  score()
        └───────────────────┴───────────────────┘
                            │
              score * roleWeight[type]  →  argmax
                            │
                     propose(ctx) → NpcGoal
```

- **Consideration** — независимая оценка: `score(ctx) → Float [0..1]` (актуальность сейчас)
  + `propose(ctx) → NpcGoal?` (что делать, если выбрали).
- **Weights по роли** — матрица профилей (см. §4). То же рассмотрение с разными весами =
  разное поведение роли. TRADER: `TRADE=1.0, FLEE=0.8`; PIRATE: `TRADE=0.2, PURSUE=1.0`.
- **NpcContext** — снимок окружения: `self`, `system`, `systemState`, `nearby`, `tick`
  (+ задел: `cargo`, `credits`, `hp`, `reputation`).

---

## 3. Интерфейсы (черновик)

```kotlin
package org.oncraft.combat.model.ai

/** Снимок окружения NPC для принятия решения. */
data class NpcContext(
    val self: NpcSelf,                      // ship, state (NpcState), role
    val system: StarSystem,
    val systemState: SystemState,
    val nearby: List<ShipInSpace>,          // соседние корабли (уже отфильтрованы по радиусу)
    val tick: Long,
    // --- задел (пока null/0) ---
    val hp: Int? = null,                    // TD-80: бой
    val cargo: Map<String, Int> = emptyMap(),// TD-80: экономика
    val credits: Int = 0,                   // TD-80: экономика
    val reputation: Map<String, Int> = emptyMap() // TD-80: репутация
)

data class NpcSelf(
    val ship: ShipInSpace,
    val state: NpcState,                    // роль, goal, isFleeing, raidTendency, …
    val role: NpcRole
)

enum class ConsiderationType { TRADE, FLEE, PURSUE, PATROL, DEFEND, IDLE }

/** Независимое «рассмотрение». Чистая функция от NpcContext. */
interface Consideration {
    val type: ConsiderationType
    /** Актуальность сейчас, [0..1]. 0 = не актуально. */
    fun score(ctx: NpcContext): Float
    /** Действие, если это рассмотрение победило. */
    fun propose(ctx: NpcContext): NpcGoal?
}

/** Одна точка решения для всех NPC. */
object NpcBrain {
    private val considerations: List<Consideration> = listOf(
        TradeConsideration, FleeConsideration, PursueConsideration,
        PatrolConsideration, DefendConsideration, IdleConsideration
    )

    fun decide(ctx: NpcContext): NpcGoal {
        return considerations
            .map { it to it.score(ctx) * ctx.self.role.weight(it.type) }
            .filter { it.second > 0f }
            .maxByOrNull { it.second }
            ?.first?.propose(ctx)
            ?: NpcGoal.Idle
    }
}

/** Веса ролей: role → (type → weight). */
fun NpcRole.weight(type: ConsiderationType): Float = RoleWeights.of(this, type)
```

> Примечание: `score * weight` — простейшая схема (argmax). Если позже понадобится —
> добавляется «порог активации» и tie-break по приоритету типа.

---

## 4. Весовая матрица ролей (черновик — уточнить визуально)

| Роль     | TRADE | FLEE | PURSUE | PATROL | DEFEND | IDLE |
|----------|-------|------|--------|--------|--------|------|
| TRADER   | 1.0   | 0.8  | 0.1    | 0.2    | 0.0    | 0.3  |
| PIRATE   | 0.2   | 0.4  | 1.0    | 0.0    | 0.0    | 0.2  |
| PATROL   | 0.0   | 0.3  | 0.5    | 0.6    | 1.0    | 0.2  |
| CIVILIAN | 0.3   | 1.0  | 0.0    | 0.0    | 0.0    | 0.8  |
| ALLY     | 0.2   | 0.6  | 0.4    | 0.2    | 0.8    | 0.3  |
| RANGER   | 0.5   | 0.5  | 0.5    | 0.4    | 0.3    | 0.3  |

Матрица — **данные**, не код. Роль = профиль весов. Смена поведения роли = правка одной строки.

---

## 5. Как это решает проблемы

### 5.1. Репутация (TD-80)
`FleeConsideration.score(ctx)`:
```kotlin
val hostileNearby = ctx.nearby.any { FactionRelations.isHostile(...) }
val repBad = ctx.reputation[pirateFaction] ?: 0 < HOSTILE_THRESHOLD
return if (hostileNearby || repBad) 0.9f else 0f
```
Один раз правишь `FleeConsideration` → работает у **всех** ролей (TRADER, CIVILIAN, PATROL).

### 5.2. HP (бой)
```kotlin
// FleeConsideration
val hpFactor = ctx.hp?.let { 1f - it.toFloat() / maxHp } ?: 0f
return (baseThreat + hpFactor).coerceIn(0f, 1f)
```
Раненый пират начнёт убегать — **без** правок в `decidePirate`.

### 5.3. Груз (экономика)
```kotlin
// PursueConsideration
val cargoValue = ctx.cargo.values.sum()
return (cargoValue.toFloat() / CARGO_SCALE).coerceIn(0f, 1f)
```
Богатый торговец (много груза) → привлекательная цель.

### 5.4. Композиция ролей
Трейдер может стать пиратом, когда `PURSUE.score * 0.1 > TRADE.score * 1.0`
(голодный/без груза/без работы) — **бесплатно**, без специального кода.

### 5.5. Один фикс вместо N
Историческая боль: «flee-to-hangar» правился в `decideTrader`, «bounds» — в `decidePirate`.
В Utility AI оба фикса — в **respective consideration**, автоматически для всех ролей.

---

## 6. Этапы внедрения

| Этап | Что | Файлы | Статус |
|---|---|---|---|
| 6.1 | Каркас: `NpcContext`, `NpcSelf`, `Consideration`, `ConsiderationType`, `NpcBrain`, `RoleWeights` | `combat-model/.../ai/` | ✅ DONE |
| 6.2 | `TradeConsideration` + `FleeConsideration` (порт `decideTrader` + `decideCivilian`) | `ai/TradeConsideration.kt`, `ai/FleeConsideration.kt` | ✅ DONE |
| 6.3 | `PatrolConsideration` (порт `decidePatrol`) | `ai/PatrolConsideration.kt` | planned |
| 6.4 | `PursueConsideration` (порт `decidePirate`) | `ai/PursueConsideration.kt` | planned |
| 6.5 | `IdleConsideration`, `DefendConsideration`. Переключить `NpcBehavior.update` на `NpcBrain.decide` | `NpcBehavior.kt` | ✅ DONE |
| 6.6 | Удалить `decideTrader`/`decidePirate`/`decidePatrol`/`decideCivilian` | `NpcBehavior.kt` | ✅ DONE |
| 6.7 | Тесты: каждый consideration изолированно + интеграционные (`NpcBrain` на профилях ролей) | `combat-model/src/test/.../ai/` | ✅ DONE |

**Важно:** на каждом этапе дерево должно **компилироваться и тесты — зелёными**.
Порядок 6.2–6.4 — по одному consideration за раз, с переключением на него и удалением
соответствующей ветки (чтобы не держать два источника правды долго).

### Прогресс

**6.1 DONE** (`0845c97`): каркас + 8 тестов `NpcBrainTest` (argmax, hysteresis, tie-break, fallback).

**6.2 DONE** (`94ce9ea`): `TradeConsideration`/`FleeConsideration` — 1:1 порт `decideTrader`+`decideCivilian`
(пул целей по роли: TRADER → `hangarObjectIds()`, CIVILIAN → планеты+луны; wait-тайминги 180-300 vs 600-900).
`decideNextGoal`: TRADER/CIVILIAN → `NpcBrain.decide`, остальные — старая логика.
`isFleeing` синхронизируется в `update` по выбранному goal (considerations — чистые). 11 тестов `TradeAndFleeConsiderationTest`.

**6.3 DONE** (`68a643c`): `PatrolConsideration` — 1:1 порт `decidePatrol`; PATROL → `NpcBrain`. `PatrolConsiderationTest` (4).

**6.4 DONE** (`42f060d`): `PursueConsideration` — 1:1 порт `decidePirate`; PIRATE → `NpcBrain`.
`PursueConsiderationTest` (8). Расхождений по весам не найдено.

**6.5+6.6 DONE**: все роли → `NpcBrain.decide` (единый код-путь). Удалены
`decideTrader`/`decidePirate`/`decidePatrol`/`decideCivilian` и 13 мёртвых хелперов
(`TradeTarget`, `tradeTargets`, `distanceToTarget/Object`, `nearestHangarFor`,
`outsideBounds`, `nearestThreat`, `roleOf`, `pickPirateTravelTarget`, `findLoneTrader`,
`isEscorted`, `generatePatrolWaypoints`, `civilianTargets`) + орфанные константы.

> **ALLY / RANGER:** теперь тоже идут через `NpcBrain` (единый код-путь). Веса — черновые,
> `DEFEND` — заглушка (`score=0`), реальное поведение Шага 7 (напарник) не реализовано.
> Практически они trader-like: летят по торговому циклу, реагируют на угрозы.
>
> **Итог TD-81:** ВСЕ роли используют Utility AI. Точка расширения — новый `Consideration`
> или правка `score()` существующего — работает сразу для всех ролей.

**Логгирование:** `NpcDebugLog` (slices-session) **удалён** в TD-79b; вместо него —
`NpcBrainLog` (`combat-model/.../ai/NpcBrainLog.kt`): `enabled`, `sink` (перехватчик), `log(line)`.
Топ-3 considerations логируются через него (`NpcBrain.decide`).

---

## 7. Что НЕ делаем сейчас

- **Репутация, экономика, бой** — только **задел**: поля в `NpcContext` (`hp`, `cargo`,
  `credits`, `reputation`), места в `score()` с `// TODO: TD-80`.
- **Utility AI — каркас**, наполняем позже. Сейчас цель — паритет поведения (роли ведут себя
  как раньше) + открытые точки расширения.
- **НЕ** трогаем: `AIPilot`/боевую систему (там своя логика планов), `SystemSession`
  (ангары/Landing/Takeoff остаются), `NpcNavigator` (остаётся: consideration лишь **выбирает
  goal**, а waypoint считает навигатор).

---

## 8. Оценка

| Этап | Объём |
|---|---|
| 6.1 каркас | 2-3 ч |
| 6.2-6.4 порт considerations | 4-6 ч |
| 6.5-6.6 переключение + удаление | 2-3 ч |
| 6.7 тесты | 3-4 ч |
| **Итого** | **10-15 ч** |

---

## 9. Риск

**Средний.** Центральный код (`NpcBehavior` — мозг всех NPC), но:

- Паритет поведения проверяется **существующими** тестами (`NpcBehaviorPirateTest`,
  `NpcBehaviorTest`, `SystemSessionNpcEdgeCasesTest`) — они должны остаться зелёными
  (или минимально адаптированными под новую структуру).
- Каждый consideration тестируется **изолированно** (чистая функция от `NpcContext`).
- Инкрементальный порядок (6.2–6.6) не держит дерево в сломанном состоянии.

**Главный риск:** неявное поведение в `NpcBehavior.update` (throttling, `lastWaypointGoal`,
`phaseStartTick`, `isFleeing`) — должно быть сохранено. Решение: `NpcBrain.decide` возвращает
только `NpcGoal`; вся stateful-обвязка остаётся в `update` как есть.

---

## 10. Открытые вопросы (на ревью)

**Q1. Где живут considerations — `object` или инстансы с зависимостями?**
Черновик: `object` (чистые функции). Но если появятся зависимости (RNG, реестры) — нужен
DI-контейнер или передача в `score(ctx)`.

**Q2. `score * weight` vs «нормализация + порог».**
Черновик: простой argmax. Если роли начнут «дёргаться» — добавить порог активации
(`score > 0.1`) и tie-break.

**Q3. Учитывать ли текущий goal (инерция)?**
Черновик: нет (каждый тик — свежее решение). Если появится «дрожание» — добавить
бонус к текущему goal (`+0.2`), чтобы NPC не переключался каждые 5 тиков.

**Q4. `DefendConsideration` — что это?**
Черновик: защита союзника/объекта (PATROL: DEFEND=1.0). Конкретика — после TD-80.

**Q5. Роль остаётся полем `NpcState.role` или становится вычисляемой?**
Черновик: остаётся (из blueprint), но веса — отдельная матрица `RoleWeights`.
