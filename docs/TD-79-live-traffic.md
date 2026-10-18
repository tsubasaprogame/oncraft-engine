# TD-79 — Живой трафик: ангары, вылеты, цикл рейсов

> **Статус (ревизия 2026-10-18):** ЧАСТИЧНО — ангары + `busyUntilTick` есть, вылет по таймеру и `SystemSpawner` работают. LOD/агрегация и materialize/dematerialize — нет. В документе было «design (v1 — на ревью)», но база реализована.

Дата: 2026-10-08
Статус: design (v1 — на ревью)
Связанные: TD-78 (NPC AI, состояния и поведение), TD-63 (turn-based), TD-20.7c (Living World), TD-54 (нумерация)

## 0. Проблема

TD-78 дал NPC **состояние и поведение в полёте**: трейдер летит к станции,
докинется, ждёт, летит к следующей. Но **все NPC всегда существуют в космосе**.

**Следствия:**

1. **Мир «полон» с первого тика.** Спавнер создаёт N кораблей в пустоте — они
   «висят» в космосе, даже когда по логике должны стоять в ангаре.
2. **Нет жизненного цикла.** У NPC нет фазы «нахожусь на станции / готовлюсь к
   вылету / лечу рейс». Есть только «лечу» и «жду у станции».
3. **`Land` — тупик.** После `DockAt` NPC уходит в `WaitAt` и остаётся в космосе;
   станция не становится **домом**, из которого корабль **вылетает**.

**Цель TD-79:** NPC живёт **между двумя пространствами** — ангаром станции и
космосом — и **циклично мигрирует** между ними: `InHangar → Takeoff → в космосе →
Land → InHangar`. Трафик становится наблюдаемым: станции «выпускают» и «принимают»
корабли, а не держат их вечно в вакууме.

## 1. Ключевой принцип

> **NPC — это `PersistentInstance`. `ShipInSpace` — временная runtime-проекция.**

NPC существует **всегда**, независимо от того, есть ли у него сейчас `ShipInSpace`:

```
PersistentInstance (личность, состояние, роль, груз, репутация)  ← ЖИВЁТ ВСЕГДА
        │
        ├── location = InHangar(stationId, systemId)  →  ShipInSpace НЕТ
        │      NPC «в доке»: ремонт, погрузка, ожидание окна вылета
        │
        └── location = InSystem(systemId, coords)     →  ShipInSpace ЕСТЬ
               NPC «в космосе»: летит, докинется, воюет
```

`ShipInSpace` создаётся **на вылете** (`Takeoff`) и уничтожается **при посадке**
(`Land`). Состояние (`NpcState`) при этом **не теряется** — оно живёт в
`PersistentInstance.overrides` (как и в TD-78).

Это снимает омонимию «NPC = корабль»: **корабль — лишь текущая проекция личности
в конкретном пространстве.**

### 1.1. Следствие: станция — это ёмкость без ограничений

Ангар станции хранит **список** `PersistentInstance`, находящихся в нём.
**Ёмкость — безграничная в модели.** Ограничения (если понадобятся) — это
**правило, а не структура данных**: UI потом сделает скролл/пагинацию по списку.

Мы **не** заводим `maxHangarCapacity` в модель. Причина: лимит ёмкости без
экономики — искусственное ограничение, которое сломает спавнер и породит
невыразимое состояние («NPC должен быть в ангаре, но места нет»).

## 2. Что уже есть в коде (не изобретать)

### 2.1. `InstanceLocation` — 5 вариантов, нет `InHangar`

`world-model/.../InstanceLocation.kt` (43 строки):
```kotlin
sealed interface InstanceLocation {
    data class InSystem(systemId, coordinates) : InstanceLocation
    data class OnPlanet(planetId)               : InstanceLocation
    data class InTransit(fromSystemId, toSystemId, arrivalTick) : InstanceLocation
    data object Destroyed : InstanceLocation
    data object Unknown   : InstanceLocation
}
```
**Дефект для TD-79:** нет позиции «в ангаре станции». `OnPlanet` — про поверхность
планеты, не про док. Нужен новый вариант `InHangar`.

### 2.2. `PersistentInstance.location` — уже мутабельный через `copy()`

`PersistentInstance.withLocation(newLocation)` существует — смена ангар↔космос
не требует нового API, только нового варианта `InstanceLocation`.

### 2.3. `NpcState` / `NpcGoal` — точки расширения готовы

