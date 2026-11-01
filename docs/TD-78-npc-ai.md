<COMPRESSED>
# TD-78 — NPC AI: состояния и поведение (живой мир)

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `NpcBehavior`, `NpcState`, `PursueConsideration` с пиратской логикой; 13 тестов NPC AI в `:combat-model`. В документе ошибочно указано «шаг 8 PIRATE не сделан».

Дата: 2026-10-07
Статус: **done 95%** (Шаги 1-7 реализованы и визуально подтверждены; остался Шаг 8 — PIRATE)
Связанные: TD-63 (turn-based), TD-20.7c (Living World), TD-77 (данные для тултипов), TD-79 (живой трафик)

## 0. Проблема

После слияния боя (TD-63 шаг 5, `59a2328`) ходы идут в **пустом мире**:
игрок нажимает «Ход», проходят 90 тиков, но **NPC стоят**.
Причина: спавнер создаёт NPC без цели — `targetCoordinates = null`.

**Следствие:** пошаговость есть, наблюдать нечего.

## 1. Ключевой принцип (утверждён пользователем)

> «Сначала состояние, потом поведение — мы делаем сложную АИ систему»

Это значит: **NPC сначала имеет СОСТОЯНИЕ, и только потом решает, что делать.**
Поведение — не набор жёстких скриптов, а функция от состояния + окружения.

**Обратное проектирование (как делают плохо):**
```
if (behavior == "trade") { лети к рынку }   // состояние нет — NPC «пустой»
```

**Правильное:**
```
состояние = { что делаю, куда направляюсь, что знаю, чем занят, что нужно }
поведение = f(состояние, окружение, черты)  // решает, как изменить состояние
```

**Пример на словах пользователя:** NPC может **стоять в доке на ремонте**,
но при этом он **действует** — ремонтируется. «Без простоя» означает:
даже стоя на месте, NPC имеет состояние и цель, а не «повис без задачи».

## 2. Следствие: система расширяемая (как у напарника)

> «Можно расширить систему для хранения или обработки данных, например
> такой же как у напарника или других рейнджеров, чтобы у них всё было»

То есть **один механизм состояния** для:
- мирных NPC (торговцы, патрульные)
- врагов (пираты)
- **напарников** (спутники игрока)
- **других игроков/рейнджеров** (если появится кооп)

Не четыре разных системы, а **одна с разными наполнениями**.
Это архитектурное требование, а не пожелание.

## 3. Что уже есть в коде (не изобретать)

### 3.1. `ControllerType` — 6 значений, но используется одно

`system-state/.../ControllerType.kt` (11 строк):
```kotlin
enum class ControllerType {
    PLAYER_MANUAL, PLAYER_AUTOPILOT,
    AI_PIRATE, AI_TRADER, AI_PATROL, AI_CIVILIAN,
    SCRIPT
}
```

**Дефект:** `SystemSpawner.kt:109,135` ставит **`AI_PIRATE` всем** — включая
трейдеров и патрульных. В `CHANGELOG.md:37` это уже отмечено: «`ControllerType.AI_PIRATE`
у всех NPC, включая трейдеров».

**То есть тип контроллера есть, но не различается.** Это первая точка правки.

### 3.2. `SystemState.shipsByController(type)` — фильтрация готова

`system-state/.../SystemState.kt:62`:
```kotlin
fun shipsByController(type: ControllerType): List<ShipInSpace>
```
Плюс `shipsNear(coords, radius)` (L58) — для поиска ближайших.

### 3.3. `ShipInSpace` — иммутабельный, расширяется через `copy()`

`system-state/.../ShipInSpace.kt` (70 строк). Поля — всё `val`, методы `with*`.
Уже есть: `targetCoordinates`, `targetObjectId`, `targetShipId`, `blueprintId`,
`controller`, `faction`, `velocity`, `heading`, `fractionalAccum`.

**Расширить безопасно** — добавить поле = добавить `@JsonProperty` с дефолтом.

