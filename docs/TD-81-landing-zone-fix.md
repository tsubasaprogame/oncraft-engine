# TD-81: Landing Zone Bug — ИСПРАВЛЕНО

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `LANDING_ZONE_RADIUS` в `NpcAiMath`; `FleeConsideration` больше не триггерит Landing на любом ангаре.

## Проблема (подтверждена логами)

**Симптом:** Корабли NPC появляются и исчезают в случайных точках (цикл Takeoff ↔ Landing).

**Причина:** `FleeConsideration` триггерил `Landing` на **любом** ближайшем ангаре, а не на цели побега.

**Доказательство из логов:**
```
[t=571] LANDING TRIGGER (FLEE): raider_m role=PIRATE obj=earth_station dist=61
[t=583] LANDING TRIGGER (FLEE): raider_m role=PIRATE obj=earth_station dist=75
[t=586] LANDING TRIGGER (FLEE): raider_m role=PIRATE obj=earth_station dist=30
...
[t=841] LANDING TRIGGER (FLEE): raider_m role=PIRATE obj=earth_station dist=0
```

Корабль `raider_m` триггерил Landing **50+ раз** за 10 ходов, летя мимо `earth_station`, хотя цель была `callisto`.

---

## Фикс (реализован)

### 1. Расширен `NpcGoal.FleeFrom` в `world-model/.../NpcGoal.kt`

**Добавлены поля:**
```kotlin
data class FleeFrom(
    val shipId: String,                                      // ID угрозы (было)
    val targetObjectId: String? = null,                      // ID цели побега (НОВОЕ)
    val targetKind: FleeTargetKind = FleeTargetKind.HANGAR   // Тип цели (НОВОЕ)
) : NpcGoal()

enum class FleeTargetKind {
    HANGAR,  // Станция/планета (посадка)
    JUMP     // Jump point (межсистемный переход)
}
```

**Цель побега выбирается ОДИН РАЗ** при входе в FleeFrom и сохраняется в goal.

---

### 2. Исправлена логика `FleeConsideration.propose()` в `combat-model/.../FleeConsideration.kt`

**Новая логика:**

```kotlin
private fun proposeInternal(ctx: NpcContext): NpcGoal? {
    val threat = threatOf(ctx) ?: return null
    val ship = ctx.self.ship
    val currentGoal = ctx.self.state.goal

    // Если уже в FleeFrom с целью — проверяем прибытие к СВОЕЙ цели
    if (currentGoal is NpcGoal.FleeFrom && currentGoal.targetObjectId != null) {
        when (currentGoal.targetKind) {
            FleeTargetKind.JUMP -> return currentGoal  // SystemSession обработает
            FleeTargetKind.HANGAR -> {
                val distToTarget = distanceToObject(ship, currentGoal.targetObjectId, ctx)
                if (distToTarget != null && distToTarget < NpcAiMath.LANDING_ZONE_RADIUS) {
                    // Прибыли к СВОЕЙ цели — садимся
                    return NpcGoal.DockAt(currentGoal.targetObjectId, reason = DockReason.FLEE)
                }
                // Ещё не прибыли — продолжаем flee
                return currentGoal
            }
        }
    }

    // Новый flee — выбираем цель ОДИН РАЗ
    val jump = nearestJumpPoint(ctx)
    if (jump != null) {
        return NpcGoal.FleeFrom(
            shipId = threat,
            targetObjectId = jump.id,
            targetKind = FleeTargetKind.JUMP
        )
    }

    val nearestHangar = nearestHangarId(ctx)
    if (nearestHangar != null) {
        return NpcGoal.FleeFrom(
            shipId = threat,
            targetObjectId = nearestHangar,
            targetKind = FleeTargetKind.HANGAR
        )
    }

    // Fallback: flee без цели
    return NpcGoal.FleeFrom(shipId = threat, targetObjectId = null, targetKind = FleeTargetKind.HANGAR)
}
```

**Ключевое изменение:** Landing триггерится только когда `dist < 80` к **своей** цели (`currentGoal.targetObjectId`), а не к любому ангару рядом.

---

