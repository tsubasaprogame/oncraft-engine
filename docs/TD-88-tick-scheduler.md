# TD-88: TickScheduler

> **Статус (ревизия 2026-10-24):** ✅ **ЗАКРЫТ.** `ScheduledTask` + `TickScheduler` + `CombatTickTask` + `RepairDroidTask` реализованы в `:tick-model` + `:combat-engine`.
> Два потребителя: `CombatTickTask` (priority=10) + `RepairDroidTask` (priority=20).
> Stage B активен: scheduler сам вызывает `task.onTick()`.
> 93 теста, все зелёные.
>
> **Статус (ревизия 2026-10-21 — гейт снят).** Ранее стояла пометка «не делать до TD-20.2/20.3 — не будет
> потребителей». Потребитель появился: Warm/Cold тик [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) Фаза 0.
> Правило одно: **шедулер делается ровно с одним живым потребителем.**
> - Потребитель №1 — `CombatEngine` (repair droid регенерация).
> - Потребитель №2 — эффекты (Шаг 4 INVENTORY-ROADMAP, TD-108a/b/c).
> - Шедулер без потребителя не пишется (иначе получится второй `CombatState.tickRemaining`).
>
> **Связанный баг (исправлен, TD-161):** `CombatEngine.tick()` применял `repairRate` на КАЖДОМ
> тике, то есть 90× за боевой ход. Теперь — раз в `regenIntervalTicks` (`SystemSession.kt:276`).
> Именно этот баг TD-88 и должен был предотвратить — то есть его потребитель уже был,
> а шедулера не было.

**Приоритет:** P1
**Оценка:** 3–4 ч
**Блокирует:** чистота боевого цикла; задел под TD-87, TD-92, TD-23

## Связь с фазовой машиной (решение 2026-10-24)

> **Решено в TD-88-OPEN-DECISIONS §3.5:** CombatEngine становится ScheduledTask
> с `isActive = (phase == RESOLVING)`. Это **единственное исключение из YAGNI** —
> `isActive` добавляется сразу, потому что без него невозможно интегрировать бой.

Шедулер — глобальный, на одном покете. CombatEngine реализует контракт ScheduledTask:

```
CombatEngine:
  id          = "combat"
  intervalTicks = 1 (каждый тик)
  isActive    = (phase == RESOLVING)
  lastRunTick = обновляется при каждом вызове onTick()
```

В фазе PLANNING шедулер вызывает `CombatEngine.shouldRun()` → `isActive = false` → задача пропускается.
В фазе RESOLVING `isActive = true` → задача тикает.

Это означает:
- `ScheduledTask` содержит поле `isActive: Boolean` (добавлено 2026-10-24).
- `shouldRun()` проверяет И `enabled`, И `isActive`, И `intervalTicks`.
- `priority` — отложен до появления второго потребителя (эффекты).
- `WorldSnapshot` — отложен до шага 4 INVENTORY-ROADMAP.

## Решение A vs B: как Scheduler вызывает задачи

> **Решено: Stage B (active).** Scheduler сам вызывает `task.onTick()`.
> Переход выполнен 2026-10-24 при добавлении второго потребителя (RepairDroidTask).

### Stage B — onTick внутри Scheduler (текущее)

ScheduledTask — interface с методом `onTick(tick, state)`.
Scheduler вызывает его сам через `processTick()`:

```kotlin
state = scheduler.processTick(currentTick, state)
// Scheduler внутри:
//   1. sortedBy { it.priority }.thenBy { it.id }
//   2. filter { it.shouldRun(...) }
//   3. forEach { task.onTick(tick, state) }
//   4. lastRunTicks[task.id] = tick
```

**Плюсы:** 0 `when` веток в SystemSession. Каждый потребитель самодостаточен.
**Минусы:** Scheduler управляет state (Any), tasks не знают тип state.

### Потребители

| Задача | Priority | Интервал | isActive | onTick |
|---|---|---|---|---|
| CombatEngine | 10 | 1 | phase == RESOLVING | flight engine + retarget |
| RepairDroidTask | 20 | 2 | true | hull regen by repairRate |

Порядок: combat (10) → repair_droid (20). Combat двигает корабли, repair чинит ПОСЛЕ.

## Суть

Периодические задачи размазаны по `CombatEngine.tick`. Нужен централизованный scheduler на тиках.

## Решение

### Пакет и классы

```
:tick-model
  - TickScheduler
  - ScheduledTask (иммутабельный)
  - TickAccumulator
  - TickIntervals (хелпер)
  - PausePolicy
```

### ScheduledTask — interface

```kotlin
interface ScheduledTask {
    val id: String
    val priority: Int          // lower = earlier (added 2026-10-24)
    val intervalTicks: Int
    val enabled: Boolean
    val isActive: Boolean      // phase-aware (CombatEngine: RESOLVING)
    
    fun shouldRun(tick: Int, lastRunTick: Int): Boolean
    fun onTick(tick: Int, state: Any): Any  // default = no-op
}
```

