# TD-15 — Разделить LogicTick и RenderFPS

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `object TickConfig` и `TickConfig.LOGIC_HZ` в `:tick-model`; логика отделена от Compose-эффекта.

**Дата:** 2026-09-21
**Статус:** дизайн
**Автор:** техлид + Claude

## Проблема

Сейчас в GUI (ui-desktop/Main.kt:140-173) tick логики привязан к Compose-эффекту:
- `timeSpeed = 60` — это одновременно и "скорость времени", и частота тиков.
- `delay(1000/60) = 16ms` → 60 логических тиков в секунду.
- `session.tick(1)` каждый цикл.

Следствия:
1. **Бой невозможен.** Один выстрел = 1 тик. При 60 tick/sec — абсурдная плотность событий.
2. **Физика быстрее, чем нужно.** Орбиты, время, топливо — всё крутится на 60 Hz, хотя для них достаточно 30 Hz.
3. **Смешаны две сущности:** game speed (0.5x/1x/2x/5x) и tick rate (Hz).
4. **Нет формальной паузы.** Пауза = "не на Screen.System", что неявно.
5. **CLI и GUI расходятся.** CLI крутит tick вручную, GUI — 60 Hz.

## Целевая архитектура

### 3 независимых слоя

```
Real time (ns)
    │
    ▼
┌─────────────────────────────────────┐
│ LogicTick loop (fixed 30 Hz)        │  ← детерминизм
│  - accumulator * TimeScale          │
│  - session.tick(1) N раз            │
└─────────────────────────────────────┘
    │
    ▼
GameState (tick: Long, ships, orbits...)
    │
    ▼
┌─────────────────────────────────────┐
│ Render loop (Compose, 60 FPS)       │  ← визуал
│  - renderAlpha = elapsed/33.3ms     │
│  - interpolate(prev, curr, alpha)   │
└─────────────────────────────────────┘
```

### Константы (в tick-model)

```kotlin
object TickConfig {
    const val LOGIC_HZ: Int = 30
    const val LOGIC_INTERVAL_MS: Long = 1000L / LOGIC_HZ  // 33ms
    const val RENDER_FPS: Int = 60
}
```

**30 Hz** выбран как:
- запас для боя (плотные события, лазеры, ракеты, толпа NPC);
- 2 render-кадра на 1 logic-тик при 60 FPS — идеально для interpolation;
- 30 Hz × 30 NPC = 900 physics steps/sec — FlightEngine тянет;
- при профилировании легко понизить до 20 Hz (одно число).

### Game speed (TimeScale)

`TimeScale` (0.5x, 1x, 2x, 5x) применяется как множитель на accumulator:

```kotlin
var accumulator = 0.0
while (running) {
    delay(TickConfig.LOGIC_INTERVAL_MS)
    accumulator += timeScale.value
    while (accumulator >= 1.0) {
        session.tick(1)
        accumulator -= 1.0
    }
    lastTickTimeNanos = System.nanoTime()
    tickCounter++
}
```

- 1x → 30 ticks/sec
- 2x → 60 ticks/sec
- 5x → 150 ticks/sec
- 0.5x → 15 ticks/sec

### Render interpolation

```kotlin
renderAlpha = ((now - lastTickTimeNanos) / LOGIC_INTERVAL_MS_NS).coerceIn(0f, 1f)
```
Вместо `1000.0 / timeSpeed` (сейчас 16 ms).

### PausePolicy

Формализуем в enum + храним в `:tick-model` рядом с `GameTime`/`TimeScale`.
Когда появится `GameState` (TD-10) — переедет туда (правило проекта: pause policy — в GameState).

```kotlin
enum class PausePolicy {
    ALWAYS,        // tick идёт всегда (фоновый мир)
    IN_GAME_ONLY,  // tick только на Screen.System (KSP-style, default)
    NEVER          // tick не идёт (debug, multiplayer не-turn)
}
```

GUI решение о запуске loop:
```kotlin
val shouldTick = when (pausePolicy) {
    PausePolicy.ALWAYS -> true
    PausePolicy.IN_GAME_ONLY -> screen is Screen.System
    PausePolicy.NEVER -> false
}
```

**Default:** `IN_GAME_ONLY` — как сейчас.

### CLI

CLI **не меняется**:
- Auto-tick loop отсутствует.
- `tick <n>` вызывает `session.tick(n)` вручную.
- `speed <x>` устанавливает `TimeScale` (не используется без auto-tick).

Auto-tick в CLI — не в TD-15.

## Порядок реализации

**15.1** — design note (этот документ). ✅

**15.2** — `TickConfig` + `PausePolicy` в `:tick-model` + тесты.

**15.3** — GUI: разделить logic loop (30 Hz) и render loop (60 FPS).
- Заменить `delay(1000/60)` на `delay(TickConfig.LOGIC_INTERVAL_MS)`.
- Убрать `timeSpeed=60`, ввести `timeScale: TimeScale` (0.5x..5x).
- Accumulator для game speed.
- `LaunchedEffect(screen, timeScale, pausePolicy)`.
- Хук для `PausePolicy` (пока hard-coded `IN_GAME_ONLY`).

**15.4** — GUI: HUD кнопки скорости времени (TD-27 закрывается попутно) + пауза/резюм.

**15.5** — Rebasing renderAlpha на LOGIC_INTERVAL_MS.

**15.6** — Тесты:
- Детерминизм: 10 `session.tick(1)` подряд дают одинаковый результат.
- Accumulator: 30 тактов при 1x → 30 ticks; при 2x → 60; при 5x → 150.
- `renderAlpha ∈ [0, 1]`.

**15.7** — Smoke-тест GUI + CLI. AI_CONTEXT v3.1.

## Что НЕ входит в TD-15

- Combat engine (TD-20).
- Сетевой tick sync (TD-35).
- Разные tick rates для подсистем (LOD, TD-10).
- Global WorldTick вне сессии (TD-10).
- Auto-tick в CLI.

## Риски

🔴 **Высокий.** Изменения в GUI tick loop — ключевая часть геймплея.

Митигация:
- Каждый шаг 15.2-15.6 — отдельный коммит + smoke-тест.
- При регрессе — `git revert`.
- Auto-land: `pendingLandId` проверяется после каждого tick, accumulator его не сломает.
- Interpolation: `renderAlpha` clamp `[0,1]` защищает от дрейфа.

## Открытые вопросы — РЕШЕНЫ

1. ✅ **`GameState` не существует** → `PausePolicy` в `:tick-model`. При создании GameState (TD-10) — переехать.
2. ✅ **Tick rate: 30 Hz** (запас для боя).
3. ✅ **auto-land:** проверка `canLand` раз в 33 ms. При 1 unit/tick и threshold 5 units — безопасно.