`NpcGoal` — `sealed interface` с 7 вариантами (`Idle`, `TravelTo`, `Patrol`,
`FleeFrom`, `DockAt`, `Escort`, `WaitAt`), Jackson-полиморфизм через `"type"`.

`NpcState` хранит `role`, `goal`, `cargo`, `credits`, `homeObjectId`,
`busyUntilTick` — **`busyUntilTick` уже есть** и идеально ложится на «таймер
стоянки в ангаре». `homeObjectId` — ложится на «домашняя станция NPC».

### 2.4. `InstanceRegistry` — кэш состояний с `flushDirty()`

`getState`/`updateState`/`flushDirty` (TD-78) — работа с состоянием NPC уже
готова. `byId` / `all()` — для перечисления. Новый `InHangar`-фильтр добавляется
поверх, без ломки существующего API.

### 2.5. `SystemSpawner` — создаёт корабли, но не ангары

`SystemSpawner` ставит `ControllerType` (TD-78) и заполняет `SystemState.ships`.
Изменение: спавнер должен уметь **класть NPC в ангар** (PersistentInstance без
`ShipInSpace`) и решать по таймеру, кого выпустить.

### 2.6. `NpcRole` — 6 ролей

`TRADER, PATROL, CIVILIAN, PIRATE, ALLY, RANGER`. В TD-79a/b участвуют только
**мирные** (`TRADER`, `CIVILIAN`) — у них есть смысл «рейса». `PATROL` — можно
включить в B (патруль базируется на станции). `PIRATE/ALLY/RANGER` — вне TD-79.

## 3. Модель данных (целевая)

### 3.1. `InstanceLocation.InHangar` (TD-79a)

```kotlin
@JsonSubTypes.Type(value = InstanceLocation.InHangar::class, name = "InHangar")
...
data class InHangar constructor(
    @JsonProperty("stationId") val stationId: String,
    @JsonProperty("systemId") val systemId: String
) : InstanceLocation
```

**Инвариант:** если `location is InHangar`, то соответствующего `ShipInSpace`
в `SystemState` быть **не должно**. Проверяется в `SystemSession` при сборке
runtime-проекции (см. §5).

### 3.2. `NpcGoal.WaitInHangar` / `NpcGoal.Takeoff` (TD-79a)

```kotlin
data class WaitInHangar(
    @JsonProperty("stationId") val stationId: String,
    @JsonProperty("untilTick") val untilTick: Long
) : NpcGoal

data class Takeoff(
    @JsonProperty("stationId") val stationId: String,
    @JsonProperty("destinationObjectId") val destinationObjectId: String? = null
) : NpcGoal
```

`WaitInHangar` — NPC «припаркован» до `untilTick` (стоянка/погрузка).
`Takeoff` — переходное состояние одного апдейта: `SystemSpawner` видит его,
создаёт `ShipInSpace`, переводит `goal → TravelTo(destination)`.

### 3.3. `NpcGoal.Land` (TD-79b)

```kotlin
data class Land(
    @JsonProperty("stationId") val stationId: String,
    @JsonProperty("systemId") val systemId: String
) : NpcGoal
```

`Land` — переходное состояние: `SystemSession` видит его у NPC, чей корабль
достиг станции, удаляет `ShipInSpace`, переводит `location → InHangar`,
`goal → WaitInHangar`.

### 3.4. Задел TD-79c: межсистемные перелёты (НЕ реализовывать)

```kotlin
// InstanceLocation.InTransit — УЖЕ ЕСТЬ, задействуется в TD-79c.
data class InTransit(fromSystemId, toSystemId, arrivalTick)  // существует

// NpcGoal: добавить вариант для межсистемного рейса (заглушка)
data class JumpTo(
    @JsonProperty("fromSystemId") val fromSystemId: String,
    @JsonProperty("toSystemId") val toSystemId: String,
    @JsonProperty("jumpPointId") val jumpPointId: String? = null
) : NpcGoal
```

`JumpTo` **объявляется**, но поведение **не пишется** в TD-79a/b. Комментарий-
заглушка в `NpcBehavior`: `NpcRole.X -> NpcGoal.Idle  // TODO TD-79c`.

## 4. Этапы

### 4.0. TD-79a-лёгкий: луны как торговые точки ✅ DONE (2026-10-08)

**Решение пользователя:** луны — самостоятельные торговые точки.
Ресурсы/economy — следующая итерация, сейчас НЕ трогаем.

**Что сделано (без ангаров — маленький шаг до полноценного TD-79a):**

