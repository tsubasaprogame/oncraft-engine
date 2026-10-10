# TD-81 Landing Zone Debug — Диагностика цикла Takeoff ↔ Landing

## Проблема
После введения `LANDING_ZONE_RADIUS = 80` корабли появляются и исчезают в случайных точках.
Подозрение: цикл Takeoff → Landing → WaitInHangar → Takeoff.

## Гипотезы

### Гипотеза 1: Takeoff спавнит внутри зоны Landing ✅ ГЛАВНАЯ
**Суть:** `takeoffSpawn()` создаёт корабль на расстоянии `TAKEOFF_SPAWN_RADIUS = 120` от объекта,
но округление `.toInt()` может давать реальное расстояние < 80.

**Как проверить:** В логах смотреть `distToHangar` в строке `TAKEOFF`. Должно быть ~120.
Если < 80 — гипотеза подтверждена.

### Гипотеза 2: Landing триггерит для ЛЮБОГО ангара, не для цели
**Суть:** Корабль летит к станции A, но проходит мимо станции B на расстоянии < 80 → 
случайно "садится" на B.

**Как проверить:** В `LANDING TRIGGER` смотреть `obj=`. Если он не совпадает с целью из
последнего `TravelTo` для этого корабля — гипотеза подтверждена.

### Гипотеза 3: Takeoff → Landing в одном тике
**Суть:** `processHangarTransitions()` вызывается ДО `NpcBehavior.update()` в `repeat(n)`,
поэтому корабль появляется и в той же итерации "садится".

**Как проверить:** Между `TAKEOFF` и `LANDING TRIGGER` для одного `instanceId` должно быть
хотя бы 5-10 тиков. Если 0-1 тик — гипотеза подтверждена.

### Гипотеза 4: LANDING_ZONE_RADIUS = 80 слишком велик
**Суть:** Если станции/планеты разнесены на 100-150 units, зона одной цели пересекается с зоной другой.

**Как проверить:** Измерить расстояния между объектами в `content/systems/sol.json`.

## Добавлено логирование

### Включение debug-режима

**Вариант 1: Gradle**
```powershell
.\gradlew :ui-desktop:run -Doncraft.debug.landingZone=true
```

**Вариант 2: IDE (VM options)**
```
-Doncraft.debug.landingZone=true
```

### Формат логов

```
[t=1234] TAKEOFF: abc12345 role=TRADER obj=station_1 spawn=(120,340) hangar=(100,300) distToHangar=141
[t=1240] LANDING TRIGGER: abc12345 role=TRADER goal=TravelTo obj=station_1 dist=75 pos=(110.5, 315.3)
[t=1260] LANDED: abc12345 role=TRADER obj=station_1 pos=(105, 308)
```

**Поля:**
- `t=` — игровой тик
- `abc12345` — первые 8 символов `instanceId`
- `role=` — роль NPC (TRADER, PIRATE, CIVILIAN, PATROL)
- `obj=` — ID объекта-цели (station/planet/moon)
- `spawn=` — координаты появления корабля
- `hangar=` — координаты объекта-ангара
- `distToHangar=` — расстояние от спавна до ангара
- `dist=` — расстояние от корабля до цели в момент триггера Landing
- `pos=` — текущие координаты корабля

## Инструкция по диагностике

### Шаг 1: Запуск с логированием
1. Запусти игру с флагом `-Doncraft.debug.landingZone=true`
2. Загрузи сохранение или начни новую игру в системе с NPC (Sol)
3. Сделай **5 ходов** (нажми "Next Turn" 5 раз)
4. Скопируй **ВСЕ** строки с `[t=...]` из консоли

### Шаг 2: Анализ логов
Ищем паттерны:

**✅ Норма (корабль живёт долго):**
```
[t=1000] TAKEOFF: abc12345 role=TRADER obj=station_1 spawn=(...) distToHangar=120
[t=1050] LANDING TRIGGER: abc12345 role=TRADER goal=TravelTo obj=station_1 dist=75
[t=1080] LANDED: abc12345 role=TRADER obj=station_1
[t=1350] TAKEOFF: abc12345 role=TRADER obj=planet_2 spawn=(...) distToHangar=122
```
→ Между Takeoff и Landing прошло 80 тиков. Норма.

**❌ Баг 1: Спавн внутри зоны**
```
[t=1000] TAKEOFF: abc12345 role=TRADER obj=station_1 spawn=(...) distToHangar=65
[t=1001] LANDING TRIGGER: abc12345 role=TRADER goal=TravelTo obj=station_1 dist=64
```
→ `distToHangar < 80` — корабль спавнится внутри зоны посадки!

