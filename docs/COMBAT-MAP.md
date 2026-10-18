# COMBAT-MAP — что где лежит (аудит 2026-10-18)

> Назначение: перед началом TD-20 (бой) дать честную карту боевого кода.
> Документ создан по итогам ревизии, а не по памяти о планах.
> Метод: подсчёт строк по файлам, поиск импортов по всем модулям, чтение `CombatEngine.kt`.

## 1. Главный вывод

**`:combat-model` — не «модель боя», а модель рантайма корабля.**
Из 1 994 строк только 374 относятся к бою (19%). Остальное — NPC AI (TD-78/81),
загружаемый контентом профиль (`AiProfile`) и общие фазы корабля.

**`:combat-engine` — 1 файл, 172 строки, 0 тестов.**

**Боевой системы как таковой пока нет.** Есть заготовка: разрешение выстрелов
одним тиком, упрощённый урон, фазы боя в модели.

## 2. Раскладка `:combat-model` (24 файла, 1 994 строк)

### 2.1. Бой — то, что нужно для TD-20 (374 строки)

| Файл | Строк | Что делает |
|---|---:|---|
| `CombatState.kt` | 53 | `SystemState` + фаза + планы + последние выстрелы |
| `CombatPlan.kt` | 51 | `playerId`, `waypoints`, `ready`, `target`, `weaponTargets`, `waypointObjectId` |
| `CombatPhase.kt` | 13 | `IDLE` / `PLANNING` / `RESOLVING` |
| `Shot.kt` | 28 | Один выстрел: стрелок, цель, урон, координаты, инициатива |
| `WeaponResolver.kt` | 25 | Интерфейс: `weaponsFor(ship): List<ResolvedWeapon>` |
| `NoOpWeaponResolver.kt` | 9 | Пустая реализация |
| `AIPilot.kt` | 195 | `fillPlan(combatState, ship)` — AI добивает незаполненное |

### 2.2. NPC AI — TD-78 / TD-81 (1 366 строк)

| Файл | Строк | Что делает |
|---|---:|---|
| `NpcBehavior.kt` | 202 | Троттлинг пересчёта, переходы фаз, `isFleeing` |
| `NpcNavigator.kt` | 201 | Навигация NPC |
| `FleeConsideration.kt` | 232 | Бегство: jump point / станция / планета |
| `PursueConsideration.kt` | 161 | Преследование торговца, cooldown через `WaitAt` |
| `TradeConsideration.kt` | 125 | Выбор объекта из hangar-пула → `TravelTo` → `DockAt` |
| `NpcBrain.kt` | 116 | `score × RoleWeights → argmax` + гистерезис |
| `RoleWeights.kt` | 73 | Хардкодные веса по ролям (помечены как черновые) |
| `PatrolConsideration.kt` | 64 | Всегда score 1.0, 3–5 случайных waypoint |
| `NpcContext.kt` | 61 | Данные для решения |
| `NpcAiMath.kt` | 46 | Расстояния, предиктор |
| `Consideration.kt` | 23 | Интерфейс |
| `NpcBrainLog.kt` | 21 | Диагностика top-3 (глобальный mutable state) |
| `StubConsiderations.kt` | 20 | `Defend` — score 0, заглушка |

### 2.3. Общее — ни бой, ни NPC (275 строк)

| Файл | Строк | Что делает |
|---|---:|---|
| `AiProfile.kt` | 140 | Профиль поведения. **Грузится контентом**: `:slices-content`, `:slices-registry`, `:faction-model`, `:world-model` |
| `ShipPhaseAlpha.kt` | 63 | Фазы корабля, используется `:slices-session`, `:ui-desktop` |
| `AiProfileRegistry.kt` | 46 | Реестр профилей |
| `ReputationDebugLog.kt` | 26 | Отладочный лог репутации |

## 3. Кто использует `:combat-model` снаружи