1. **Пул целей TRADER** = `systemMap.stations` + `systemMap.allMoons()`.
   Цель = `stationId` ИЛИ `moonId` (facilities НЕ используются — это отдельная модель).
2. **Пул целей CIVILIAN** = `systemMap.planets` + `systemMap.allMoons()`.
3. **`NpcNavigator.waypointToObject`** ищет объект также среди лун
   (позиция = `planet.positionOfMoonFloat(moon, tick)` — луна движется).
4. **`approached` упрощён до `dist < 50.0`** (без дельты 5.0) — работает
   и для статичных, и для движущихся целей.
5. **`NpcNavigator.waypointFor(WaitAt)`** (Вариант B):
   - статичная цель (станция, `isStaticTarget`) → `null` (стоим);
   - движущаяся цель (луна/планета) → текущая позиция цели (следуем).
6. **Тесты:** TRADER targets moon when no stations; TRADER docks at moving moon
   by dist only; TRADER picks from stations+moons pool; WaitAt follows moving moon;
   isStaticTarget station/planet; CIVILIAN single-planet extends WaitAt.

**Найденные факты о лунах:** `StarSystem.findMoon(id)` / `allMoons()` есть;
в контенте луны в `sol.json` (luna, phobos), `ironhold.json`, `tau_ceti.json`,
`alpha_centauri.json`. Орбиты: Luna `periodTicks=3240` (=36 ходов),
Phobos `1200`. **Луны движутся → слежение нужно.**

**Анти-дрожание (фикс A, применён):** при WaitAt-follow у движущейся цели
waypoint теперь квантуется на сетку 5 тиков (`NpcNavigator.FOLLOW_TICK_GRID`),
чтобы корабль не подруливал каждый тик. Обоснование: int-позиция луны меняется
~раз в 10 тиков, а пересчёт каждый тик давал микро-довороты. Статус: применено
превентивно по решению пользователя, ждёт визуальной оценки.

**Статус:** реализовано, визуально подтверждено (трейдеры летят к лунам,
слежение работает). Закоммичено в ветке `td-79a-moons`.

### 4.1. TD-79a — Ангары и вылет по таймеру

**Цель:** NPC появляется в игре **из ангара**, а не из пустоты.

**Что делаем:**

1. `InstanceLocation.InHangar(stationId, systemId)` + `@JsonSubTypes`.
2. `NpcGoal.WaitInHangar` / `NpcGoal.Takeoff` + `@JsonSubTypes`.
3. `SystemSpawner`: при спавне мирного NPC — **класть в ангар** ближайшей/случайной
   станции (`location = InHangar`, `goal = WaitInHangar(untilTick = tick + rng)`).
   `ShipInSpace` **не создаётся**.
4. `SystemSession`: перед врезкой `NpcBehavior` — обход NPC в `InHangar`; если
   `tick >= untilTick` → `goal = Takeoff`. Для NPC с `goal = Takeoff` → создать
   `ShipInSpace` (через `ShipFactory`/существующий путь спавна), `location → InSystem`,
   `goal → TravelTo(destination)`.
5. **Никакой экономики.** Вылет — по таймеру + seeded RNG (детерминизм, как TD-78).

**Не делаем:** грузы, прибыль, цены, расписания-графики.

**Критерий готовности:**
- [ ] NPC стартует в ангаре, `ShipInSpace` для него нет.
- [ ] По истечении таймера NPC вылетает, `ShipInSpace` появляется, летит к цели.
- [ ] Save/load: NPC в `InHangar` и в космосе восстанавливаются корректно.
- [ ] Round-trip тесты на новые `InstanceLocation`/`NpcGoal`.
- [ ] Детерминизм: одинаковый seed → одинаковая последовательность вылетов.

**Дополнительно (выявлено при диагностике TD-78 Шаг 7):**

- [ ] **Пересчитывать `initialDistance` при апдейте цели, если объект движется.**
  **Контекст:** `TravelTo.initialDistance` (TD-78) фиксируется один раз при выдаче
  цели и используется для правила «прибыл = приблизился > 5 units».
  - **Станции статичны** (без орбиты/вращения) → `initialDistance` не деградирует,
    проблема для них **неактуальна**.
  - **Планеты/луны движутся** (орбита, `positionAtFloat(tick)`) → истинная дистанция
    до цели колеблется немонотонно, и `approached = (initialDistance - dist) > 5.0`
    может **никогда не сработать** или сработать ложно.
  **Пока не фиксим** — закрывается в TD-79a, когда появятся маршруты
  «станция ↔ станция» (статические цели). Для планет — добавить пересчёт
  `initialDistance` в `NpcBehavior.update()`, когда цель движется.

