# COMBAT-ROADMAP — бой: аудит и план (аудит 2026-10-18, переименован 2026-10-21)

> Назначение: перед началом TD-20 (бой) дать честную карту боевого кода.
> Документ создан по итогам ревизии, а не по памяти о планах.
> Метод: подсчёт строк по файлам, поиск импортов по всем модулям, чтение `CombatEngine.kt`.

## 1. Главный вывод

**`:combat-model` — не «модель боя», а модель рантайма корабля.**
Из 1 994 строк только 374 относятся к бою (19%). Остальное — NPC AI (TD-78/81),
загружаемый контентом профиль (`AiProfile`) и общие фазы корабля.

**`:combat-engine` — 6 файлов, 42 теста** (было 1 файл, 2 якоря).

> **Обновлено 2026-10-25.** Состояние изменилось существенно:
> - `CombatEngineResolveFireTest` (9 тестов) + `WeaponTargetsTest` (9);
> - фазовая машина работает (TD-156 закрыт), 11 тестов;
> - SR2-модель: `CombatPlan.weaponTargets[slotIndex]` — своё оружие — своя цель;
> - энергия модулей влияет на выстрелы; износ начисляется;
> - UI: панель оружия, режимы `MapTool`, бейджи целей.
>
> Актуальное состояние — `AGENTS.md`, раздел «Бой: SR2-модель наведения».

**Боевая система работает в объёме 1.0:** пошаговый бой, энергия, износ,
наведение каждого оружия на свою цель. Не покрыт тестами `CombatEngine.tick`
(регенерация/retarget/автопилот) — единственный крупный пробел в этом слое.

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

> **Сверка с кодом 2026-10-27.** Все строки ниже подтверждены чтением
> `ActivityEngine` / `CombatEngine`. Это **фронт работ по бою**, а не список
> багов: MVP сознательно сделан без RNG.
>
> **Приоритет по влиянию на игру:**
> 1. ~~**Seeded RNG**~~ — **сделано 2026-10-27**: `HitRoll` + `WeaponSpec.accuracy`.
> 2. ~~**Shield absorb**~~ — **уже работал**: `CombatEngine.kt:200` вызывает
>    `DamagePipeline.apply`, щит считается реально (аудит ошибся).
> 3. **Overkill / auto-retarget** — без них корабль с 1 HP танкует залп.
> 4. Остальное — после первого играбельного боя.

| Обещано в дизайне | Факт в коде | Приоритет |
|---|---|---|
| RNG seeded по `(turnNumber, actorId, weaponId, targetId)` | ✅ `HitRoll.hits(accuracy, tick, shooterId, slotIndex, targetId)` — хеш, не `Random` | ✅ |
| Промахи / попадания | ✅ `WeaponSpec.accuracy` (default `100` — старый контент попадает всегда) | ✅ |
| Overkill не стреляет | ✅ пропускается: `if (!target.ship.isAlive && !w.autoRetarget) continue` | ✅ |
| Same initiative → одновременное разрешение | Просто сортировка, урон применяется последовательно | желтый |
| Auto-retarget при смерти цели (`autoRetarget`) | ✅ сделано 2026-10-27: `findRetarget` ищет ближайшего живого врага в радиусе, ничья — по `shipId` | ✅ |
| Shield absorb | ✅ работает: `DamagePipeline.apply` в `CombatEngine.kt:200` | ✅ |
| Kill credit по инициативе / пропорции / RNG | Только `shooterId` | желтый |
| Инициатива per-weapon | Есть в `Shot.initiative`, применяется | ✅ |
| `WeaponFiredEvent` | **единственная** публикация, с идентичностью оружия | ✅ исправлено (§5) |

## 5. Дефект двойной публикации `WeaponFiredEvent` — ✅ ИСПРАВЛЕНО 2026-10-21

> **Решение.** Событие публикуется **один раз** — в цикле применения, до урона,
> с корректными `weaponId` и `slotIndex`. Публикация из цикла формирования `rawShots`
> убрана. Идентичность оружия довезена в `Shot` двумя новыми полями с дефолтами
> (`moduleId = ""`, `slotIndex = 0`) — обратная совместимость JSON сохранена.
>
> **Регрессионные тесты** (`combat-engine/src/test/.../CombatEngineResolveFireTest.kt`):
> `exactly one WeaponFiredEvent per shot`, `WeaponFiredEvent carries weapon identity`,
> `weapon fired is published before projectile hit`. Полный `./gradlew test` — 1461 зелёных.

Что было: событие публиковалось **дважды на каждый выстрел**:

1. В цикле формирования `rawShots` — с корректными `weaponId = w.moduleId`, `slotIndex = w.slotIndex`;
2. В цикле применения — с пустыми `weaponId = ""` и `slotIndex = 0`.

Подписчики получат два события на выстрел, второе — без данных об оружии.
Это тот же класс бага, что квестовые: значение пишется в одном слое и
дублируется в другом.

