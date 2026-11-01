# TD-63 — Turn-based everywhere (variant A)

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `WorldPhase` (57 вхождений), `startTurn()` в `SystemSession.kt:486`, `tryAutoContinueTurn()` в `:617`. Шаг 5 (слияние боя) выполнен: `class CombatSession` — 0 вхождений, `worldPhase` живёт в `SystemSession`. В документе ошибочно указано «шаг 5 не начат».

Дата: 2026-10-06 (обновлено 2026-10-07)
Статус: in progress — шаги 1-4 сделаны, шаг 5 не начат
Связанные: TD-54 (NPC AI), TD-60 (PAUSED overlay), TD-64 (UI cleanup),
TD-65 (управление в космосе)

**Сделано (`5ade6de`):** `WorldPhase`, `startTurn()`,
`tryAutoContinueTurn()`, отложенная пауза (`pauseAfterTurn`),
кнопка Turn. Бой НЕ слит — `CombatSession` живёт отдельно.

## 0. Модель

Игра выглядит реалтаймовой, но пошаговая. Ход = 90 тиков = 1 час.

  [PLANNING]   мир заморожен, игрок кликает и отдаёт приказы
      ↓ «Ход»
  [RESOLVING]  90 тиков, всё двигается, оружие стреляет
      ↓
  [PLANNING]   auto-pause

CombatSession сливается с SystemSession. Отдельного «боя» нет.
Есть единый мир с единым циклом.

## 1. Фазы

- PLANNING — заморозка. Тик loop не двигает мир.
- RESOLVING — 90 тиков. Игрок по приказу, NPC по AIPilot,
  оружие по initiative.

Где живёт: SystemSession.worldPhase (новое поле).
CombatPhase.IDLE удаляется. CombatPhase.PLANNING/RESOLVING
переиспользуется.

## 2. Ход

- Кнопка «Ход» в PLANNING → startTurn().
- startTurn(): phase = RESOLVING, tickRemaining = 90.
- Каждый тик tickRemaining -= 1. При 0 → PLANNING, auto-pause.

## 3. Пауза

- Pause в PLANNING: no-op (уже пауза).
- Pause в RESOLVING: отложенная. Ставит флаг
  pauseAfterTurn = true. Ход доигрывается до 90, потом пауза.
- Не рвёт ход посередине.

## 4. Оружие

- Стреляет по initiative order внутри хода.
- Игрок наводится кликом по врагу (setTarget).
- CombatEngine становится частью SystemSession.tick
  (или вызывается из него как resolver).

## 5. AI

- AIPilot работает всегда: в бою, в патруле, в торговле.
- NPC получают targetCoordinates от AIPilot каждый ход.
- TD-54 (NPC AI для не-боя) — часть этой работы.

## 6. UI

- PLANNING: кнопка «Ход», Auto-continue чекбокс.
- RESOLVING: кнопка «Стоп» (отложенная).
- Pause / 0.5x-5.0x / +1h — удалить (см. TD-64).
- Фазу показывать: «Планирование» / «Ход идёт».

## 7. Триггеры auto-pause

Ход всегда завершается auto-pause. Дополнительно, если
сработал триггер — пауза с сообщением:

1. Враг атаковал игрока (ShipAttackedEvent на playerId).
2. Игрок убил врага (ShipKilledEvent, killerId == playerId).
3. Взлёт с планеты завершён.
4. Прыжок в систему завершён, если игрок не на автопилоте.
5. Игрок ранен на автопилоте (hullPercent упал за ход).

Реализация: события → флаг autoPauseRequested = true.
При завершении хода (tickRemaining == 0) — пауза
независимо от флага, но с сообщением, если флаг был.

## 8. Auto-continue

- Чекбокс «Auto».
- Если ON и после хода есть активные приказы (летит,
  цель жива) — startTurn() автоматически.
- Триггеры §7 останавливают даже при Auto ON.
- Если Auto OFF — всегда ждём нажатия «Ход».

## 9. Что затрагивается

| Файл | Строк | Правки |
|---|---|---|
| SystemSession.kt | 507, кир. | worldPhase, startTurn, слияние combat |
| CombatSession.kt | 301 | Удаляется или режется до резолвера |
| CombatEngine.kt | ~200 | Часть SystemSession.tick |
| Main.kt | 2289, кир. | Tick loop, HUD, callbacks |
| SystemMapView.kt | ~1300 | HUD боя → единый HUD |
| PlayerHud.kt | 262 | Убрать Pause/скорость/+1h, Ход |

## 10. Порядок работ

1. Design doc (этот файл). 30 мин. ✅
2. TD-54 — NPC AI вне боя. Patrol/trade через AIPilot.
   ~неделя. Самостоятельная ценность: мир оживает в текущей игре.
3. SystemSession: worldPhase + startTurn(). Без слияния combat. 1-1.5 дня. ✅
4. Tick loop: pausedNow = worldPhase == PLANNING.
   Кнопка «Ход». Вне боя мир делает ходы. 0.5-1 день. ✅
5. Слияние combat в SystemSession. Убрать startCombat / endCombat.
   2-4 дня. Самый рискованный шаг.
6. UI cleanup (TD-64). 0.5-1 день.

Итого: ~4-7 дней после TD-54.

Правило: не делать шаг 4 без шага 2 — иначе пошаговость
в мёртвом мире.

## 11. Что ломается

- Realtime автопилот.
- Скорость 0.5x-5.0x.
- Кнопка Pause (заменяется на «Ход»).
- Кнопка +1h (заменяется на «Ход»).
- Auto чекбокс (переосмыслен, см. §8).

## 12. Что НЕ входит

- TD-35 Co-op.
- Динамическая экономика.
- Новые механики боя.
- Изменения контента.

## 13. Открытые вопросы

- Точные триггеры «ранен на автопилоте»: threshold HP?
  Или любое попадание?
- Сообщения при auto-pause: toast? статус-бар? звук?
- Что показывать в RESOLVING, если игрок не двигался
  (просто ждал)?