### 4.2. TD-79b — Ангары, Takeoff ↔ Land ✅ DONE (2026-10-08)

**Статус:** реализовано и визуально подтверждено. Закоммичено (ветка `td-79b-hangars`):
`7e55959` (ангары + цикл), `c49a467` (phase-gated анимация),
`b568535` (FlightEngine phase 2: unified integration + arrival mode).

**Решения пользователя:**

- **Ангар = `FacilityType.SPACEPORT`**. Никаких параллельных enum'ов.
  Правило: станция — ангар по определению; планета/луна — если есть `SPACEPORT`.
- `HangarLocation(objectId, systemId)` — без типа объекта (резолвится через `StarSystem`).
- **Посадка — обязательство:** `Landing(untilTick = tick + HANGAR_LANDING_TICKS)`, где
  `HANGAR_LANDING_TICKS = 30` (было 90). Атака во время Landing → AIPilot уклоняется,
  но goal остаётся Landing. Убит → DEAD.
- **Корабль при Landing НЕ замирает** (КР2-стиль): автопилот продолжает вести его к
  объекту; alpha считается по дистанции — растворяется у поверхности.
- **Координаты Takeoff:** позиция объекта-ангара на текущий tick (fallback —
  сохранённые `takeoffCoordinates`).
- **UI:** список NPC в ангаре — в космопорте. `// TODO: TD-XX player-hangar
  interaction (buy/sell/upgrade)`.
- **Экономика:** `NpcEconomy.tick(instance, hangar, tick)` — заглушка (`// TODO: TD-XX economy`).

**Реализовано:**

1. `InstanceLocation.InHangar(hangar, takeoffCoordinates)` + `HangarLocation`.
   ⚠️ `InSystem(systemId, coordinates)` **сохранён** (координаты нужны для restore).
2. `NpcGoal.Landing(targetObjectId, untilTick)`, `WaitInHangar(untilTick)`, `Takeoff(targetObjectId)`.
3. `NpcBehavior`: `DockAt → Landing`; `Landing/WaitInHangar/Takeoff` — управляются SystemSession.
4. `SystemSession.processHangarTransitions()`:
   - Landing истёк → убрать `ShipInSpace`, `location → InHangar`, `goal → WaitInHangar`;
   - Landing + нет корабля → `InstanceState.DEAD`;
   - WaitInHangar истёк → `NpcEconomy.tick()` + `goal → Takeoff`;
   - Takeoff → создать `ShipInSpace` (`npcShipFactory`) на позиции объекта, → `InSystem`;
     если фабрика вернула null — retry (до 3), затем DEAD.
   - `finalizeNpcAnimations()` при выходе в PLANNING — форсированно доиграть анимации.
5. `SystemSpawner.populateHangars()` — NPC в ангарах объектов с SPACEPORT (только SHIP-блупринты).
   `populate()` больше не спавнит NPC в космосе.
6. Контент: SPACEPORT добавлены лунам (`sol`, `ironhold`, `alpha_centauri`, `tau_ceti`).
7. UI: `FacilityScreen(hangarShips = ...)` — перечисление NPC в ангаре.

**Поведенческие фиксы (в рамках TD-79b):**

- Пул целей = `hangarObjectIds()` (станции + объекты с SPACEPORT).
- Fix A: waypoint ставится только при смене goal ИЛИ отсутствии цели (анти-осцилляция).
- Fix A2: throttle 5 тиков в TravelTo (быстрее замечаем прибытие).
- Fix B: Takeoff ставит goal по роли (PATROL → Idle).
- Fix F1: убран широкий `isInCombat` из `NpcBehavior` (бой — только `SystemSession`).

**Анимация (alpha fade без shrink):**

- `ShipPhaseAlpha` — общая функция для игрока и NPC.
- `NpcState.phaseStartTick` — старт фазы Landing/Takeoff.
- Landing: `shipAlphaLandingFade(physDist, progress) = min(byDist, byProgress)` —
  гарантирует alpha = 0 к концу.
- Takeoff: быстрый fade-in за первую половину (`TAKEOFF_TICKS = 15`).
- Анимация только в `RESOLVING`; в паузе — `alpha = 1` для in-space, NPC в ангаре не рисуются.

