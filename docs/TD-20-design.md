# TD-20 — Combat Design

> **Статус (ревизия 2026-10-18):** ЧАСТИЧНО — есть `resolveFire`, `Shot`, `CombatPlan`, `CombatPhase`, `AIPilot`. Нет: энергия (20.2), повреждения модулей (20.3), overdrive (20.4), расширенный AI (20.5), Plan/Resolution-цикл (20.6). Фазовая машина не крутится (TD-156).

> Источник: AI_CONTEXT v5.2 §7 (2026-09-24). Восстановлен как отдельный документ.
> Отдельный design doc нужен, потому что TD-20 = 7 подшагов, 4-5 недель.

## 20.0 Философия

Пошаговый, тактический, инженерный. Три слова: энергия, повреждения, кооп.

Кривая сложности:
- Ранняя: 1-2 модуля — как КР2.
- Середина: 3-5 — выбор «что питать».
- Лейт: 6-10+ — микроменеджмент, пресеты, overdrive.

Проверка fun: после TD-20.0, до TD-20.1. Если скучно — стоп, переделываем.

## 20.1 Референс: Space Rangers 2

Берём: пошаговый, автонаведение, инициатива, HP = грузоподъёмность.
Не берём: QWER, ручное наведение, real-time, 100+ кораблей.

## 20.2 Энергия: Реактор + модули

- Реактор — модуль с ёмкостью N.
- Каждый модуль потребляет M (per-weapon energyCost).
- Сломанный (HP=0) — не потребляет.
- Ползунок per-weapon. Не per-ship.
- Пресеты: PowerProfile в JSON. Переключение между 3-4 готовыми.
- Overdrive: параметр профиля. overdriveTolerance, overdriveDecayCurve. Штраф — вывод модуля из строя пропорционально перекорму. Не заглушка.
- Early: один ползунок (профиль). Mid/late: per-weapon. Один код, разные профили.

Щит: модуль с HP. Пока HP > 0 — блокирует X%. HP = 0 — off.

Логика vs визуал: LogicTick = 30 Hz. Ускорение — только визуальный множитель.

## 20.3 Модульные повреждения + ремонт

- Попадания бьют в конкретную систему (случайно, с шансом).
- Модуль 0 HP = не работает.
- Ремонт в бою — только через модули (TD-20.1).
- Энергия ремонтом НЕ занимается.
- Ремонт в доке за кредиты.
- Auto-retarget при смерти цели — default off, флаг per-weapon.

## 20.4 Корпус и слоты

- maxSlots: Int — сколько показывается.
- slots: [{ type, index, x, y, locked, unlockCost? }].
- Любое число слотов любого типа.
- Locked — открываются на станции.
- MVP: все открыты.

Позже: идеал-класс = «самый большой корпус» (открытый вопрос).

**CombatPlan — расширяемая структура:**

    data class CombatPlan(
        val playerId: String,
        val waypoints: List<Coordinates> = emptyList(),
        val ready: Boolean = false
    )

MVP: один waypoint. Post-MVP: правая кнопка добавляет флажки траектории, корабль летит по списку.

## 20.5 Модули (черновой)

Базовые: двигатель, бензобак, щит, радар, сканер.
Боевые: оружие x N, реактор, регенератор, робот.
Специальные: захват, артефакты.

## 20.6 Структура боя — Plan/Resolution + Auto-pause

Формат: такт 3 сек (COMBAT_TICK_SECONDS), auto-pause после такта.

Цикл:
1. Planning (пауза). Все игроки параллельно отдают приказы. Не ждут друг друга.
2. Все «Готов» — хост фиксирует входы, AI добивает незаполненное, считает resolution.
3. Resolution (3 сек). Анимация. Логика уже посчитана.
4. Конец — дефолт «ждём продолжения». В лобби можно auto-continue.