Ключевое: `onTick()` — Scheduler вызывает сам, нет `when` веток в SystemSession.
`priority` — добавлен для второго потребителя (RepairDroidTask).
`lastRunTick` хранится в Scheduler'е, не в задаче.

### TickAccumulator.step() — чистая функция

```kotlin
fun interface TickAccumulator {
    /** Возвращает количество накопленных тиков (обычно 0 или 1). */
    fun step(tick: Int): Int
}
```

Чистая функция — никаких мутаций, только входной tick → выходной Int.

### TickScheduler

```kotlin
class TickScheduler {
    private val tasks: MutableList<ScheduledTask> = mutableListOf()
    private val lastRunTicks: MutableMap<String, Int> = mutableMapOf()

    fun register(task: ScheduledTask) { tasks.add(task) }
    fun unregister(taskId: String) { tasks.removeAll { it.id == taskId } }

    /**
     * Atomic tick + execute + update lastRunTick.
     * Tasks sorted by priority (ascending), then by id (alphabetical).
     */
    fun processTick(tick: Int, state: Any): Any {
        val running = tasks
            .sortedWith(compareBy<ScheduledTask> { it.priority }.thenBy { it.id })
            .filter { it.shouldRun(tick, lastRunTicks[it.id] ?: -1) }
        
        var result = state
        for (task in running) {
            result = task.onTick(tick, result)  // Scheduler сам вызывает
            lastRunTicks[task.id] = tick
        }
        return result
    }

    fun taskCount(): Int = tasks.size
    fun lastRunTick(taskId: String): Int = lastRunTicks[taskId] ?: -1
}
```

`lastRunTicks` — состояние scheduler'а, не задачи.
`processTick` — атомарный: execute + markRun в одном вызове.

### PausePolicy

```kotlin
enum class PausePolicy {
    RUNNING,   // scheduler активен
    PAUSED     // scheduler спит
}
```

Игровой цикл: `scheduler.tick()` вызывается **только** при `PausePolicy.RUNNING`. В паузе scheduler не тикает.

### TickIntervals — хелпер

```kotlin
object TickIntervals {
    fun realSeconds(seconds: Int, ticksPerSecond: Int): Int = seconds * ticksPerSecond
    fun combatTurns(turns: Int): Int = turns * 2  // 1 combat turn = 2 ticks
}
```

Интервалы — в тиках, не в секундах.

### Save / Restore

Через `SaveRegistry`:

```kotlin
// Save
sectionId = "scheduler"
data = scheduler.export()  // Map<String, Int> — id → lastRunTick

// Restore
sectionId = "scheduler"
data.forEach { (id, lastRun) ->
    scheduler.restore(id, lastRun)
}
```

Orphaned task в save → **warn, не crash**.

## Потребители

| Задача | Priority | Интервал | isActive | Файл |
|---|---|---|---|---|
| CombatEngine | 10 | 1 | phase == RESOLVING | `CombatTickTask.kt` |
| RepairDroidTask | 20 | 2 | true | `RepairDroidTask.kt` |

Порядок: combat (10) → repair_droid (20). Combat двигает корабли, repair чинит ПОСЛЕ.

## Не относится к scheduler

Cooldown оружия — **не scheduler**. Проверка происходит в `resolveFire`.

## Порядок итерации

```kotlin
tasks.sortedBy { it.id }  // детерминированный порядок
```

## Файлы

- `:tick-model/src/.../ScheduledTask.kt` (interface)
- `:tick-model/src/.../DefaultScheduledTask.kt` (data class impl)
- `:tick-model/src/.../TickScheduler.kt`
- `:tick-model/src/.../TickAccumulator.kt`
- `:tick-model/src/.../TickIntervals.kt`
- `:tick-model/src/.../PausePolicy.kt`
- `:combat-engine/src/.../CombatTickTask.kt`
- `:combat-engine/src/.../RepairDroidTask.kt`
- `docs/TD-88-tick-scheduler.md`

## Вызов CombatEngine.tick() (решение 2026-10-24)

> **Статус:** ✅ **ЗАКРЫТО.** Scheduler подключён к SystemSession.
> `CombatEngine.tick()` заменён на `scheduler.processTick()` (`SystemSession.kt:343`).
> `CombatTickTask.onTick()` используется напрямую.

`CombatEngine.tick()` вызывается из одного места:
- `SystemSession.kt:343` — внутри `scheduler.processTick()` при `worldPhase == RESOLVING`.

Это **Stage B**: scheduler сам вызывает `task.onTick()` через `processTick()`.
Никаких прямых вызовов `combatEngine.tick()` в SystemSession нет.

**Закрыто:** 2026-10-24 при добавлении второго потребителя (RepairDroidTask).
