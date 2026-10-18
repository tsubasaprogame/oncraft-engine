# TD-85 — NPC spawn positions: «рядом с планетами, но не на них»

> **Статус (ревизия 2026-10-18):** НЕ НАЧАТ — `takeoffPosition`/`spawnOffset` — 0 вхождений; баг остаётся (в документе «Documented (not fixed)»).

**Статус:** 📋 Documented (not fixed)
**Приоритет:** средний (визуал, не блокер)
**Оценка:** 2-3ч

## Проблема

NPC спавнятся «рядом с планетами, но не с планет/баз». Это баг эпохи пиратов — все роли (пираты, торговцы, стража) спавнятся с небольшим смещением относительно поверхности планеты/станции.

## Гипотеза

`Takeoff` использует `map.positionOf(objectId, tick)` — но `tick` не совпадает с моментом, когда планета реально находится в этой точке. Планеты движутся по орбите, координаты устаревают.

```
1. NPC получает задание: «посадиться на planet_alpha»
2. Вычисляется позиция: map.positionOf("planet_alpha", currentTick)
3. currentTick = 100
4. Но планета двигается — positionOf("planet_alpha", 100) != positionOf("planet_alpha", now)
5. NPC спавнится в устаревшей позиции — визуально «рядом», но не на поверхности
```

## Точки для проверки

### 1. SystemSpawner.populateHangars

**Файл:** `slices-session/src/main/kotlin/org/oncraft/app/system/SystemSpawner.kt`

Сохраняет ли `PersistentInstance` координаты при посадке?
```kotlin
// Line ~55-68: populate()
// При restoreInstance — какие координаты записываются?
```

**Проверить:**
- Какие координаты сохраняются в `PersistentInstance.location` при посадке
- Обновляются ли координаты при каждом tick или только при посадке

### 2. SystemSession.processHangarTransitions

**Файл:** `slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt`

Какой `tick` передаётся в `positionOf` при Takeoff?
```kotlin
// Line ~?: processHangarTransitions()
// Вызов: map.positionOf(objectId, tick) — какой tick?
```

**Проверить:**
- Какой tick используется: `state.tick`, `time.tick`, или что-то другое
- Есть ли рассинхрон между tick вычисления позиции и tick спавна

### 3. NpcAiMath.takeoffSpawn()

**Файл:** `combat-model` или `slices-session`

Использует ли `positionOf(now)` или старые координаты?
```kotlin
// Line ~?: takeoffSpawn()
// Вызов: map.positionOf(hangarId, tick)
```

**Проверить:**
- Какой tick передаётся
- Если tick устаревший — планета уже в другом месте

## Визуальное проявление

1. NPC-корабль появляется «возле» планеты, но не на ней
2. Смещение зависит от:
   - Скорости орбитального движения планеты
   - Разницы между tick вычисления и tick спавна
   - Тиковой частоты (TickConfig.LOGIC_HZ = 30)
3. При slow-mo (0.5x timeScale) смещение больше
4. При normal (1x) смещение меньше, но присутствует

## План исправления (TODO)

1. **Найти источник рассинхрона:**
   - Сравнить `tick` в `processHangarTransitions` vs `tick` в `takeoffSpawn`
   - Если разница > 0 — это источник

2. **Вариант А (простой):**
   - Использовать `state.tick` везде для `positionOf`
   - Добавить sync: `positionOf(objectId, state.tick)` перед спавном

3. **Вариант Б (надёжный):**
   - Сохранять в `PersistentInstance` не координаты, а `hangarId`
   - При спавне вычислять позицию заново: `map.positionOf(hangarId, state.tick)`
   - Это гарантирует актуальную позицию

4. **Вариант В (орбитальная синхронизация):**
   - Использовать `positionFloat` (интерполяция) вместо дискретных координат
   - Плавное движение NPC к планете при спавне

## Связанные TD

- **TD-6c** — Slices architecture (SystemSpawner в SessionSlices)
- **TD-15** — Tick system (TickConfig, accumulator)
- **TD-40** — NPC AI (takeoff, landing, hangar transitions)