### 3.4. `AIPilot` — есть, но только для боя

`combat-model/.../AIPilot.kt` (215 строк). `fillPlan(...)` → `CombatPlan?`.
**Возвращает `null`, если врагов нет** — вне боя бесполезен.

Умеет: EVADE (`aggression < 0.3` → к jump point), ENGAGE (выбор цели, retreat
при `hpFrac < retreatHpThreshold`).

### 3.5. `AiProfile` — параметры боевого профиля

`aggression`, `targetStrategy`, `lowHpBehavior`, `evasionWeight`, `retreatHpThreshold`.
Резолвится через `SystemSession.aiProfileResolver` (L97), вызов L360.

### 3.6. `behavior` в блюпринте — теряется

`EntityBlueprint.behavior: String?` (`:blueprint-model:35`). Используется
**только для фильтрации** при спавне (`SystemSpawner.kt:176`), потом выбрасывается.

## 4. ДИЗАЙН: Слой 1 — СОСТОЯНИЕ (делаем первым)

### 4.0. Где живёт состояние — РЕШЕНО (важно!)

**Вопрос пользователя:** «учитывая что NPC могут менять корабль я не знаю».

Это реальная проблема: если хранить состояние в `ShipInSpace`, то при смене
корабля NPC **теряет личность** (цели, знания, репутацию, груз).

**Решение уже есть в проекте:** `PersistentInstance` (`world-model`, 70 строк) —
это «личность NPC», отдельная от корабля:

```kotlin
data class PersistentInstance(
    val instanceId: String,        // ← переживает смену корабля
    val blueprintId: String,
    val overrides: JsonNode?,      // delta от блюпринта
    val location: InstanceLocation,
    val state: InstanceState,
    val factionId: String?,
    val flags: Set<NpcFlag>,               // PlayerAttacked, PlayerMet, ...
    val lastAttackTick: Long?,
    val lastInteractionTick: Long?,
    val relations: Map<String, NpcRelation>  // репутация к каждому игроку
)
```

Уже есть методы: `adjustReputation(playerId, delta)`, `withFlag/withoutFlag`,
`effectiveOpinion(playerId, factionRep)` (= `faction*0.6 + personal*0.4`).

**Архитектурное решение:**

| Слой | Носитель | Что хранит |
|---|---|---|
| **Личность** | `PersistentInstance` | роль, цели, знания, репутация, груз, флаги |
| **Физика** | `ShipInSpace` | позиция, скорость, `targetCoordinates` |
| **Связь** | `ShipInSpace.shipId == PersistentInstance.instanceId` | уже есть |

**Смена корабля:** `PersistentInstance` живёт, `ShipInSpace` пересоздаётся.
Личность сохраняется — это то, что требовалось.

### 4.1. Расширение `PersistentInstance` — через `overrides` (РЕШЕНО)

**Решение пользователя:** «всё можно делать из джейсона, сделаем позже валидатор».

В `PersistentInstance` **уже есть** подходящее поле:
```kotlin
@JsonProperty("overrides") val overrides: JsonNode? = null,
// KDoc: «Хранит только overrides от blueprint (delta)»
```

**Текущее состояние (проверено):** поле **мёртвое** — создаётся как `null`
(`SystemSpawner.kt:94`, `InstanceFactory.kt:24`) и **никем не читается**
(`grep '\.overrides'` → 0 вхождений в живом коде).

**Что делаем:** оживляем его как хранилище AI-состояния:

```json
{
  "instanceId": "trader_sol-1a2b3c4d",
  "blueprintId": "trader_vessel",
  "overrides": {
    "npcRole": "TRADER",
    "goal": { "type": "TravelTo", "objectId": "earth" },
    "homeObjectId": "earth_station",
    "busyUntilTick": 0,
    "cargo": { "ore": 12, "food": 3 },
    "credits": 4500
  }
}
```