| Класс | Потребители |
|---|---|
| `CombatState` | `:session-api` (6), `:slices-session` (36), `:ui-desktop` (14) |
| `Shot` | `:combat-engine` (5), `:slices-session` (2), `:ui-desktop` (7) |
| `WeaponResolver` | `:combat-engine` (3), `:slices-session` (7) |
| `CombatPhase` | `:slices-session` (6), `:ui-desktop` (1) |
| `AIPilot` | `:slices-session` (2), `:world-model` (2) |
| `CombatPlan` | `:combat-engine` (2) — **единственный, кто нужен только бою** |
| `AiProfile` | `:faction-model`, `:slices-content` (5), `:slices-registry` (6), `:slices-session` (3), `:world-model` |
| `AiProfileRegistry` | `:slices-registry` (3) |
| `ShipPhaseAlpha` | `:slices-session` (2), `:ui-desktop` (4) |
| `NoOpWeaponResolver` | `:slices-session` (1) |
| `ReputationDebugLog` | не используется вне `:combat-model` |
| NPC-классы | `:slices-session`, `:ui-desktop`, `:world-model` (по 1–6 хитов) |

## 4. Что реально делает `CombatEngine.kt` (172 строки)

Два метода:

**`tick(systemState, map)`** — один логический тик системы:
1. Retarget объектов каждый тик (планеты и луны движутся — `leadPositionFloat`);
2. `flightEngine.autopilotTick` для кораблей с целью;
3. `flightEngine.tick` — глобальное движение;
4. Регенерация hull через `ship.stats["repairRate"]` (TD-22).

**`resolveFire(systemState, plans, weaponResolver, map)`** — разрешение выстрелов:
- Для каждого плана берёт `plan.target`, оружие из `weaponResolver.weaponsFor(shooter.ship)`;
- Отсекает оружие вне `w.range`;
- Сортирует выстрелы: `compareByDescending { initiative }.thenBy { shooterId }`;
- Наносит урон `target.ship.takeDamage(damage)`, публикует `WeaponFiredEvent`, `ProjectileHitEvent`, `ShipKilledEvent`.

### Чего в `resolveFire` НЕТ (расхождение с `TD-20-design.md`)

| Обещано в дизайне | Факт в коде |
|---|---|
| RNG seeded по `(turnNumber, actorId, weaponId, targetId)` | RNG нет вообще |
| Промахи / попадания | **Всегда hit** — «MVP: все выстрелы на первом тике RESOLVING. Всегда hit» |
| Overkill не стреляет | Не проверяется |
| Same initiative → одновременное разрешение | Просто сортировка, урон применяется последовательно |
| Auto-retarget при смерти цели (`autoRetarget`) | Нет |
| Shield absorb | `shieldAbsorbed = 0` хардкодом в событии |
| Kill credit по инициативе / пропорции / RNG | Только `shooterId` |
| Инициатива per-weapon | Есть в `Shot.initiative`, применяется |
| Публикация `WeaponFiredEvent` | **Дублируется**: один раз в цикле набора выстрелов (с `w.moduleId`), второй раз в цикле применения (с `weaponId = ""` и `slotIndex = 0`) — см. §5 |

## 5. Найденный дефект: двойная публикация `WeaponFiredEvent`

В `resolveFire` событие публикуется **дважды на каждый выстрел**:

1. В цикле формирования `rawShots` — с корректными `weaponId = w.moduleId`, `slotIndex = w.slotIndex`;
2. В цикле применения — с пустыми `weaponId = ""` и `slotIndex = 0`.

Подписчики получат два события на выстрел, второе — без данных об оружии.
Это тот же класс бага, что квестовые: значение пишется в одном слое и
дублируется в другом.

**Не исправлено.** Требует решения: убрать публикацию из второго цикла
(логично — событие «оружие выстрелило» должно идти до применения урона).

## 6. Отношение к TD-108 / TD-109 (документы есть, кода нет)

| Документ | Строк | Статус в коде |
|---|---:|---|
| `TD-108a-combat-slots.md` | 165 | **Не реализовано.** Нет `EffectSpec`, `EffectCheck`, `ActiveEffect`, `TargetMode`, `DamageDistributor` |
| `TD-108b-combat-effects.md` | 121 | **Не реализовано** |
| `TD-108c-effect-priority.md` | 110 | **Не реализовано** |
| `TD-109b-combat-targeting.md` | 160 | **Не реализовано** |