**Физика полёта (FlightEngine, phase 1/2/2.1):**

- Phase 1: `maxTurnRatePerTick` PI/16 → PI/48.
- Phase 2: автопилот ускоряется ВДОЛЬ текущего `heading` (как `applyCommand`), а не
  пересобирает velocity из направления на цель → инерция, плавные развороты.
- Phase 2.1: arrival mode — `dist < 30 && угол < 20°` → торможение ×2.5 (остановка прямо).
- `applyCommand` (игрок) не тронут.

**Тесты:** HangarLocation/InHangar round-trip, hasHangar/hangarObjectIds,
Landing→InHangar, Landing+kill→DEAD, WaitInHangar→Takeoff, save/load, forced finalize,
no semi-transparent at PLANNING (slices-session); ShipPhaseAlpha (combat-model);
FlightEngine autopilot: inertia, heading convergence, stops straight (flight-engine).

**Задел (НЕ реализовано):** `JumpTo` в `NpcGoal`, `InTransit` — TD-79c.
**TODO (отдельно):** RMB-меню — отмена waypoint не очищает `targetCoordinates` игрока (UI).

**Критерий готовности (все ✅):**
- [x] Полный цикл наблюдается визуально: `WaitInHangar → Takeoff → TravelTo → Landing →
      InHangar → …`.
- [x] Нет утечки `ShipInSpace`: каждый `Landing` убирает корабль из `SystemState`.
- [x] Нет дубликата: NPC одновременно в `InHangar` и в `ships` — невозможно.
- [x] Save/load посреди рейса и посреди стоянки — корректно (тесты).
- [x] Анимация посадки/вылета не оставляет полупрозрачных кораблей в паузе.

### 4.3. TD-79c — Межсистемные перелёты (**отдельный ТД, 15–20 ч**)

**Только задел.** В TD-79a/b закладываем:

- `InstanceLocation.InTransit` — **уже существует**, менять не надо.
- `NpcGoal.JumpTo` — **объявить** вариант (в `@JsonSubTypes`), поведение — нет.
- Комментарии-`TODO TD-79c` в `NpcBehavior`: где должна быть логика прыжка.

**Почему отдельно:** межсистемный перелёт требует:
- синхронизации с `GalaxyEngine` / `FileGalaxySource` (какие системы связаны);
- тиканья NPC **вне** активной системы (фоновый процесс, а не `SystemSession`);
- корректного `arrivalTick` и «догоняющей» симуляции при возврате игрока.

Это самостоятельная задача уровня TD-78, **не делать в рамках TD-79a/b**.

## 5. Интерфейсы (черновики)

### 5.1. Спавнер: «в ангар» вместо «в космос»

```kotlin
// SystemSpawner — концепт
fun spawnNpcInHangar(
    registry: InstanceRegistry,
    stationId: String,
    systemId: String,
    role: NpcRole,
    tick: Long,
    rng: Random
): PersistentInstance {
    val instance = PersistentInstance(
        instanceId = generateId(),
        blueprintId = blueprintFor(role),
        location = InstanceLocation.InHangar(stationId, systemId),
        overrides = NpcOverrides.serialize(NpcState(
            role = role,
            goal = NpcGoal.WaitInHangar(
                stationId = stationId,
                untilTick = tick + rng.nextLong(60, 300)
            ),
            homeObjectId = stationId
        ))
    )
    registry.add(instance)
    return instance   // ShipInSpace НЕ создаётся
}
```

### 5.2. Session: вылет и посадка (проекция)

```kotlin
// SystemSession — концепт (врезка рядом с TD-78 NpcBehavior.update)

// Вылет: NPC в ангаре с истёкшим таймером → создать ShipInSpace
for (inst in registry.inHangarInSystem(map.id)) {
    val state = registry.getState(inst.instanceId) ?: continue
    val goal = state.goal
    if (goal is NpcGoal.WaitInHangar && state.goal.untilTick <= tick) {
        val ship = createShipInSpace(inst, fromStation = (inst.location as InHangar).stationId)
        state = state.copy(goal = NpcGoal.Takeoff(...))
        // ship добавляется в SystemState.ships; location → InSystem
    }
}

// Посадка: NPC достиг станции → убрать ShipInSpace, перевести в ангар
for (inst in registry.inSystem(map.id)) {
    val goal = registry.getState(inst.instanceId)?.goal
    if (goal is NpcGoal.Land) {
        // state.ships -= instanceId
        // location → InHangar(goal.stationId, goal.systemId)
        // goal → WaitInHangar(goal.stationId, tick + rng)
    }
}
```