**Исправлено:** публикация из второго цикла удалена — событие «оружие выстрелило»
идёт до применения урона и несёт полные данные об оружии.

## 6. Отношение к TD-108 / TD-109 (документы есть, кода нет)

| Документ | Строк | Статус в коде |
|---|---:|---|
| `TD-108a-combat-slots.md` | 165 | **Не реализовано.** Нет `EffectSpec`, `EffectCheck`, `ActiveEffect`, `TargetMode`, `DamageDistributor` |
| `TD-108b-combat-effects.md` | 121 | **Не реализовано** |
| `TD-108c-effect-priority.md` | 110 | **Не реализовано** |
| `TD-109b-combat-targeting.md` | 160 | **Не реализовано** — PIERCE/SPLASH/CHAIN. Ждёт TD-108a |
| `TD-109c-volley-timeline.md` | ~200 | ✅ **РЕАЛИЗОВАНО 2026-10-25** — очередь залпа по `initiative`, 7 тестов |

Проверено поиском: классов `EffectSpec`, `ActiveEffect`, `TargetMode`,
`DamageDistributor`, `PierceDistributor`, `SplashDistributor`, `ChainDistributor`
в проекте нет.

### 6.1. Порядок залпа — РАБОТАЕТ (TD-109c)

Единственная реализованная часть из этой группы. Описывается здесь,
потому что её часто путают с «отложенным уроном».

**Все выстрелы хода — один пул.** Собираются независимо от стрелка
(включая тех, кто подключился в середине боя), сортируются по
`initiative` (убывание = раньше), получают `volleyIndex` и `delayTicks`.

```
окно = resolutionTicksTotal (90 тиков = 3 с при 30 Гц)
шаг  = окно / число_выстрелов

6 выстрелов, initiative 7,6,5,3,2,1 →
  тик 0   LAS3
  тик 15  LAS2
  тик 30  LAS1
  тик 45  MSL3
  тик 60  MSL2
  тик 75  MSL1
```

**Что разнесено:** только **воспроизведение** (лучи и звук).
Урон применяется мгновенно на первом тике RESOLVING — `Resolve-then-render`
не тронут (TD-157).

**Почему тики, а не миллисекунды:** частота симуляции — параметр
(`TickConfig.LOGIC_HZ`). Хардкод мс разошёлся бы с ней при смене частоты.

**Мёртвая цель:** выстрел пропускается на этапе сбора пула, тайминги
остальных НЕ сдвигаются.

**Kill credit:** пишется в момент применения урона (`shooterId` =
реальный стрелок), проверка `wasAlive && !isAlive` не даёт двойного кредита.

## 7. Пробелы в тестах

> **Обновлено 2026-10-25.** `:combat-engine` — **42 теста в шести файлах**:
> `CombatEngineResolveFireTest` (9), `WeaponTargetsTest` (9), `VolleyTimelineTest` (7),
> `DamageOverTimeTaskTest` (7), `CombatTickTaskTest` (6), `CombatRepairIntegrationTest` (4).

| Что | Тестов |
|---|---|
| `:combat-engine` | **6 файлов, 42 теста** (было 0) |
| `:combat-model` | 13 файлов, но **все про NPC AI** (`NpcBrainTest`, `PursueConsiderationTest`, `TradeAndFleeConsiderationTest`, `ReservationTest`, и т.д.) |
| `CombatState` / `CombatPlan` / `CombatPhase` | 0 (нет собственных тестов) |
| `CombatEngine.resolveFire` | **9** — урон, одно событие на выстрел, порядок, range, initiative |
| `WeaponTargets` (пер-оружийное наведение) | **9** — разные цели, откат на общую, мёртвая цель, своя дальность |
| Фазовая машина `WorldPhase` | **11** (в `:slices-session`) |
| `CombatEngine.tick` | ✅ **ЗАКРЫТО 2026-10-24** — покрыто `CombatTickTaskTest` (4 теста) + `CombatRepairIntegrationTest` (4 теста). Регенерация через RepairDroidTask, retarget + автопилот — через CombatTickTask. |
| `HitRoll` | **9** (2026-10-27) — детерминированный шанс попадания по `WeaponSpec.accuracy` |
| `AutoRetarget` | **5** (2026-10-27) — перенаведение на ближайшего живого врага |
| Энергия модулей в бою | `WeaponEnergyResolverTest` + `ModuleEnergyAllocationTest` — 46 тестов на механику |

**Боёвка больше не содержит белых пятен.** Открыт только effect-слой
(PIERCE/SPLASH/CHAIN/AURA) — §7, и он в бэклоге, а не в списке багов.

## 8. Рекомендация к порядку работ

0. ~~**Фикс `ModuleWeaponResolver` (TD-154) + тест.**~~ ✅ **ЗАКРЫТО 2026-10-21.**
   Резолвер читает обе модели ссылки; `ModuleWeaponResolverTest` (8 тестов)
   покрывает legacy `moduleId`, `moduleInstanceId`, отсутствие резолвера,
   неизвестный инстанс, не-оружие, пустые/закрытые слоты, смешанный лоадаут.
