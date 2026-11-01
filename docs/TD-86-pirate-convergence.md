# TD-86 permanent: Reserve Target

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `reservedBy` + `reservationExpiresTick` в `NpcState.kt:47-60`, acquire/release в `NpcBehavior.kt:89-113`, `ReservationTest` зелёный.

**Приоритет:** P0 (сразу после TD-82)
**Оценка:** 4–6 ч
**Темповое решение:** пираты отключены из spawn (`SystemSpawner` фильтр)

## Суть

NPC сходятся к одной цели. Нужна резервация — один NPC = один reserved target.

## Решение

### Поля в PersistentInstance

```kotlin
data class PersistentInstance(
    // ... существующее ...
    val reservedTargetId: String? = null,
    val reservationExpiresTick: Int = 0
)
```

### Acquire при выборе цели

В `PursueConsideration` при выборе цели:

1. Проверить, не занята ли цель другим NPC.
2. Если свободна — зарезервировать:
   ```kotlin
   instance = instance.copy(
       reservedTargetId = targetId,
       reservationExpiresTick = currentTick + reservationTimeout
   )
   ```
3. Если занята — пропустить цель, рассмотреть следующую.

### Release при завершении

Резервация снимается при:
- **catch** — цель уничтожена/поймана
- **escape** — NPC убежал
- **timeout** — `currentTick >= reservationExpiresTick`

### Dedup через goal executor

Dedup — **через goal executor**, НЕ side-effect в consideration.
Side-effect в consideration сломает utility AI (consideration должна быть чистой функцией).

```kotlin
// goal executor
fun execute(persistentInstance: PersistentInstance): PersistentInstance {
    return persistentInstance.reservedTargetId?.let { targetId ->
        if (isExpired(currentTick, persistentInstance.reservationExpiresTick)) {
            persistentInstance.copy(reservedTargetId = null)  // release
        } else {
            persistentInstance  // keep
        }
    } ?: persistentInstance
}
```

### Возврат пиратов в spawn

После закрытия TD-86 (когда reserve target будет работать стабильно):
- Вернуть пиратов в spawn
- Убрать временный фильтр из `SystemSpawner`

## Файлы

- Обновить `:session/src/.../PersistentInstance.kt`
- Обновить `:session/src/.../PursueConsideration.kt`
- Обновить `:session/src/.../GoalExecutor.kt`
- `docs/TD-86-pirate-convergence.md`