Planning:
- Манёвр: клик по точке — превью траектории.
- Оружие: клик-клик. Орудие — цель. Зелёная подсветка.
- Флаг автобоя: per-weapon, toggle. Кнопка «на все» = весь корабль.
- AI заполняет пустое: орудие без цели + без флага — AIPilot даёт цель. Точка манёвра не задана — AI даёт точку.
- Игрок видит результат AI до «Готов» и может править кликом.
- Отмена: весь planning одним кликом.

Валидация перед «Готов»: все орудия имеют цель, все точки заданы. Warning, не блок.

### Триггеры боя и паузы

**Начало боя:** урон по игроку. Если игрок не был в паузе — принудительная пауза → phase = PLANNING. Не кнопка, не автоматически по приближению — именно факт получения урона.

В TD-20.0 (без стрельбы) — вход через debug-команду combat.start. Автоматический триггер — TD-20.1 (там уже стрельба).

**Пауза для лута:** если не отжата пауза, игра приостанавливается для подбора лута после разрешения такта.

**Наведение оружия:** игрок наводит оружие сам, если у орудия autoRetarget = false (см. WeaponSpec в :blueprint-model). Если autoRetarget = true — AI даёт цель автоматически.

Resolution (3 сек):
- Корабли двигаются по траекториям (прямая на MVP).
- Орудия стреляют в порядке инициативы (weapon.initiative).
- Инициатива — только от оружия.
- Same initiative — одновременное разрешение. Урон применяется вместе.
- Overkill не стреляет. Орудие не тратит энергию (MVP), не тратит выстрел.
- Цель умерла до выстрела: autoRetarget: false (MVP) — не стреляет. autoRetarget: true — reacquire по тем же tie-break.
- RNG seeded (turnNumber, actorId, weaponId, targetId).

Kill credit:
- Добившее орудие — кредит.
- Same-init — пропорция по урону.
- Остаток — seeded RNG.

Auto-pause по завершении такта.
Manual pause в resolution = визуальный фриз. Логика уже посчитана.

Опции:
- Auto-continue — настройка лобби, дефолт OFF (медленная сторона).
- inertia: Boolean — default FALSE (TD-20.1).
- maxTurnRate: Double — TD-20.1.

Targeting: click-click.
Попадание: hitChance = baseAccuracy + weaponAccuracyMod + targetEvasionMod - distancePenalty.
Без коллизий на MVP.

Auto-target tie-break: distance — ID (deterministic) — seeded RNG.

## 20.7 Weapon targeting UI — клик-клик

1. Клик на орудие — зелёное.
2. Клик на врага — наведено.
3. Ещё клик — оба наведены.
4. «Готов» — такт.
5. Отмена — весь Planning.

Флаг автобоя: per-weapon чекбокс. Кнопка «на все». Надмножество: корабль = все орудия.

Круг дальности только для выбранного орудия. Масштабирование панели.

## 20.8 Модули-визуал (asset-system)

image { custom, fallback }. Fallback: custom — standard — default[type] — crash.

## 20.9 Кооп-пошаговый бой

2-4 игрока. Роли emerge. Время общее. AFK — см. AI_CONTEXT §6.8.

## 20.10 Формула

A + B = C. Энергия + повреждения = роль в коопе.

## 20.11 Решённые вопросы

| Вопрос | Решение |
|---|---|
| Такт | 3 сек (тюнинг позже) |
| Auto-pause | Да, после такта |
| Manual pause | Любой игрок, в любой момент. Визуальный фриз |
| Planning | Параллельный. Игроки не ждут |
| Start | Все жмут «Готов». Force-continue — кнопка хоста, логируется |
| Auto-continue | Настройка лобби, дефолт OFF |
| Инициатива | Только от оружия |
| Same init | Одновременное разрешение |
| Kill credit | MVP: добившее. Same-init — пропорция |
| Overkill | Не стреляет |
| Auto-target tie | Distance — ID — RNG |
| Энергия | Per-weapon, ползунок на каждое орудие |
| PowerProfile | Early = 1 ползунок, late = per-weapon. Один код |
| Overdrive | Параметры профиля (overdriveTolerance, overdriveDecayCurve) |
| Перегрев | Нет |
| Автонаведение | Флаг per-weapon, default off |
| Ремонт в бою | Только через модули (TD-20.1) |
| Сетевой контракт | 20.13 |
| AI | Один AIPilot для NPC + автобой + бортовой + reacquire |
| RNG seed | (turnNumber, actorId, weaponId, targetId) |
| Инерция | TD-20.1 (fun-риск) |