**Преимущества (почему так лучше, чем типизированные поля):**
- **Никаких правок класса** при добавлении поля — только JSON.
- **Save-совместимость автоматом** — неизвестные ключи игнорируются.
- **Один механизм** — `overrides` уже позиционируется как «delta».

**Цена (честно):**
- Нет типобезопасности — нужен **валидатор** (отложен пользователем, ок).
- Нужен слой чтения: `JsonNode` → типизированные геттеры.

**Альтернатива (типизированные `@JsonProperty` поля)** — проще читать, но каждое
новое поле требует правки класса и может ломать сериализацию.
**Выбрано первое.**

### 4.1.1. Слой доступа к `overrides`

Чтобы не разбрасывать `node["cargo"]?.asInt()` по коду — тонкий типизированный
фасад (расширения над `JsonNode`):

```kotlin
// Инженерный компромисс: JSON внутри, типизированный API снаружи
object NpcOverrides {
    fun role(node: JsonNode?): NpcRole?
    fun goal(node: JsonNode?): NpcGoal
    fun cargo(node: JsonNode?): Map<String, Int>
    fun withGoal(node: JsonNode?, goal: NpcGoal): JsonNode
    fun withCargo(node: JsonNode?, cargo: Map<String, Int>): JsonNode
}
```

**Принцип:** невалидный/отсутствующий JSON → **дефолт**, не исключение.
Позже поверх — валидатор (отдельный TD).

### 4.2. `NpcGoal` — что NPC делает сейчас

```kotlin
sealed interface NpcGoal {
    data object Idle : NpcGoal
    data class TravelTo(val objectId: String) : NpcGoal
    data class Patrol(val waypoints: List<Coordinates>) : NpcGoal
    data class FleeFrom(val shipId: String) : NpcGoal
    data class DockAt(val stationId: String, val reason: DockReason) : NpcGoal
    data class Escort(val shipId: String) : NpcGoal
    data class WaitAt(val objectId: String, val untilTick: Long) : NpcGoal
}
```

**Ключевое:** `DockAt(stationId, reason)` — ровно случай «стоит в доке на ремонте».
NPC **стоит**, но у него **есть цель** и он **действует** (ремонтируется).
Это и есть «без простоя».

### 4.3. Где живёт состояние

`ShipInSpace` НЕ расширяем — состояние живёт в `PersistentInstance` (см. §4.0).
Связь по `shipId == instanceId`.

## 5. ДИЗАЙН: Слой 2 — ПОВЕДЕНИЕ

### 5.1. `NpcBehavior` — решатель

Новый объект в `:combat-model` рядом с `AIPilot` (нет зависимостей на `:app`):

```kotlin
object NpcBehavior {
    /** Следующее состояние для NPC. Чистая функция. */
    fun nextState(
        self: ShipInSpace,
        instance: PersistentInstance,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long,
        isHostile: (String?, String?) -> Boolean,
    ): PersistentInstance
}
```

**Возвращает новый `PersistentInstance`** (новое состояние личности),
а не координаты. Куда лететь — вычисляется отдельно из `instance.goal` (слой перевода).

### 5.2. Разделение ответственностей

| Слой | Что делает | Файл |
|---|---|---|
| **Личность** | хранит роль, цель, груз, знания | `:world-model/PersistentInstance.kt` (расширить) |
| **Поведение** | изменить состояние по окружению | `:combat-model/NpcBehavior.kt` |
| **Навигация** | цель → `targetCoordinates` | `:combat-model/NpcNavigator.kt` |
| **Врезка** | вызвать всё в тике | `SystemSession.tick` |

Такое разделение позволяет добавить **напарника** (роль ALLY, цель ESCORT)
без правки поведения — только новая ветка в резолвере.

### 5.3. Роли (расширяемо)

```kotlin
enum class NpcRole {
    TRADER, PATROL, PIRATE, CIVILIAN,
    ALLY,        // напарник игрока (из п.4 пользователя)
    RANGER,      // другие рейнджеры
}
```

