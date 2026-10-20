# TD-88: TickScheduler

> **Статус (ревизия 2026-10-18):** НЕ НАЧАТ — `TickScheduler` — 0 вхождений; периодические задачи размазаны по `CombatEngine.tick`.
>
> **⚠️ Пересмотрено 2026-10-21 — гейт снят.** Ранее стояла пометка «не делать до TD-20.2/20.3 — не будет
> потребителей». Потребитель появился: Warm/Cold тик [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) Фаза 0.
> Правило одно: **шедулер делается ровно с одним живым потребителем.**
> - Если первым доходит бой ([`ROADMAP.md`](ROADMAP.md) §3.0 п.5) — потребители те, что есть в таблице ниже.
> - Если первым доходит мир — потребитель только мир: `TickScheduler` тикает `LodManager`,
>   а `CombatEngine` на шедулер **не** переводится (боевой цикл — фазовая машина, TD-156).
> - Шедулер без потребителя не пишется (иначе получится второй `CombatState.tickRemaining`).
>
> **Связанный баг (исправлен, TD-161):** `CombatEngine.tick()` применял `repairRate` на КАЖДОМ
> тике, то есть 90× за боевой ход. Теперь — раз в `regenIntervalTicks` (`SystemSession.kt:276`).
> Именно этот баг TD-88 и должен был предотвратить — то есть его потребитель уже был,
> а шедулера не было.

**Приоритет:** P1
**Оценка:** 3–4 ч
**Блокирует:** чистота боевого цикла; задел под TD-87, TD-92, TD-23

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

### ScheduledTask — иммутабельный

```kotlin
data class ScheduledTask(
    val id: String,
    val intervalTicks: Int,
    val lastRunTick: Int = -1,
    val enabled: Boolean = true
) {
    fun shouldRun(tick: Int): Boolean =
        enabled && lastRunTick < 0 || (tick - lastRunTick) >= intervalTicks

    fun update(tick: Int): ScheduledTask =
        copy(lastRunTick = tick)
}
```

Ключевое: `lastRunTick` обновляется через `copy()`, мутаций нет.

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

    fun register(task: ScheduledTask) { tasks.add(task) }
    fun unregister(taskId: String) { tasks.removeAll { it.id == taskId } }

    /**
     * Прогон всех задач на текущем тике.
     * Возвращает список taskId, которым нужно вызвать callback.
     */
    fun tick(currentTick: Int): List<String> {
        return tasks
            .sortedBy { it.id }          // детерминизм
            .filter { it.shouldRun(currentTick) }
            .also { running ->
                for (t in running) {
                    // lastRunTick обновляется в copy()
                }
            }
            .map { it.id }
    }

    /** Обновить lastRunTick у задач, которые запустились. */
    fun markRun(tick: Int, taskIds: Set<String>) {
        for (t in tasks) {
            if (taskIds.contains(t.id)) {
                // immutable update — replace in list
            }
        }
    }
}
```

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

| Задача | Интервал | Хелпер |
|---|---|---|
| Shield regen | realSeconds(1) | `TickIntervals.realSeconds(1, tps)` |
| Overdrive decay | combatTurns(1) | `TickIntervals.combatTurns(1)` |
| Repair droid | combatTurns(1) | `TickIntervals.combatTurns(1)` |

## Не относится к scheduler

Cooldown оружия — **не scheduler**. Проверка происходит в `resolveFire`.

## Порядок итерации

```kotlin
tasks.sortedBy { it.id }  // детерминированный порядок
```

## Файлы

- `:tick-model/src/.../TickScheduler.kt`
- `:tick-model/src/.../ScheduledTask.kt`
- `:tick-model/src/.../TickAccumulator.kt`
- `:tick-model/src/.../TickIntervals.kt`
- `:tick-model/src/.../PausePolicy.kt`
- `docs/TD-88-tick-scheduler.md`