## 20.12 MVP-scope vs Post-combat

| Слой | TD-20 (MVP) | TD-20.1+ |
|---|---|---|
| Движение | Прямая | Инерция + maxTurnRate |
| Такт | 3 сек + auto-pause | + auto-continue |
| Планирование | Параллельный, флаг автобоя | — |
| Энергия | Реактор + ползунки per-weapon | PowerProfile пресеты |
| Щит | Модуль с HP | — |
| Модули | Попадание, 0 HP = off | — |
| Ремонт | В доке | Регенератор, робот |
| Корпуса | Базовые | Большие, locked-слоты |
| Артефакты | — | Поверх |
| Auto-retarget | Заглушка (ветка есть) | Реализовано |
| Overdrive | Штраф-вывод | Реальные эффекты |
| Коллизии | Нет | Есть |
| AiProfile | aggression, accuracy, retreat | Расширенные |

## 20.13 Сетевой контракт боя

1. Хост-авторитет. Резолвит хост, клиенты рендерят.
2. Seed RNG: (turnNumber, actorId, weaponId, targetId).
3. Resolve-then-render.
4. Скорость игры — только хост. Локальная скорость анимации — каждый.
5. Planning без таймаута. Ждём всех.
6. Auto-continue — настройка лобби, дефолт OFF.
7. Manual pause — любой игрок, в любой момент. Визуальный фриз.
8. Force-continue — только хост, с подтверждением, логируется.
9. Отмена — только Planning.
10. Kill credit — по инициативе, same-init — пропорция.

## 20.14 AI Profile — алгоритм / профиль

Один AIPilot для всего:
- NPC-кораблей.
- Автобоя игрока (флаг).
- Бортового компьютера (весь корабль).
- Reacquire (TD-20.x).

AiProfile (JSON):
{
  "id": "pirate_aggressive",
  "aggression": 0.9,
  "accuracy": 0.6,
  "reaction_ticks": 2,
  "retreat_hp_percent": 0.2,
  "target_priority": { "weakest_first": 0.7, "closest_first": 0.3 },
  "weapon_preference": "highest_damage"
}

Что в код (AIPilot): target selection, retreat threshold, reaction delay.
Что в профиль: параметры (5-8 максимум).
Что в контент: какой NPC — какой профиль.

Fallback: нет aiProfile — default:npc.

Правило: каждый параметр должен использоваться.

## 20.15 Combat GUI (TD-20.0c.2 + TD-20.1)

**SystemSession.combatSession: CombatSession?** — единая сессия на систему (не в AppContext).

**Методы:**
- `startCombat(enemyId)` — начать бой.
- `endCombat()` — завершить бой.
- `tick(n)` — combat-ветка внутри tick.

**HUD overlay:**
- Badge фазы (IDLE/PLANNING/RESOLVING).
- Кнопки: Start Combat, READY, STOP, Auto-continue.
- `CombatPhase?` как Compose snapshot — рекомпозиция по смене фазы (не по ссылке на CombatSession).

**Space-abort:** AWT KeyListener на Window → `spaceAbortSignal`. В RESOLVING — отложенный abort после такта.

**Target:** одиночный клик по врагу (hit-test radius 25) → `setTarget`. Красная обводка цели.

**Waypoint:** клик по пустому → `setWaypoint`; двойной клик по планете/луне → `setWaypointObject` + `pendingLandId`.