1. **Инвентарные шаги 0–2** — см. [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md).
    шаг 0 ✅, шаг 2 ✅; шаг 1 — 2–2.5 дня (миграция Recomputer + 33 JSON).
2. **Не делить `:combat-model`.** `CombatState` используется в 56 местах
   трёх модулей — это сквозная инфраструктура сессии, а не «боевая модель».
   Разделение даст риск без выгоды (TD-152).
3. ~~**Тест-якорь на `resolveFire`**~~ ✅ **ЗАКРЫТО 2026-10-21** — `CombatEngineResolveFireTest`.
   Тест сразу поймал §5 (двойная публикация `WeaponFiredEvent`) — дефект исправлен,
   регрессия защищена. Следующий непокрытый участок — `CombatEngine.tick`.
4. ~~**20.0** — вход в бой + фазовая машина `IDLE → PLANNING → RESOLVING` (TD-156).~~
   ✅ **ЗАКРЫТО 2026-10-23.** Фазовая машина реализована в `SystemSession`,
   13 переходов `WorldPhase`, 11 тестов. Кнопки вступления в бой нет по замыслу:
   первый выстрел начинает бой (SR2-модель, см. §1a).
5. ~~**20.2 (энергия)**~~ ✅ **ЗАКРЫТО 2026-10-23.** `Slot.enabled` +
   `energyAllocation` (0–200%), `ModuleBlueprint.wearRate`, износ при форсаже,
   `ModulesWorn` → `Inventory.wear`. `resolveFire` переделывать не пришлось —
   принцип Resolve-then-render соблюдён, см. §11.
6. ~~**Тест-якорь на `resolveFire`**~~ ✅ **ЗАКРЫТО 2026-10-21** — `CombatEngineResolveFireTest`.
    Тест сразу поймал §5 (двойная публикация `WeaponFiredEvent`) — дефект исправлен,
    регрессия защищена. Следующий непокрытый участок — `CombatEngine.tick`.
7. ~~**Тесты на `CombatEngine.tick`**~~ ✅ **ЗАКРЫТО 2026-10-24** — `CombatTickTaskTest` (4) + `CombatRepairIntegrationTest` (4).
    Регенерация через RepairDroidTask, retarget+автопилот — через CombatTickTask.
8. Только потом **20.6 (Plan/Resolution)** и **20.3 (повреждения модулей)**:
    `hp` модулей пока не влияет на бой (только `durability = 0` = сломан).

## 9. Разрыв между дизайном и кодом — главный риск

`TD-20-design.md` (332 строки) описывает систему, которой в коде **нет**.
Оценки в `ROADMAP.md` (§ блок B — «2–3 недели») исходят из того, что бой «почти есть».

Фактическая оценка по этой карте: **3.5–5 недель** на MVP боя.

Причина расхождения — не темп, а отсутствие кода. Документы описывают намерение.

## 10. Зависимость боя от системы модулей

> **Роль документа (ревизия согласования 2026-10-21):** COMBAT-ROADMAP — **источник правды
> по бою**. Он задаёт порядок 20.x и фазовой машины; остальные роадмапы под него
> подстраиваются:
> [`INVENTORY-ROADMAP.md`](INVENTORY-ROADMAP.md) — подчинён (шаги 0–2 — наша предпосылка,
> шаг 4 ставится отсюда); [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md) — независим (квесты идут в `questStats`);
> [`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) — подчинён (агрегат боя считается тем же
> расчётом статов, фазовая машина в агрегате не участвует).
>
> **Срез 1.0:** [`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3. В 1.0 входят шаги 0–4 из §8 ниже
> (тест-якорь, фазовая машина, 20.2/20.3/20.6); 20.4 (overdrive) и 20.5 (расширенный AI) —
> только если playtest покажет, что бой плоский без них.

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
  → шаг 4 INVENTORY-ROADMAP (эффекты, TD-108a)   ← после 20.3, не раньше
```

**Что идёт параллельно и не блокирует бой:** фазы 0–6 [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md)
(квесты живут в `questStats`, EventBus — только UI-нотификации) и Фазы 0–1.1
[`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md) (LOD без агрегатного боя).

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
6. **Износ модулей тикает МЕЖДУ боями, не в бою.** Бой — чистая функция
    `state → resolveFire → List<Shot>`. Любая мутация (износ, регенерация hull — TD-161)
    вне `resolveFire`, иначе ломается детерминизм, реплей, host-authoritative сеть.

**Чего НЕ делать:** не заменять `resolveFire` на инкрементальный расчёт
по тикам и не выносить урон в глобальный `SystemState.tick`. Это ломает
детерминизм seeded RNG (`turnNumber, actorId, weaponId, targetId`)
и повторяемость реплеев (`TD-6-design.md` §7.4).
