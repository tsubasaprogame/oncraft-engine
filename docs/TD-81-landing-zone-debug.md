# TD-81: Landing Zone Debug — Инструкции по диагностике

## Проблема

**Симптом:** Корабли NPC появляются и исчезают в случайных точках (цикл Takeoff ↔ Landing).

**До этого:** Корабли прилипали к станциям/планетам на орбите, не садились (догоняли движущуюся цель).

**Сделано:** Введён `LANDING_ZONE_RADIUS = 80` — корабль должен «раствориться» в зоне, не долетая до точных координат.

**После этого:** Корабли появляются и исчезают в случайных точках.

---

## Гипотезы причины цикла

### Гипотеза 1 (главная): Takeoff спавнит внутри зоны Landing

**Механизм:**
- `Takeoff` создаёт `ShipInSpace` у объекта ангара через `NpcAiMath.takeoffSpawn()`
- Если спавн происходит внутри `LANDING_ZONE_RADIUS` (или на её границе из-за округления `.toInt()`), то на следующем тике:
  - `TradeConsideration.score(TravelTo)` → `dist < 80` → триггерит `Landing`
  - → `WaitInHangar` → `Takeoff` → снова спавн → снова `Landing`
  - Бесконечный цикл

**Текущие константы:**
```kotlin
LANDING_ZONE_RADIUS = 80.0
TAKEOFF_SPAWN_RADIUS = 120.0  // = 80 × 1.5
```

**Проблема округления:**
```kotlin
fun takeoffSpawn(...): Coordinates {
    val angle = rng.nextDouble(0.0, 2 * Math.PI)
    val x = hangarPos.x + (TAKEOFF_SPAWN_RADIUS * cos(angle)).toInt()  // ← .toInt()!
    val y = hangarPos.y + (TAKEOFF_SPAWN_RADIUS * sin(angle)).toInt()
    return Coordinates(x, y)
}
```

Реальное расстояние может быть < 80 из-за потери точности при округлении.

---

### Гипотеза 2: Landing триггерит для ЛЮБОГО ангара, не для цели

Если в `TradeConsideration`/`FleeConsideration` условие `dist < LANDING_ZONE_RADIUS` считается для любого объекта с `SPACEPORT`, а не только для `goal.objectId`:
- Корабль, летящий мимо станции на расстоянии 70 units → случайно «садится»
- Потом `Takeoff` → снова мимо → снова `Landing`
- Визуально: появление-исчезновение в случайных точках

**Проверка:** В коде `TradeConsideration.propose()` и `FleeConsideration.propose()` дистанция считается до `goal.objectId` или до «любого ангара рядом»?

---

### Гипотеза 3: LANDING_ZONE_RADIUS = 80 слишком велик

Если радиус 80, а станции/планеты на орбите разнесены на 120-150 units — зона одной цели пересекается с зоной другой. Корабль «садится» на одну, вылетает — попадает в зону другой.

---

### Гипотеза 4: Takeoff → Landing триггерится в тот же тик

**Порядок в `SystemSession.tick()`:**
1. `processHangarTransitions()`: `WaitInHangar` истёк → `Takeoff` → создаётся `ShipInSpace`
2. Следующая итерация того же тика (`repeat(n)`): NPC-блок → `NpcBrain.decide()` → `TradeConsideration.score()` → `dist < 80` → `Landing`

Если так — корабль никогда не успевает вылететь, появляется и сразу «садится».

---

## Что сделано

### 1. Добавлено debug-логирование

**Включается через VM option:**
```
-Doncraft.debug.landingZone=true
```

**Логи добавлены в:**
- `SystemSession.kt` — `TAKEOFF` и `LANDED`
- `TradeConsideration.kt` — `LANDING TRIGGER`
- `FleeConsideration.kt` — `LANDING TRIGGER (FLEE)`

---

### 2. Исправлены тесты под новые константы

**NpcAiMathTest.kt:**
- ✅ Обновлены проверки с 150 на 80