Проверено поиском: классов `EffectSpec`, `ActiveEffect`, `TargetMode`,
`DamageDistributor`, `PierceDistributor`, `SplashDistributor`, `ChainDistributor`
в проекте нет.

## 7. Пробелы в тестах

| Что | Тестов |
|---|---|
| `:combat-engine` | **0 файлов** |
| `:combat-model` | 13 файлов, но **все про NPC AI** (`NpcBrainTest`, `PursueConsiderationTest`, `TradeAndFleeConsiderationTest`, `ReservationTest`, и т.д.) |
| `CombatState` / `CombatPlan` / `Shot` / `CombatPhase` | 0 |
| `CombatEngine.resolveFire` | **0** |

То есть 172 строки движка боя и вся боевая модель — **не покрыты ничем**.

## 8. Рекомендация к порядку работ

0. **Фикс `ModuleWeaponResolver` (TD-154) + тест.** `ModuleWeaponResolver.kt`
   читал только `slot.moduleId`, а слот из инвентаря хранит `moduleInstanceId` —
   оружие из инвентаря в бою не стреляло. Правка уже в рабочем дереве,
   но **без теста**. Приёмка — `ModuleWeaponResolverTest`.
1. **Инвентарные шаги 0–2** — см. [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md).
   Боевые параметры (`damage`, `range`, `initiative`, `fireRate`) приходят ИЗ модулей,
   поэтому тестировать бой раньше, чем починен резолвер оружия, бессмысленно.
2. **Не делить `:combat-model`.** `CombatState` используется в 56 местах
   трёх модулей — это сквозная инфраструктура сессии, а не «боевая модель».
   Разделение даст риск без выгоды (TD-152).
3. **Тест-якорь на `resolveFire`** — ПОСЛЕ инвентарных шагов 0–1. 2 корабля,
   1 оружие, `damage` доходит до `hullHp`, публикуется ровно одно `WeaponFiredEvent`.
   Это сразу поймает §5. Раньше шага 0 тест будет проверять сломанный резолвер.
4. **Затем 20.0** — вход в бой через debug-команду, проверка fun.
   В рамках этого же шага — фазовая машина `IDLE → PLANNING → RESOLVING`
   (см. §11: модель есть, переходов нет).
5. Только потом 20.2 (энергия) / 20.6 (Plan/Resolution) / 20.3 (повреждения).
   **Важно:** `resolveFire` переделывать не надо — принцип Resolve-then-render
   соблюдён, см. §11.

## 9. Разрыв между дизайном и кодом — главный риск

`TD-20-design.md` (332 строки) описывает систему, которой в коде **нет**.
Оценки в `ROADMAP.md` (§ блок B — «2–3 недели») исходят из того, что бой «почти есть».

Фактическая оценка по этой карте: **3.5–5 недель** на MVP боя.

Причина расхождения — не темп, а отсутствие кода. Документы описывают намерение.

## 10. Зависимость боя от системы модулей

**Боевой роадмап не может идти раньше инвентарного.**

Все боевые параметры приходят из модулей, а не из `CombatState`:

| Боевой параметр | Источник | Где читается |
|---|---|---|
| `damage` | `WeaponSpec.damage` (`content/modules/*.json`) | `ModuleWeaponResolver.weaponsFor` → `ResolvedWeapon.damage` → `Shot.damage` |
| `range` | `WeaponSpec.range` | `resolveFire`: `if (dist > w.range) continue` |
| `initiative` | `WeaponSpec.initiative` | `resolveFire`: `compareByDescending { it.initiative }` |
| `fireRate` | `WeaponSpec.fireRate` | **не читается** — 1 выстрел на оружие |
| урон по корпусу | `ShipInstance.hullHp` / `shieldHp` | `ShipInstance.takeDamage` |
| снижение урона | `ModuleBlueprint.stats["damageReduction"]` (SHIELD_SPECIAL) | `ShipInstance.takeDamage:44` |
| регенерация | `ModuleBlueprint.stats["repairRate"]` (UTILITY) | `CombatEngine.tick:70` |