**❌ Баг 2: Landing на чужой объект**
```
[t=1000] TAKEOFF: abc12345 role=TRADER obj=station_1 spawn=(...)
[t=1050] LANDING TRIGGER: abc12345 role=TRADER goal=TravelTo obj=station_2 dist=70
```
→ Цель `station_2`, но спавн был у `station_1`. Корабль случайно "сел" мимо.

**❌ Баг 3: Мгновенная посадка**
```
[t=1000] TAKEOFF: abc12345 role=TRADER obj=station_1 spawn=(...) distToHangar=120
[t=1001] LANDING TRIGGER: abc12345 role=TRADER goal=TravelTo obj=station_1 dist=75
```
→ Между Takeoff и Landing меньше 5 тиков. Корабль не успел вылететь.

**❌ Баг 4: Цикл (один и тот же корабль)**
```
[t=1000] TAKEOFF: abc12345 ...
[t=1001] LANDING TRIGGER: abc12345 ...
[t=1030] LANDED: abc12345 ...
[t=1220] TAKEOFF: abc12345 ...
[t=1221] LANDING TRIGGER: abc12345 ...
[t=1250] LANDED: abc12345 ...
[t=1440] TAKEOFF: abc12345 ...
[t=1441] LANDING TRIGGER: abc12345 ...
```
→ Три цикла подряд для одного корабля. Определённо баг.

### Шаг 3: Скинь логи
Скопируй 30-50 строк с `[t=...]` и скинь мне в чат.

## Планируемые фиксы (после диагностики)

### Фикс A: Cooldown после Takeoff
```kotlin
// В NpcState добавить поле:
val justTookOffUntilTick: Long = 0L

// В processHangarTransitions, ветка Takeoff:
registry.updateState(inst.instanceId, st.copy(
    goal = NpcGoal.TravelTo(...),
    justTookOffUntilTick = tick + 30  // TAKEOFF_COOLDOWN
))

// В TradeConsideration/FleeConsideration:
if (ctx.tick < ctx.self.state.justTookOffUntilTick) {
    // Не триггерить Landing
    return goal
}
```

### Фикс B: Takeoff спавнит ВНЕ зоны (гарантированно)
```kotlin
// В NpcAiMath.takeoffSpawn():
// Вместо округления `.toInt()` использовать ceil/floor:
val x = hangarPos.x + (TAKEOFF_SPAWN_RADIUS * cos(angle)).roundToInt()
val y = hangarPos.y + (TAKEOFF_SPAWN_RADIUS * sin(angle)).roundToInt()

// Или увеличить радиус:
const val TAKEOFF_SPAWN_RADIUS: Double = LANDING_ZONE_RADIUS * 2.0  // было 1.5
```

### Фикс C: Landing только для текущей цели
```kotlin
// В TradeConsideration/FleeConsideration:
// ПРОВЕРИТЬ: dist считается для goal.objectId, а не для "любого ангара рядом"
val dist = distanceToObject(ship, goal.objectId, ctx)
if (dist < LANDING_ZONE_RADIUS) { /* триггер */ }
```

### Фикс D: Уменьшить LANDING_ZONE_RADIUS
```kotlin
// В NpcAiMath.kt:
const val LANDING_ZONE_RADIUS: Double = 60.0  // было 80.0
```

### Фикс E: Порядок в SystemSession.tick()
Убедиться, что `processHangarTransitions()` выполняется ПОСЛЕ `NpcBehavior.update()`,
или NPC-блок пропускает корабли, только что перешедшие из InHangar в InSystem.

## Текущее состояние

- ✅ Добавлено логирование в 3 файла:
  - `SystemSession.kt` — TAKEOFF, LANDED
  - `TradeConsideration.kt` — LANDING TRIGGER
  - `FleeConsideration.kt` — LANDING TRIGGER (flee)
- ⏳ Ожидаем логи от пользователя (5 ходов с `-Doncraft.debug.landingZone=true`)
- ⏳ Тесты в фоне: `/combat-model:test`, `/slices-session:test`

## Файлы с изменениями

1. `slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt`
2. `combat-model/src/main/kotlin/org/oncraft/combat/model/ai/TradeConsideration.kt`
3. `combat-model/src/main/kotlin/org/oncraft/combat/model/ai/FleeConsideration.kt`

**НЕ коммитить до получения логов и применения фикса!**