**Превью:** жёлтая линия от интерполированной позиции корабля + точка + дистанция в ходах (`Nt`).

**Auto-continue:** глобальный чекбокс в PlayerHud; продолжает ход только если цель жива или есть активный путь.

**Панель Target:** имя, Hull A/B, Shield C/D, Dist, Last hit.

## 20.16 Стрельба (TD-20.1 MVP)

**WeaponResolver** в :combat-model, `ModuleWeaponResolver` в :app через ModuleRegistry.

**CombatEngine.resolveFire** — на первом тике RESOLVING:
1. Собрать выстрелы для каждого `plan.target != null`.
2. Отсортировать по `initiative desc, shooterId`.
3. Применить damage.

**Всегда hit, MVP** — без RNG, без per-weapon target.

**CombatPlan.target** + `weaponTargets` (заглушка), `cleared()` сохраняет target между ходами.

**Shot** в `:combat-model` (transient, not saved).

**Лазер у игрока** (`createStarterShip` ставит `laser_mk1` в WEAPON-слот).

**1 боевой ход = 1 час игрового времени;** 1 посадка и 1 прыжок = 1 час.

## 20.17 Упреждение на движущиеся цели (c.2.7)

**StarSystemResolver.kt** в :space-model: `resolveObjectFloat(objectId, tick)`, `leadPositionFloat(...)`.

**CombatEngine.tick()** ретаргетит цель **каждый тик** (как SystemSession в свободном режиме).

**CombatPlan.waypointObjectId** — связь waypoint с планетой/луной.

**canLand** использует **визуальный радиус** (planet.radius*0.52+2 / moon.radius*1.2+2), не сырой.

## 20.18 Анимация landing/takeoff (c.2.8–c.2.9)

**landingProgress/landingActive**, **takeoffProgress/takeoffActive** — стейт в OnCraftApp.

Только прозрачность, без shrink (по фидбеку).

Take-off — отдельный `LaunchedEffect(Unit)` с 33 мс тиком; `screen` переключается мгновенно.

Спрайт корабля: aspect ratio сохранён (98×75), `shipSize = 11f * pointScale`.

## 20.19 Визуал celestial (обновлено)

- Планеты используют `p.radius * 0.52f` (не хардкод).
- Sol-орбиты раздвинуты: Earth 240, Mars 400, Jupiter 620.
- Jupiter radius 80 → 130, луны Юпитера 75/95/120/145.
- Luna radius 15 → 10, Phobos/Deimos 30/45 (radius 5/4).

## 20.20 Порядок реализации TD-20

1. TD-20.0 ✅ (модель + CLI + GUI UX).
2. TD-20.0c.2 ✅ (GUI overlay: phase badge, Start Combat, READY, Auto-continue, Space-abort).
3. TD-20.1 ✅ (MVP: fire resolution, WeaponResolver, deterministic hit, target per ship).
4. c.2.2–c.2.9 ✅ (waypoint, setWaypointObject, leadPositionFloat, landing/takeoff animation).
5. TD-20.2: Инициатива per-tick (сейчас все выстрелы на первом тике). 1 день.
6. TD-20.3: Энергия + PowerProfile. 2-3 дня.
7. TD-20.4: Повреждения модулей. 3 дня.
8. TD-20.5: AI. 2 дня.
9. c.2.10: визуал path автопилота (от точки до точки, не завязано на heading). 30 мин.
10. HP bar цели (Box-based, аккуратно). 30 мин.

MVP: ~4-5 недель.

**Закрыто:** TD-20.0c.2, TD-20.1 (MVP), c.2.2–c.2.9.
**Следующее:** c.2.10 → TD-20.2 → TD-20.3 → TD-20.4 → TD-20.5.

Открытые вопросы (не блокируют):
- Пресеты: сколько, как переключаются.
- Overdrive-эффекты кроме штрафа.
- Лут в кооп.
- Идеал-класс.
- Коллизии при пересечении траекторий.