Роль задаёт **набор допустимых целей**; поведение выбирает конкретную.
Резолв роли: из `ControllerType` (уже есть 6 значений!) или из `behavior` блюпринта.

## 6. ДИЗАЙН: врезка в тик

```kotlin
// SystemSession.tick, небоевая ветка, ДО flightEngine.tick
for (s in state.ships.values) {
    if (s.shipId == playerShipId) continue
    if (s.controller == ControllerType.PLAYER_MANUAL) continue
    if (s.controller == ControllerType.SCRIPT) continue

    // TD-78 §4.0: личность живёт в реестре, не в корабле.
    // Связь по shipId == instanceId.
    val instance = instanceRegistry.byId(s.shipId) ?: continue

    // 1. Обновить состояние (поведение)
    val newInstance = NpcBehavior.nextState(s, instance, state, map, tick, isHostile)
    if (newInstance != instance) instanceRegistry.update(newInstance)

    // 2. Перевести цель в координаты (навигация)
    val waypoint = NpcNavigator.waypointFor(newInstance.goal, state, map, tick)

    // 3. Применить к физике (только корабль)
    state = state.withShip(s.copy(
        targetCoordinates = waypoint,
        targetObjectId = null,          // TD-65: не трогаем боевое поле
    ))
}
```

**Ключевое отличие от v1:** поведение меняет `PersistentInstance` (личность),
а `ShipInSpace` (физика) только получает waypoint. Смена корабля не ломает личность.

**Про `targetObjectId`:** не используем у мирных NPC — это поле бьётся с боевым
наведением (конфликт уже всплывал в TD-65). Мирные работают через `targetCoordinates`.

## 7. Что НЕ входит

- Динамическая экономика (TD-22 Ф3) — груз/кредиты есть, торговли нет.
- Спавн/деспавн по LOD (20.7a).
- Агрегатная симуляция вне системы (20.7b).
- Стыковка игрока со станцией (TD-77).
- Расписания по времени суток.

## 8. План работ

| # | Шаг | Оценка | Риск |
|---|---|---|---|
| 1 | `NpcGoal`, `NpcRole`, фасад `NpcOverrides` | 6-8 ч | низкий |
| 2 | `ControllerType` — спавнер ставит правильный тип | 2-3 ч | низкий |
| 3 | `NpcBehavior` каркас + `TRADER`/`PATROL` | 6-8 ч | низкий |
| 4 | `NpcNavigator` (цель → waypoint) | 4-6 ч | низкий |
| 5 | Врезка в `SystemSession.tick` | 3-4 ч | **средний** |
| 6 | `PIRATE`, тесты | 6-8 ч | средний |
| **7** | **`ALLY`/`RANGER` (напарник)** | **отдельно** | средний |
| 8 | Фикс коллизии TD-54 в доках | 1-2 ч | низкий |

**Шаги 1-6 — самостоятельно ценны:** мир оживёт уже с TRADER + PATROL.
**Шаг 7 (напарник) — последний, по решению пользователя.**

**Валидатор JSON** — отдельный TD, позже (решение пользователя).

**Итого ~1.5 недели** (больше прежней оценки — из-за слоя состояния).

**Шаги 1-5 — самостоятельно ценны:** мир оживёт уже с TRADER + PATROL.

## 8.1. Статус выполнения (2026-10-08)

**Реализовано и подтверждено визуально:**

| Шаг | Что | Статус |
|---|---|---|
| 1 | `NpcRole`, `NpcGoal`, `DockReason`, `NpcState`, `NpcOverrides` | ✅ done |
| 2 | `NpcRole.fromBehavior()` + `toControllerType()`, спавнер | ✅ done (+ фикс алиасов `defensive→PATROL` и т.д.) |
| 3 | `NpcBehavior` (TRADER/PATROL/CIVILIAN), throttling, seeded RNG | ✅ done |
| 4 | `NpcNavigator.waypointFor()` | ✅ done |
| 5 | Врезка в `SystemSession.tick` (только RESOLVING), `flushDirty()` | ✅ done |
| 6 | Перф-тест + Edge Cases | ✅ done |
| 7 | Визуальная проверка (цикл замкнулся) | ✅ done |