**TradeAndFleeConsiderationTest.kt:**
- ✅ `Flee switches to DockAt when autopilot arrived close to hangar` — dist 70 вместо 100
- ✅ `Trade triggers DockAt inside landing zone not at exact position` — dist 70 вместо 120
- ✅ `Flee chooses station as target` — dist 70 вместо 100

**Статус тестов:** требует локальной проверки перед коммитом.

---

## Следующие шаги (для тебя)

### Шаг 1: Запустить игру с дебаг-логированием

**Через IDE (рекомендовано):**
1. Открой Run Configuration для `:ui-desktop:run`
2. Добавь в VM Options:
   ```
   -Doncraft.debug.landingZone=true
   ```
3. Запусти

**Через командную строку:**
```powershell
$env:JAVA_TOOL_OPTIONS="-Doncraft.debug.landingZone=true"
.\gradlew :ui-desktop:run
```

### Шаг 2: Сделать 5 ходов

1. Загрузи сохранение или начни новую игру в системе **Sol**
2. Нажми **Next Turn** × 5
3. Скопируй **ВСЕ строки** с `[t=...]` из консоли (примерно 30-50 строк)

### Шаг 3: Скинуть мне логи

**Пример ожидаемых логов:**
```
[t=100] TAKEOFF: abc12345 role=TRADER obj=earth pos=Coordinates(x=1050, y=950) distToHangar=118
[t=102] LANDING TRIGGER: abc12345 role=TRADER goal=TravelTo obj=earth dist=75 pos=(1030.5, 960.2)
[t=132] LANDED: abc12345 role=TRADER obj=earth pos=Coordinates(x=1025, y=955)
```

---

## Что я буду искать в логах

### A. Подтверждение Гипотезы 1 (спавн внутри зоны)

**Паттерн:**
```
[t=N] TAKEOFF: <id> ... distToHangar=X
[t=N+1 или N+2] LANDING TRIGGER: <id> ... dist=Y (< 80)
```

**Вопросы:**
- `distToHangar` при `TAKEOFF` должно быть ~120. Если меньше 80 → баг!
- Сколько тиков между `TAKEOFF` и `LANDING TRIGGER`? Если < 5 → баг!

### B. Подтверждение Гипотезы 2 (посадка не на свою цель)

**Паттерн:**
```
[t=N] LANDING TRIGGER: <id> ... obj=earth dist=70
[t=N+30] LANDED: <id> ... obj=mars  // ← другой объект!
```

### C. Подтверждение Гипотезы 4 (цикл в одном ходе)

**Паттерн:**
```
[t=N] TAKEOFF: <id> ...
[t=N] LANDING TRIGGER: <id> ...  // ← тот же тик!
```

### D. Циклы одного корабля

**Паттерн:**
```
[t=100] TAKEOFF: abc12345 ...
[t=102] LANDING TRIGGER: abc12345 ...
[t=132] LANDED: abc12345 ...
[t=312] TAKEOFF: abc12345 ...
[t=314] LANDING TRIGGER: abc12345 ...  // ← снова цикл через 2 тика!
```

---

## Возможные фиксы (после получения логов)

### Фикс A: Cooldown после Takeoff

Запретить Landing в течение 30 тиков после Takeoff.

### Фикс B: Takeoff спавнит ВНЕ зоны (гарантированно)

Увеличить `TAKEOFF_SPAWN_RADIUS` или использовать `ceil()` вместо `.toInt()`.

### Фикс C: Landing триггерит только для текущей цели

(Уже так сделано — проверим в логах)

### Фикс D: Уменьшить LANDING_ZONE_RADIUS

```kotlin
const val LANDING_ZONE_RADIUS: Double = 50.0  // вместо 80
```

---

## Статус

✅ Логирование добавлено  
✅ Тесты обновлены  
⏳ Локальный прогон `:combat-model:test` перед коммитом
⏳ Жду логи от тебя с 5 ходов  
⏳ После анализа логов — целевой фикс  
⏳ Визуальная проверка (10 ходов без циклов)  
⏳ Коммит

---

## Примечания

- Не коммичу сейчас, потому что нужны логи для подтверждения гипотезы
- Фикс должен быть точечным (не угадывать)
- Правило: «Сначала лог, потом фикс»