### 5.3. Инвариант проекции (утверждение)

```
∀ instance ∈ registry.all():
    instance.location is InHangar  ⇒  instance.instanceId ∉ systemState.ships
    instance.location is InSystem  ⇒  instance.instanceId ∈ systemState.ships
```

Проверяется тестом-инвариантом после каждого хода (отладочный assert).

## 6. Совместимость с TD-78

| TD-78 | TD-79 |
|---|---|
| NPC всегда в космосе (`InSystem`) | NPC живёт в ангаре **или** в космосе |
| `NpcBehavior` работает только для `InSystem` | То же + ветка `InHangar` (таймер вылета) |
| `flushDirty()` после хода | **Не меняется** — состояние в `overrides` |
| `TravelTo.initialDistance` (монотонность) | **Переиспользуется** для `Land` (порог приближения) |
| Throttling 15 тиков + jitter | **Не меняется** |
| Бой: `AIPilot` перехватывает | **Не меняется** (в ангаре боя нет) |

**Важно:** TD-79 **не ломает** TD-78. `InSystem`-путь остаётся как есть; добавляется
параллельная ветка `InHangar`.

## 7. Риски

**1. Проекция рассинхронизируется.** `PersistentInstance.location` говорит
`InHangar`, а `ShipInSpace` всё ещё в `SystemState` (или наоборот). → Покрыть
инвариантом §5.3 + тестами после каждого перехода.

**2. «Догоняющая» симуляция.** Пока игрок в другой системе, NPC в ангаре должны
тикать по времени. В TD-79a/b это **не решается** (только активная система) —
явно записать ограничение, чтобы не выглядело как баг.

**3. Save/load посреди перехода.** NPC с `goal = Takeoff`/`Land` в момент
сохранения. Решение: переходные состояния **идемпотентны** — при загрузке
система их «доигрывает» (создаёт/удаляет `ShipInSpace` по инварианту).

**4. Раздувание `NpcGoal`.** 7 → 10 вариантов. Правило TD-78 §9.4: добавляем
вариант, только когда поведение его **реально читает**.

**5. Спавн в «дыре».** Станция без валидных координат / удалённая станция.
Решение: `InHangar` требует существующий `stationId`; при удалении станции NPC →
`Idle` в космосе (как в TD-78 edge case «station destroyed»).

## 8. Открытые вопросы (на ревью)

**Q1. Кто владеет таймером вылета — `NpcState.busyUntilTick` или
`NpcGoal.WaitInHangar.untilTick`?**
Сейчас в TD-78 `busyUntilTick` дублирует `WaitAt.untilTick`. Предложение: убрать
дублирование, оставить `untilTick` в goal, `busyUntilTick` не использовать.

**Q2. Сколько NPC держать в ангарах vs. в космосе?**
Предложение: спавнер выводит ~30% в космос сразу, 70% в ангары (RNG), чтобы мир
не был пуст на старте.

**Q3. Нужен ли `Land` отдельным goal, или `DockAt` + автоматика?**
`DockAt` (TD-78) — «намерение пристыковаться». `Land` — «убрать проекцию».
Предложение: `DockAt` → (по достижении) → `Land` → `InHangar`.

**Q4. Где рисуется NPC в ангаре?** Не решаем в TD-79a — это UI. Модель просто
предоставляет список `InHangar(stationId)`.

## 9. Оценка

| Этап | Объём | Риск |
|---|---|---|
| TD-79a (ангары + вылет) | 5-7 ч | низкий |
| TD-79b (цикл Takeoff↔Land) | 6-8 ч | средний |
| TD-79c (межсистемные, задел) | 1-2 ч | низкий |
| **TD-79c (полная реализация)** | **15-20 ч** | **высокий** |

**TD-79a + TD-79b — самостоятельно ценны:** трафик становится замкнутым и
наблюдаемым. TD-79c — отдельная задача.

## 10. Связь с TD-78

TD-78 (95%) дал поведение **в космосе**. TD-79 даёт NPC **место жительства**.
Вместе: NPC рождается на станции → летит → садится → ждёт → снова летит.

**TD-79 не начинать до визуальной проверки TD-78** (Шаг 7): нужно убедиться,
что базовый полёт/докинг работают, иначе TD-79 будет отлаживать поверх бага.