**Найденные и исправленные баги при Шаге 7 (TD-79a/Вариант C):**
- `lastDistance`/`initialDistance`-латч: замена velocity-латча на монотонность дистанции;
  защита `initialDistance < 5.0 ⇒ arrived`.
- `NpcRole.fromBehavior`: `valueOf()` падал на blueprint-алиасах → все патрульные
  становились CIVILIAN. Заменён на явный `when`.
- `decideCivilian` не проверял дистанцию → бросал путь, не долетев.
- `NpcNavigator.waypointFor(WaitAt)` возвращал координаты объекта → NPC «втыкался».
  Теперь `null` (стоят на месте).
- Цикл `WaitAt → TravelTo` выбирал ту же цель (dist≈0) → вечный `TravelTo` к себе.
  Фильтр текущего объекта + продление `WaitAt`, если других нет.

**Осталось:** Шаг 8 — `ALLY`/`RANGER` (напарник). `PIRATE` — см. §8.2.

## 8.2. Шаг 6 (PIRATE) — MVP / заглушка (2026-10-08)

**Статус:** MVP реализован (только движение + логи, без боевой системы/экономики/репутации).

**Видение пользователя:** пираты — это торговцы, которые летают как TRADER,
но сканируют окружение, ищут одиноких торговцев, оценивают риск и требуют сдачу.
Всё это тянется из экономики/грузов/модулей/боя/репутации — **их пока НЕТ**,
поэтому — заглушка с точками расширения.

**Реализовано (заглушка):**

- `NpcGoal.Pursue(shipId, untilTick)` — новый goal (как `TravelTo`, но цель — корабль).
- `NpcNavigator.waypointFor(Pursue)` → текущая позиция корабля-жертвы.
- `NpcBehavior.decidePirate`: базовый цикл как TRADER; если в `SCAN_RADIUS` есть
  одинокий TRADER (без PATROL/ALLY в `ESCORT_RADIUS`) → `Pursue`. При `dist < CATCH_DISTANCE`
  — лог `[PIRATE-X] caught [TRADER-Y]` + `WaitAt` (заглушка). Timeout и уход цели → новая цель.
- `NpcBehavior.decideTrader`: если пират в `THREAT_RADIUS` → `FleeFrom(pirateId)`;
  пират ушёл → возврат к торговому циклу.

**Параметры (подбираются визуально):**
`SCAN_RADIUS = 300`, `THREAT_RADIUS = 200`, `PURSUE_TIMEOUT = 300`, `CATCH_DISTANCE = 50`,
`ESCORT_RADIUS = 250`.

**Фиксы MVP (по итогам визуальной проверки):**

1. **Flee → к ближайшему ангару** (не в случайную сторону). `NpcNavigator.waypointFor(FleeFrom)`
   ведёт к ближайшему объекту с `hasHangar()` (долетит → `DockAt` → `InHangar` → пират не достанет).
   Fallback (ангаров нет) — от угрозы, но **не выходя за границы карты**.
2. **`raidTendency`** — мирная агрессия в `NpcState` (`@JsonProperty`, дефолт `0.5f`,
   seeded `rng.nextFloat()` при спавне). **Отдельно от боевого `AiProfile.aggression`**.
   `< 0.5` — мирный (летает как TRADER), `>= 0.5` — охотник.
3. **Bounds** — погоня отменяется, если `dist > SCAN_RADIUS * 1.5` **или** пират за границами
   карты (`PURSUE_BOUNDS_MARGIN`). Фиксит «телепорт в центр» за карту.
4. **Flee временный + гистерезис** — вход при `dist < THREAT_RADIUS`, выход при
   `dist > THREAT_RADIUS * 1.5`; состояние `NpcState.isFleeing` сохраняется между тиками
   (иначе flip-flop на границе). Выход также при достижении ангара.