### 3. Добавлен `DockReason.FLEE` в `world-model/.../DockReason.kt`

```kotlin
enum class DockReason {
    REPAIR,
    REFUEL,
    TRADE,
    WAIT,
    FLEE  // TD-81: посадка при побеге
}
```

---

### 4. Обновлён `NpcNavigator.waypointFor()` в `combat-model/.../NpcNavigator.kt`

**Добавлена обработка FleeFrom с целью:**
```kotlin
is NpcGoal.FleeFrom -> {
    if (goal.targetObjectId != null) {
        waypointToObject(goal.targetObjectId, systemMap, tick)
    } else {
        // Fallback: старое поведение (противоположное от угрозы)
        waypointFlee(goal.shipId, currentPosition, systemState, systemMap, tick)
    }
}
```

---

## Проверка TAKEOFF (из логов)

**Все TAKEOFF: distToHangar = 118-119** (≥ 80):
```
[t=184] TAKEOFF: raider_m role=PIRATE obj=luna ... distToHangar=119
[t=251] TAKEOFF: pirate_r role=PIRATE obj=earth_station ... distToHangar=118
```

**Спавн вне зоны Landing!** ✅ `TAKEOFF_COOLDOWN` НЕ нужен.

---

## Тесты

✅ `:combat-model:test` — все тесты прошли (exit_code=0)  
✅ `:world-model:test` — все тесты прошли (exit_code=0)

---

## Что дальше

### Для тебя (визуальная проверка):

1. **Запусти игру:**
   - Через IDE: Run Configuration `:ui-desktop:run`
   - Добавь VM Option: `-Doncraft.debug.landingZone=true` (опционально, для логов)

2. **Сделай 10 ходов** (Next Turn × 10) в системе Sol

3. **Проверь:**
   - Корабли НЕ триггерят `LANDING TRIGGER (FLEE)` каждые 3-15 тиков
   - Корабли плавно летят → садятся → вылетают → летят
   - Нет «появление-исчезновение» в случайных точках

4. **Ожидаемое поведение:**
   - Корабль в flee выбирает цель (jump point или ангар) ОДИН РАЗ
   - Летит к ней
   - При `dist < 80` к **своей** цели → `LANDING TRIGGER (FLEE)` → `DockAt` → `Landing` → `InHangar`
   - Мимо пролетающие станции НЕ триггерят Landing

---

## Файлы изменены

1. ✅ `world-model/src/main/kotlin/org/oncraft/world/model/NpcGoal.kt` — расширен `FleeFrom`, добавлен `FleeTargetKind`
2. ✅ `world-model/src/main/kotlin/org/oncraft/world/model/DockReason.kt` — добавлен `FLEE`
3. ✅ `combat-model/src/main/kotlin/org/oncraft/combat/model/ai/FleeConsideration.kt` — новая логика `propose()`
4. ✅ `combat-model/src/main/kotlin/org/oncraft/combat/model/NpcNavigator.kt` — `waypointFor(FleeFrom)` с `targetObjectId`

---

## Дебаг-логирование (временное, оставлено)

Оставлено временное логирование для визуальной проверки:
- `SystemSession.kt` — `TAKEOFF`, `LANDED`
- `TradeConsideration.kt` — `LANDING TRIGGER`
- `FleeConsideration.kt` — `LANDING TRIGGER (FLEE)`

После визуальной проверки — удалить в отдельном коммите.

---

## Статус

✅ Диагностика завершена (логи проанализированы)  
✅ Баг подтверждён (FleeConsideration триггерил Landing на случайных ангарах)  
✅ Фикс реализован (Landing только на своей цели побега)  
✅ Тесты прошли (`:combat-model:test`, `:world-model:test`)  
⏳ Визуальная проверка (10 ходов, без циклов Takeoff ↔ Landing)  
⏳ Коммит после визуальной проверки

---

## После этого фикса

**TD-80 «Репутация»** — модель Reputation(actorId, targetFaction), ReputationEngine, использование в FleeConsideration/PursueConsideration.

**Правило:** Не настраивать систему без данных. Reputation — это данные для Utility AI.
