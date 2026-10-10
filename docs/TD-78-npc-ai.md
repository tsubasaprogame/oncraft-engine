<COMPRESSED>
# TD-78 — NPC AI вне боя (живой мир)

Дата: 2026-10-07
Статус: design
Связанные: TD-63 (turn-based), TD-20.7c (Living World), TD-65 (§5 AIPilot)

## 0. Проблема

После слияния боя (TD-63 шаг 5, `59a2328`) ходы идут в **пустом мире**:
игрок нажимает «Ход», проходят 90 тиков, но **NPC стоят на месте**.
Двигается только корабль игрока.

Причина: спавнер создаёт NPC **без цели** — `targetCoordinates = null`.
Движение в `SystemSession.tick` идёт только для кораблей с непустой целью.

**Следствие:** пошаговость есть, но наблюдать нечего. Мир мёртв.

## 1. Коллизия нумерации (исправить в этом же TD)

Номер **TD-54** означает РАЗНОЕ в двух документах:

| Файл | Что такое TD-54 | Актуально? |
|---|---|---|
| `AI_CONTEXT.md:589` | NPC AI вне боя, ~неделя | ✅ это и делаем |
| `docs/TD-63-design.md:105` | NPC AI вне боя, ~неделя | ✅ |
| `docs/ROADMAP.md:162` | **SystemMapView decompose**, 1–2 дня | ❌ **устарело** |
| `docs/TD-20.7-design.md:293` | **SystemMapView decompose**, 1–2 дня | ❌ **устарело** |

**Почему устарело:** разбиение `SystemMapView` **уже сделано** в этой сессии
(TD-74 шаги 4a-4g): 1723 → 1160 строк, 7 коммитов. А `ROADMAP.md` продолжает
числить его как несделанную задачу в приоритете «высокий».

**Действие:** эта задача получает номер **TD-78**. В `ROADMAP.md` и
`TD-20.7-design.md` строки TD-53/TD-54 пометить как закрытые
(разбиение `Main.kt` — TD-73 сделано частично, `SystemMapView` — TD-74 сделано).

## 2. Что уже есть в коде (не изобретать)

### 2.1. `AIPilot` — есть, но только для боя

`combat-model/.../AIPilot.kt` (215 строк). Умеет:
- `fillPlan(state, shipId, profile, playerIds, weaponResolver, isHostile, ...)` → `CombatPlan?`
- Выбор цели среди враждебных по `isHostile(faction, other.faction)`
- `aggression < 0.3` → **EVADE**: уход к ближайшему jump point, иначе бегство от угрозы
- `aggression >= 0.3` → **ENGAGE**: выбор цели, сближение, retreat при `hpFrac < retreatHpThreshold`
- Waypoints клампятся к границам системы

**Ключевое:** `fillPlan` возвращает `null`, если **врагов нет**:
```kotlin
val enemies = state.ships.values.filter { ... isHostile(...) }
if (enemies.isEmpty()) return null
```
То есть в мирное время `AIPilot` **бесполезен** — он спроектирован только под бой.

### 2.2. `AiProfile` — параметры поведения

`combat-model/.../AiProfile.kt`: `aggression`, `targetStrategy`, `lowHpBehavior`,
`evasionWeight`, `retreatHpThreshold`, прочее.
Резолвится через `SystemSession.aiProfileResolver: (factionId) -> AiProfile?` (L97),
вызов — `SystemSession.kt:360`: `val profile = aiProfileResolver(ship.faction) ?: continue`.

### 2.3. `behavior` в блюпринте — есть, но теряется

`EntityBlueprint.behavior: String?` (`:blueprint-model`, L35).
Используется **только для фильтрации при спавне**:
```kotlin
// SystemSpawner.kt:176
bp.behavior != null && bp.behavior in allowedBehaviors
```
Спавнер (`SystemSpawner.kt:103-112`) создаёт `ShipInSpace` так:
```kotlin
val shipInSpace = ShipInSpace(
    shipId = instanceId, ship = shipWithId, coordinates = pos,
    velocity = Velocity.ZERO, heading = ...,
    controller = ControllerType.AI_PIRATE,      // ← ВСЕГДА AI_PIRATE
    faction = bp.faction ?: "neutral",
    blueprintId = bp.id                          // ← behavior НЕ сохраняется
)
```