Следствия:

1. **Оружие не стреляет, если оно из инвентаря.** `ModuleWeaponResolver`
   читал только `slot.moduleId` — см. TD-154. Тест-якорь на `resolveFire`
   на таком резолвере проверит пустой список оружия, а не бой.
2. **`fireRate` из контента игнорируется.** Пока не реализован —
   оружие с `fireRate: 2` всё равно даёт один выстрел. Сейчас во всём
   `content/modules/*.json` стоит `fireRate: 1`, то есть расхождение
   пока не проявляется — но выстрелит, как только появится оружие с `2+`.
3. **Защита и регенерация — два разных слоя.** `damageReduction` в `stats`-мапе,
   а `maxShieldHp` — в поле `ShipInstance`. См. `INVENTORY-ROADMAP.md` §3.2.

Порядок, который из этого следует:

```
шаг 0 INVENTORY-ROADMAP (тест на резолвер оружия)
  → шаг 1 (единый расчёт статов)
  → шаг 2 (доменные операции над слотами)
  → тест-якорь на resolveFire    ← только здесь
  → 20.0 (debug-вход в бой)
  → 20.2 / 20.6 / 20.3
```

Полный план — [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md).

## 11. Resolve-then-render — архитектурное решение, которое НЕ надо переделывать

Найдено при сверке с `TD-20-design.md` §20.6 и §20.13 (пункт 3).

**Принцип:** логика боя считается мгновенно и целиком в момент перехода
в `RESOLVING`, а 3-секундная анимация — отдельная воспроизводимая «плёнка»,
не связанная с глобальным `SystemState.tick`.

**Что это значит практически:**

- `CombatEngine.resolveFire` **именно так и работает** — синхронно считает
  весь такт и возвращает `Pair<SystemState, List<Shot>>`.
- `Shot.fromX/fromY/toX/toY` существуют **для воспроизведения**, а не для расчёта.
- Урон применяется сразу в `resolveFire`; фаза `RESOLVING` — только таймер,
  за который проигрывается `lastShots`.
- `CombatState.tickRemaining` + `resolutionTicksTotal` (`combatTickSeconds ×
  TickConfig.LOGIC_HZ`) — уже есть под это, но **фазовая машина нигде не крутится**:
  `CombatEngine` не двигает `IDLE → PLANNING → RESOLVING`.

**Следствия для роадмапа:**

1. **Не надо переписывать `resolveFire` на пошаговый расчёт по тикам.**
   Per-tick стрельба — это не «другая архитектура», а **разбиение уже
   посчитанного списка `Shot` по окнам внутри `lastShots`**. Модель
   остаётся той же: `Resolve-then-render`.
2. **`fireRate` ложится сюда же.** Больше выстрелов — больше элементов
   в `List<Shot>`, а не больше вызовов за тик. Поэтому `fireRate` — дешёвая фича.
3. **TD-20.2 «Инициатива per-tick»** (см. `TD-20.1-design.md`: «Все на первом
   тике RESOLVING → Per-tick по initiative») — это фаза воспроизведения,
   а не фаза расчёта.
4. **Фазовая машина — отдельный шаг до 20.2.** Сейчас `IDLE/PLANNING/RESOLVING`
   в модели есть, но ни один код не переключает фазы. Это блокер для всего,
   что связано с `RESOLVING`. Оценка: **3–5 дней** вместе с debug-входом (20.0).
5. **Сетевой контракт** (`TD-20-design.md` §20.13): «Хост-авторитет, хост резолвит,
   клиенты рендерят». Resolve-then-render — именно то, что делает это возможным.
   Переход на realtime пошаговый расчёт сломал бы этот контракт.

**Чего НЕ делать:** не заменять `resolveFire` на инкрементальный расчёт
по тикам и не выносить урон в глобальный `SystemState.tick`. Это ломает
детерминизм seeded RNG (`turnNumber, actorId, weaponId, targetId`)
и повторяемость реплеев (`TD-6-design.md` §7.4).