5. **`FactionRelations`** (статическая таблица) — бежать/атаковать только **враждебных**.
   Основной путь — по строкам фракций (`"pirates"`/`"merchants"`/`"federation"`),
   fallback — по ролям (`PIRATE` vs `TRADER`/`PATROL`/`ALLY`). Обе известные фракции
   совпадают → дружественные.

**Точки расширения (TODO):**
- `decidePirate`: `// TODO: TD-XX scan cargo (economy) → assess risk (combat) → demand surrender (diplomacy)`
- `decideTrader`: `// TODO: TD-XX surrender cargo/money (economy) if caught`
- `SystemSession.processHangarTransitions`: `// TODO: TD-XX pirate raid affects reputation, patrol response`
- `FactionRelations`: `// TODO: TD-80 reputation` — заменить статическую таблицу на
  персистентную per-actor/per-faction репутацию.
- `NpcState.raidTendency`: `// TODO: TD-80` — унифицировать в reputation profile.

**Отложено (следующие ТД):**
- «прыжок в другую систему» — TD-79c (межсистемные перелёты).
- «сдача груза/денег» — экономика.
- «урон/ХП» — боевая система.

**Тесты:** `NpcBehaviorPirateTest` (13 шт.: flies like trader, pursues lone trader,
no pursuit of escorted, loses far target, cycles after catch, trader flees,
peaceful pirate not pursuing, no flee from peaceful/friendly pirate, flee-from-hostile,
hysteresis exit, out-of-bounds abandon, give-up when target in hangar);
`NpcNavigatorTest` (Pursue waypoint, flee-to-hangar, flee fallback bounds);
`NpcGoalSerializationTest` (Pursue round-trip).

## 9. Риски

**1. Горячий путь.** Врезка в `tick` выполняется 90 раз за ход.
Наивный O(n²) при 6 NPC терпим, но закладывать сразу.

**2. Конфликт с боем.** `AIPilot` и `NpcBehavior` оба пишут `targetCoordinates`.
Правило: **если есть враждебный рядом — выигрывает AIPilot** (бой важнее расписания).

**3. Хаос хуже пустоты.** 6 NPC, летающих случайно, выглядят **хуже**, чем стоящие.
Нужны осмысленные маршруты, а не случайные точки.

**4. Расширяемость может стать чрезмерной.** Слой состояния легко раздуть.
Правило: добавляем поле только когда **поведение его реально читает**.

## 10. Открытые вопросы

**Q1. Где живёт состояние?** ✅ **РЕШЕНО (см. §4.0):** в `PersistentInstance`,
НЕ в `ShipInSpace`. Причина: NPC может сменить корабль — личность должна выжить.

**Q2. Роль из `ControllerType` или из `behavior` блюпринта?**
✅ **РЕШЕНО:** из `ControllerType` — он уже есть, типизирован, и спавнер его ставит.
`behavior` — оставить как подсказку для будущего.

**Q3. Напарник (`ALLY`) — с какого шага?**
✅ **РЕШЕНО пользователем:** **последний шаг** (шаг 7). Роли `ALLY`/`RANGER`
объявлены в enum сразу (архитектура готова), поведение — после живого мира.

**Q4. Типизированные поля или `overrides` (JSON)?**
✅ **РЕШЕНО пользователем:** **через `overrides`**. Валидатор — позже, отдельным TD.
См. §4.1.

## 11. Связь с пошаговостью

`AI_CONTEXT.md:695`: «без него пошаговость в мёртвом мире: ходы идут, NPC стоят».

**TD-78 — разблокировка TD-63.** Пошаговость работает (шаги 3-5), но оценить
её нельзя, пока нечего наблюдать.

**Рекомендация:** делать **до** остальных хвостов — это единственная задача,
которая меняет ощущение от игры, а не её внутреннее устройство.


</COMPRESSED>