**Два дефекта:**
1. `behavior` берётся из блюпринта и **выбрасывается** — в `ShipInSpace` его нет.
2. `controller = AI_PIRATE` **захардкожен** для всех — даже для `"trader"` и `"patrol"`.

### 2.4. `ShipInSpace` — что есть для навигации

`system-state/.../ShipInSpace.kt`: `targetCoordinates: Coordinates?`,
`targetObjectId: String?`, `targetFloatX/Y: Float?`, `blueprintId: String?`,
`controller: ControllerType`, `faction`, `velocity`, `positionFloat`.

**Точка входа есть** — `targetCoordinates` уже поддерживается движением.

## 3. Дизайн

### 3.1. Проблема с `targetObjectId` — важное ограничение

Поле `targetObjectId` используется **двумя** механизмами:
- автопилот (`setAutopilotTargetById`) — ведёт корабль к объекту по id;
- бой (`AIPilot` / `combatSetTarget`) — наведение оружия.

**Это уже создавало конфликт** (TD-65: «Следовать» убрано именно поэтому).
Для NPC AI нужно **разделить** эти понятия.

**Решение:** для мирных NPC использовать **только** `targetCoordinates`
(точка, вычисленная поведением), не трогая `targetObjectId`.
Тогда автопилот и бой не конфликтуют.

### 3.2. Где живёт поведение

**Вариант A (рекомендуется):** новый `NpcPilot` в `:combat-model` рядом с `AIPilot`.
Почему там: `AIPilot` уже в `:combat-model`, и он не имеет зависимостей на `:app`
(правило из `AGENTS.md`). Оба пилота видят `SystemState`/`ShipInSpace`.

**Вариант B:** в `:slices-session` рядом с `SystemSession`.
Почему хуже: раздувает `SystemSession` (724 строки), а поведение — чистая
логика без состояния сессии.

### 3.3. API

```kotlin
object NpcPilot {
    /**
     * Дать NPC новую цель на ход. Возвращает waypoint или null,
     * если поведение не требует движения.
     */
    fun nextWaypoint(
        state: SystemState,
        shipId: String,
        behavior: NpcBehavior,
        systemMap: StarSystem,
        tick: Long,
        isHostile: (String?, String?) -> Boolean,
    ): Coordinates?
}
```

`result` → `ship.copy(targetCoordinates = wp, targetObjectId = null)`.

### 3.4. Поведения (из 20.7c)

| Поведение | Логика | Куда летит |
|---|---|---|
| **patrol** | Обход системы по точкам | Циклически по jump points / периметру |
| **trade** | Курс между планетами/станциями | Ближайшая планета со `facilities` типа MARKET |
| **hunt** | Поиск врагов | Ближайший враждебный корабль; если нет — патруль |
| **explore** | Обход дальних точек | Случайная точка у границы, затем новая |
| **escort** | Сопровождение | Держит позицию рядом с подопечным |

**Приоритет в бою:** если рядом враждебный корабль и `isHostile` истинно —
поведение **уступает** `AIPilot` (бой важнее расписания).

### 3.5. Хранение поведения

`behavior` сейчас теряется. Варианты:

**A.** Добавить `behavior: String?` в `ShipInSpace` (сериализуемое поле).
**B.** Не хранить, а резолвить из `blueprintId` через реестр блюпринтов в момент тика.

**Рекомендуется B:** не расширяет сериализуемую модель (save-совместимость),
а `blueprintId` **уже есть** в `ShipInSpace`. Резолв — через `BlueprintRegistry`.

### 3.6. Точка входа в тик

Правка в `SystemSession.tick`, небоевая ветка, **до** `flightEngine.tick`:

```kotlin
// TD-78: мирные NPC получают цель на ход.
for (s in state.ships.values) {
    if (s.shipId == playerShipId) continue
    if (s.targetCoordinates != null) continue      // уже есть цель
    if (s.shipId in hostileIds) continue           // бой ведёт AIPilot
    val behavior = resolveBehavior(s)
    val wp = NpcPilot.nextWaypoint(...)
    ...
}
```

**Важно:** этот блок не должен ломать существующее движение.
NPC без behavior (нет блюпринта в реестре) — остаются стоять, как сейчас.

## 4. Что НЕ входит

- Динамическая экономика (TD-22 Ф3).
- Расписания по времени суток (schedules — только типы поведения).
- Спавн/деспавн NPC по LOD (это 20.7a).
- Агрегатная симуляция вне активной системы (20.7b).
- Стыковка/торговля NPC с игроком (TD-77).

## 5. План работ

| # | Шаг | Оценка | Риск |
|---|---|---|---|
| 1 | `NpcBehavior` enum + резолв из `blueprintId` | 2-3 ч | низкий |
| 2 | `NpcPilot` каркас + `patrol` | 4-6 ч | низкий |
| 3 | `trade`, `explore` | 4-6 ч | низкий |
| 4 | `hunt`, `escort` | 4-6 ч | средний (конфликт с боем) |
| 5 | Врезка в `SystemSession.tick` | 2-3 ч | **средний** — трогает горячий путь |
| 6 | Тесты + фикс коллизии TD-54 в доках | 3-4 ч | низкий |

**Итого ~1 неделя** (совпадает с оценкой 20.7c и AI_CONTEXT).

**Шаги 1-3 — самостоятельная ценность:** уже этого хватит, чтобы мир ожил
(торговцы летают между планетами, патрульные обходят систему).

## 6. Риски

**1. Горячий путь.** Врезка в `SystemSession.tick` — это код, который выполняется
90 раз за ход. Наивный цикл по всем кораблям с поиском ближайшей цели даст
O(n²). При 3-6 NPC в системе — терпимо, но закладывать надо сразу.

**2. Конфликт с боем.** Если NPC получает `targetCoordinates` от `NpcPilot`,
а потом начинается бой — `AIPilot` может перезаписать цель. Нужно чёткое
правило приоритета (см. §3.6: бой выигрывает).

**3. Мир может стать хаотичным.** 6 NPC, летающих случайно, выглядят хуже,
чем 6 стоящих. Нужны осмысленные маршруты (торговец — между рынками,
патрульный — по периметру), а не случайные точки.

**4. Мёртвые NPC.** Если корабль долетел и `behavior` не даёт новую цель —
он встанет. Нужно перевыбирать цель каждый ход, а не один раз.

## 7. Что нужно решить до реализации

**Q1. Хранение behavior — вариант A или B?** Рекомендуется **B** (без изменения
сериализуемой модели).

**Q2. Что делают NPC, когда достигли цели?** Стоят ход — или сразу новая цель?
Рекомендуется: новая цель в тот же ход, без простоя.

**Q3. Должны ли NPC реагировать на игрока?** Например, торговец — убегать,
если игрок агрессивен. Пока предлагается: **нет**, только через `isHostile`.

**Q4. Влияет ли `aiProfileResolver` на мирных NPC?** Сейчас он резолвится по
`faction` и даёт боевой профиль. Для мирных нужен ли отдельный профиль
(скорость, дистанция реакции) — или хватит `behavior`?

## 8. Связь с пошаговостью (TD-63)

`AI_CONTEXT.md:695` содержит предупреждение:

> ОСТАЛОСЬ: шаг 2 (TD-54 NPC AI, ~нед) — без него пошаговость в мёртвом мире:
> ходы идут, NPC стоят.

То есть **TD-78 — это разблокировка TD-63**. Пошаговость уже работает
(шаги 3, 4, 5 сделаны), но оценить её нельзя, пока нечего наблюдать.

**Рекомендация:** делать TD-78 **до** остальных хвостов (TD-65 панель пушек,
TD-73 шаги 7-8), потому что это единственная задача, которая меняет
ощущение от игры, а не её внутреннее устройство.


</COMPRESSED>