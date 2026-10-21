# INVENTORY-ROADMAP — от слотов к WC3-герою (аудит 2026-10-18)

> Назначение: пошаговый план превращения текущей системы слотов/модулей в героя
> в духе Warcraft 3, где **корабль = герой, слоты = панель предметов, модуль = предмет**.
>
> Документ создан по итогам чтения кода, не по памяти о планах.
> Метод: чтение `ShipInstance`, `Slot`, `SlotType`, `SlotDef`, `ModuleBlueprint`,
> `WeaponSpec`, `ShipStatsRecomputer`, `ModuleWeaponResolver`, `Inventory`,
> `ItemInstance`, `ItemResolver`, `HullBlueprint`, и контента `content/modules/*.json`,
> `content/hulls/*.json`.
>
> Связанные документы: [`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md) (аудит боя),
> [`ROADMAP.md`](ROADMAP.md) (общий план).

> **Роль документа (ревизия согласования 2026-10-21):** INVENTORY-ROADMAP **подчинён бою
> и активности**. Он не назначает порядок блоков и не может блокировать квесты.
>
> | С кем | Правило |
> |---|---|
> | **Бой** ([`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md)) | Шаги 0–2 — предпосылка боя (без единого расчёта статов бой слепой). Шаг 4 (эффекты) — общий с боем, ставится по `COMBAT-ROADMAP`, а не по этому файлу |
> | **Активити** ([`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md)) | **Ни один шаг отсюда не блокирует квесты.** Фаза 4a активности работает на `questStats` + read-only `PlayerEngine.inventory`; только Фаза 7 (`GRANT_SHIP_MODULE`) ждёт шаг 2 — и то частично |
> | **Living World** ([`LIVING-WORLD-ROADMAP.md`](LIVING-WORLD-ROADMAP.md)) | Агрегатный бой мира читает тот же расчёт статов из шага 1; своих статов мир не вводит |
>
> Правило владения: поля/операции слотов и статов живут **только здесь**.
> `MarketOffer`/`condition` — в блоке C [`ROADMAP.md`](ROADMAP.md). Живой мир — в `:world-*`.



## 1. Целевая модель

| WC3 | OnCraft | Статус |
|---|---|---|
| Герой | `ShipInstance` | Есть |
| 6 слотов предметов | `ShipInstance.slots: List<Slot>` + `HullBlueprint.providesSlots` | **Есть** (7–9 слотов на корпус) |
| Предмет в слоте | `Slot.moduleId` (шаблон) / `Slot.moduleInstanceId` (экземпляр) | **Есть** |
| Предмет даёт статы | `ModuleBlueprint.stats: Map<String, Int>` | **Есть, но без типа модификатора** |
| Инвентарь героя | `PlayerState.inventory: Inventory` | **Есть, но общий, не на корабль** |
| Ауры / баффы от предметов | — | **Нет** (`TD-108a` не реализован) |
| Способности Q/W/E/R | — | **Нет** |
| Уровни / XP героя | — | **Нет** |

Ключевое отличие от WC3, которое надо принять осознанно:
слоты **привязаны к корпусу** (`HullBlueprint.providesSlots`), а не к герою.
`hull_mk1` даёт 7 слотов, `hull_freighter_mk2` — 9, `hull_courier_mk1` — 6.
То есть «панель предметов» меняется вместе с корпусом — это SR2-модель, не WC3.
Это **не баг**, но при дизайне UI надо помнить: панель динамическая.

## 2. Что уже есть (подтверждено по коду)

| Слой | Файл | Состояние |
|---|---|---|
| Слот с состоянием | `entity-model/.../Slot.kt` | `type`, `index`, `x`, `y`, `size`, `locked`, `unlockCost`, `moduleId`, `moduleInstanceId`; методы `withModule`, `withModuleInstance`, `cleared` |
| Определение слота (шаблон) | `entity-model/.../SlotDef.kt` | `type`, `index`, `x`, `y` — без состояния |
| Типы слотов | `entity-model/.../SlotType.kt` | 12 типов: `WEAPON`, `SHIELD`, `ENGINE`, `REACTOR`, `CARGO`, `SPECIAL`, `HULL`, `SHIELD_SPECIAL`, `FUEL`, `SCANNER`, `LOCATOR`, `UTILITY` |
| Сетка слотов из корпуса | `blueprint-model/.../HullBlueprint.kt` | `providesSlots: List<SlotDef>`, `baseHullHp`, `baseMass`, `maxMass`, `allowOverload` |
| Генерация слотов | `slices-session/.../ShipStatsRecomputer.generateSlotsFromHull` | Переносит модули по совпадению типа, остальные теряются |
| Пересчёт статов | `slices-session/.../ShipStatsRecomputer.recompute` | База из `ShipTemplate` (защита от двойного счёта), суммы по типам модулей |
| Диминишинг стаков | `ShipStatsRecomputer.kt:83–114` | `v * 0.5^(i-1)` для `SHIELD_SPECIAL`, `LOCATOR`, `SCANNER`, `UTILITY` |
| Инвентарь | `inventory-model/.../Inventory.kt` | Immutable `Map<instanceId, ItemInstance>`, `add`/`remove`/`reduceInstance`/`removeByTemplate` |
| Экземпляр предмета | `item-model/.../ItemInstance.kt` | `instanceId`, `templateId`, `customName`, `count`, `customStats`, `durability` |
| Слияние статов предмета | `item-model/.../ItemResolver.kt` | `mergedStats = template.stats + customStats` (customStats перекрывают) |
| Резолвер оружия | `slices-session/.../ModuleWeaponResolver.kt` | Обе модели ссылки (TD-154, в работе — см. §3.1) |
| Контент модулей | `content/modules/*.json` | 33 файла: laser/missile/shield/shield_special/engine/fuel_tank/hull/locator/scanner/repair_droid/cargo_grabber, по 3 тира |
| Контент корпусов | `content/hulls/*.json` | 5 файлов (`hull_mk1..3`, `hull_courier_mk1`, `hull_freighter_mk2`) |

## 3. Разрывы

### 3.1. Оружие из инвентаря — ✅ **ЗАКРЫТО 2026-10-21**

`ModuleWeaponResolver.kt` изначально читал только `slot.moduleId`, а слот из
инвентаря хранит `moduleInstanceId` (TD-52 Ф2c). Оружие, установленное из
инвентаря, в бою не стреляло.

Статус: фикс TD-154 + приёмка выполнены. `ModuleWeaponResolverTest` — 8 тестов,
зелёные. См. шаг 0 в §4.
`ModuleWeaponResolver.kt` изначально читал только `slot.moduleId`, а слот из
инвентаря хранит `moduleInstanceId` (TD-52 Ф2c). Оружие, установленное из
инвентаря, в бою не стреляло.

Статус: в рабочем дереве уже есть незакоммиченная правка (TD-154) —
конструктор получил второй параметр `instanceTemplateId: ((String) -> String?)?`,
`SessionSlices.kt:170–180` передаёт резолвер `instanceId → templateId` через
`playerEngine.current().inventory.find(instanceId)?.templateId`.
**Теста на это нет.** Приёмка шага 0 — именно тест, а не код.

### 3.2. Два источника истины для статов
`ShipStatsRecomputer` пишет результаты **полями** `ShipInstance`:
`speed`, `accel`, `turn`, `maxFuel`, `maxHullHp`, `maxShieldHp`,
`interactionRadius`, `scannerPercent`, `grabRadius`, `pullSpeed`, `mass`, `maxMass`.

При этом `damageReduction` и `repairRate` живут в **`ShipInstance.stats: Map<String, Int>`**:
- `ShipInstance.takeDamage` читает `stats["damageReduction"]` (строка 44);
- `CombatEngine.tick` читает `ship.stats["repairRate"]` (строка 70).

То есть часть бонусов — поля, часть — мапа. Для WC3-героя это ломается:
«+2 к скорости» от предмета должно складываться с базой, а `speed` — поле,
перезаписываемое целиком.

### 3.3. `Map<String, Int>` без типа модификатора
`ModuleBlueprint.stats` — плоская мапа. Нет `ADD` / `PERCENT` / `OVERRIDE`.
Специфика реализована руками в `Recomputer`: каждый тип с диминишингом
(`SHIELD_SPECIAL`, `LOCATOR`, `SCANNER`, `UTILITY`) — отдельный блок кода
с `sortedDescending()` + `0.5.pow(i)`. Новый тип с диминишингом = новый блок.

`ItemResolver.mergedStats` использует **override**-семантику
(`base + customStats`, где customStats перекрывают), а `Recomputer` — **сумму**.
Два разных правила сложения в одном конвейере.

### 3.4. Поля-призраки
Объявлены в моделях, не используются нигде:

| Поле | Файл | Где должно работать |
|---|---|---|
| `WeaponSpec.fireRate` | `blueprint-model/.../WeaponSpec.kt:25` | `resolveFire` — сейчас 1 выстрел на оружие |
| `WeaponSpec.projectileSpeed` | `:27` | визуал снаряда |
| `WeaponSpec.autoRetarget` | `:29` | `resolveFire` при смерти цели |
| `WeaponSpec.critSystemBias` | `:28` | выбор модуля-цели (`TD-20.4`) |
| `WeaponSpec.overdriveEffect` | `:30` | `TD-20.3` перегрев |
| `ModuleBlueprint.energyCost` | `blueprint-model/.../ModuleBlueprint.kt:32` | `TD-20.2` энергия |
| `ModuleBlueprint.hp` | `:31` | `TD-20.4` повреждения модулей |

Все объявлены в контенте (`content/modules/laser_mk1.json`: `energyCost: 3`,
`fireRate: 1`, `critSystemBias: 0.0`, `autoRetarget: false`) — и ни одно не читается.

### 3.5. Строковые ключи вместо `StatId`
`ShipInstance`, `ShipStatsRecomputer`, `CombatEngine` обращаются к
`stats["repairRate"]`, `stats["damageReduction"]`, `stats["speed"]`.
Опечатка даёт молчаливый 0. Типизированный `StatId` существует
(`stat-model/.../StatId.kt`), но модули его не используют.

### 3.6. Операции над слотами живут в UI — ✅ ЗАКРЫТ
`install` / `uninstall` / `swap` / `move` / `unlock` / `removeHull` / `installHull`
вынесены в `ShipLoadoutService` (срезы шага 2). UI-callback'и в `Main.kt`
теперь только читают состояние движка и вызывают сервис.

### 3.7. Инвентарь общий, не на корабль
`PlayerState.inventory` — один инвентарь на игрока. В WC3 у героя свой.
Если предметы должны переноситься между кораблями — это работает;
если у каждого корабля свой инвентарь — нужна новая модель.

### 3.8. Потеря модулей при смене корпуса — ✅ ЗАКРЫТ
`recomputeWithOverflow` возвращает пару (корабль, список потерявших место
модуль-ids). `ShipLoadoutService.removeHull` / `installHull` / `syncSlotsToHull`
кладут их в инвентарь вместо потери. Модуль при этом остаётся на своём
индексе — он не съезжает в свободный слот.

## 4. Шаги

### Шаг 0 — Приёмка фикса `ModuleWeaponResolver` (TD-154) — ✅ ЗАКРЫТ 2026-10-21

**Сделано:** `slices-session/src/test/kotlin/org/oncraft/app/combat/ModuleWeaponResolverTest.kt`,
8 тестов, все зелёные. Код `.kt` не менялся — правка TD-154 подтверждена тестом.

Покрытые случаи (больше, чем минимально требовалось):
- оружие через `moduleId` (legacy) и через `moduleInstanceId` — оба попадают в `weaponsFor`;
- `moduleInstanceId` без резолвера инстансов → слот пропускается, не падает;
- неизвестный инстанс / инстанс на несуществующий blueprint → пропуск;
- не-оружие в слоте (`shield`) → не попадает в список;
- пустые и заблокированные слоты → пропуск;
- смешанный лоадаут: `slotIndex` и статы каждого оружия из своего blueprint;
- `moduleId` в результате — это templateId, а не instanceId.

**Критерий готовности:** выполнен — `:slices-session:test` зелёный, полный
`./gradlew test` — 1338 тестов, 0 падений.

**Блокеры:** нет.


---

### Шаг 1 — Единый расчёт статов (`ShipStats` aggregate) — 🟡 В РАБОТЕ (срез 1 сделан 2026-10-21)

> **Что уже есть (не ломает старый путь):**
> - `stat-model/.../StatModifier.kt` — `StatModifier` + `StatOp` (ADD/PERCENT/OVERRIDE).
> - `ModuleBlueprint.modifiers: List<StatModifier>` — новое поле с дефолтом, JSON обратно совместим.
> - `slices-session/.../ShipStatsCalculator.kt` — новый конвейер рядом со старым:
>   `collectModifiers` → `resolve` (ADD → PERCENT → OVERRIDE) → `ShipDerivedStats`.
>   Диминишинг вынесен в `sumWithDiminishing`, энергия и масса считаются тем же конвейером.
> - `ShipStatsCalculatorTest` — 13 тестов, включая паритет с `ShipStatsRecomputer`.
> - `:blueprint-model` теперь зависит от `:stat-model` (тот зависит только от Jackson — цикла нет).
>
> **Что осталось (это и есть большая часть шага):**
> - перевести `ShipStatsRecomputer` на `ShipStatsCalculator` или удалить его;
> - миграция 33 `content/modules/*.json` на `modifiers` там, где нужен PERCENT/OVERRIDE;
> - миграция сейвов (`ShipInstance` перестаёт хранить производные поля).

**Цель шага (полная):** свести «поля + мапа» к одному слою и ввести тип модификатора.
- новый тип `StatModifier(sourceId, target: StatId, op: ADD|PERCENT|OVERRIDE, value)`;
- `ModuleBlueprint.stats: Map<String, Int>` → `stats: List<StatModifierSpec>`
  (с обратной совместимостью: `Map` читается как `ADD`);
- единая функция `ShipStatsCalculator.calculate(template, hull, installedModules): ShipDerivedStats`,
  где `ShipDerivedStats` — **не** `ShipInstance`, а отдельный value-объект;
- `ShipInstance` хранит только «сырые» текущие значения (`hullHp`, `shieldHp`, `fuel`),
  производные — вычисляются, а не перезаписываются полями.

**Файлы:** `blueprint-model/.../ModuleBlueprint.kt`, новый
`stat-model/.../StatModifier*.kt` (или `entity-model`), `slices-session/.../ShipStatsRecomputer.kt`,
`ship-model/.../ShipInstance.kt`, `content/modules/*.json` (33 файла, миграция статов).

**Оценка:** 4–6 дней.

> **⚠️ Кто владеет сроком (2026-10-21).** Этот документ — **единственный источник срока шага**.
> В `ROADMAP.md` и `LIVING-WORLD-ROADMAP.md` шаги 0–1 суммарно указаны как 1–1.2 недели —
> это **устаревшая оценка сверху**; она сюда не переносится. Считать по таблице ниже:
> шаг 0 = 1–2 ч, шаг 1 = 4–6 дней, шаг 2 = 2–3 дня.
> Таблицы оценок в других документах обязаны ссылаться сюда, а не пересчитывать.


**Критерий готовности:**
- `ShipInstance` больше не содержит вычисляемых полей-дублей (или они помечены `@JsonIgnore` и заполняются только калькулятором);
- `stats["damageReduction"]` и поля `speed/maxHullHp/…` считаются из одного источника;
- миграция сейвов: старый сейв читается, новый пишется;
- все 1308 тестов зелёные.

**Блокеры:** нет. Шаг не зависит от боя.

---

### Шаг 2 — Доменные операции над слотами — ✅ ЗАКРЫТ (2026-10-21)

> **Сделано:** `ShipLoadoutService` (`install`, `uninstall`, `swap`, `moveModule`,
> `unlockSlot`, `removeHull`, `installHull`, `recomputeShip`) + тесты.
> Все пять UI-callback'ов в `Main.kt` переведены на сервис: `Main.kt` больше не вызывает
> `ShipStatsRecomputer` напрямую и потерял ~150 строк дублированной логики.
>
> **§3.8 ЗАКРЫТ:** `recomputeWithOverflow` возвращает модули, которым не хватило
> места в новой сетке, и вызывающий код кладёт их в инвентарь.
>
> **Корпус — слот в центре** (`SlotType.HULL`). Пока он есть, он всегда «установлен»
> и виден в центральном гексе. Снять его можно только на станции/планете/луне
> (`LoadoutRules.canChangeHull`), при этом все модули со слотов возвращаются
> в инвентарь, а статы обнуляются. Модули же меняются где угодно, включая космос.
>
> **Реактор** — такой же обычный модуль, как оружие или щит: `reactor_mk1..3`,
> тип `REACTOR`, продаётся на рынке, снимается и ставится наравне с остальными.
> Даёт `energyCapacity`; модули тратят `energyCost` за такт. Сумма трат больше
> ёмкости — лоадаут невалиден (`LoadoutRules.energyBlockReason`).

**Цель шага:** вынести `install/uninstall/swap/move` из `Main.kt` в домен — выполнено.
- `ShipInstance.install(instanceId, slotIndex, moduleRegistry, inventory): Result<Pair<ShipInstance, Inventory>>`;
- `uninstall(slotIndex): Pair<ShipInstance, Inventory>` — модуль возвращается в инвентарь;
- `swapModules(slotA, slotB)`;
- обработка «модули не поместились при смене корпуса» → возврат в инвентарь (закрывает §3.8).

**Файлы:** `ship-model/.../ShipInstance.kt` (или новый `ship-engine`),
`ui-desktop/.../Main.kt` (callbacks становятся тонкими),
`slices-session/.../ShipStatsRecomputer.kt`.

**Оценка:** 2–3 дня.

**Критерий готовности:** ни один UI-callback не содержит бизнес-логики;
тесты на все четыре операции + тест на потерю модулей при смене корпуса.

**Блокеры:** шаг 1 (без единого расчёта статов операции будут дёргать `Recomputer` вручную).

---

### Шаг 3 — Инвентарь на корабль *(опционально, зависит от дизайна)*

**Что делаем:** решить, нужен ли инвентарь per-ship.
- Если **нет** — шаг пропускается, документируется решение.
- Если **да** — `ShipInstance.inventoryId` + `PlayerState.inventories: Map<String, Inventory>`,
  миграция сейвов.

**Файлы:** `player-model/.../PlayerState.kt`, `ship-model/.../ShipInstance.kt`,
`save-model`, миграции.

**Оценка:** 3–4 дня (если делать).

**Критерий готовности:** старые сейвы читаются; UI показывает инвентарь активного корабля.

**Блокеры:** шаг 2.

---

### Шаг 4 — Effect-слой (`TD-108a` + `TD-108b` + `TD-108c`)

**Что делаем:** реализовать 396 строк дизайна, которых нет в коде.
- `EffectSpec(id, mode: FLAT|STACKING|REPLACE, durationTurns, magnitude, maxStacks)`;
- `ActiveEffect(effectId, sourceShipId, sourceModuleId, remainingTurns, magnitude, stackLevel)`;
- `CombatState.statuses: Map<ShipId, List<ActiveEffect>>`;
- тик длительности, порядок разрешения (FLAT → PERCENT → OVERRIDE), одновременность.

**Файлы:** `combat-model` (новые классы), `combat-engine/.../CombatEngine.kt`,
`content/modules/*.json` (поле `appliesEffects`).

**Оценка:** 2–3 недели.

**Критерий готовности:** модуль с `appliesEffects` накладывает бафф, бафф тикает,
бафф влияет на урон/защиту; тесты на стаки и на порядок разрешения.

**Блокеры:** шаги 1 и 2. Без единого расчёта статов эффекты некуда применять.

---

### Шаг 5 — Способности Q/W/E/R

**Что делаем:** `Ability` (id, мана, cooldown, каст-тайм, цель), `ActiveAbilityState`,
тик cooldown'ов, валидация каста, AI-использование.

**Файлы:** новые `ability-model` / `ability-engine` (или внутри `combat-model`),
`combat-engine`, `ui-desktop`.

**Оценка:** 3–4 недели.

**Критерий готовности:** способность кастуется, уходит в cooldown, тратит энергию,
AI умеет её использовать.

**Блокеры:** шаг 4 (способности — это частный случай эффектов).

---

### Сводка оценок

| Комбинация | Что получаешь | Срок |
|---|---|---|
| Шаги 0–2 | Герой без способностей: предметы дают цифры, панель работает | **1–1.5 недели** |
| Шаги 0–4 | + ауры/баффы/стаки = «герой WC3 без кнопок» | **4–5 недель** |
| Шаги 0–5 | Полный WC3-герой | **8–10 недель** |

> **Порядок и гейты (согласовано 2026-10-21):**
> - Шаги 0–2 идут первыми и разблокируют бой ([`COMBAT-ROADMAP.md`](COMBAT-ROADMAP.md) §10).
> - Шаг 4 (эффекты) ставится по боевому роадмапу — он не может идти раньше фазовой машины
>   и тест-якоря `resolveFire`.
> - Шаг 3 (инвентарь на корабль) — опционален и не блокирует ни квесты, ни мир.
> - Квестовые фазы [`ACTIVITY-ROADMAP.md`](ACTIVITY-ROADMAP.md) 0–6 идут параллельно шагам 0–2
>   и не ждут этого документа.

> **Срез 1.0 ([`RELEASE-SCOPE.md`](RELEASE-SCOPE.md) §3):**
> - **В 1.0 входят шаги 0–2** (≈1–1.5 недели) — они нужны Playable Slice.
> - **Шаг 3** — не в 1.0 (опционален по собственному тексту).
> - **Шаг 4** (эффекты) — не в 1.0: не блокирует критерии §1.1 RELEASE-SCOPE.
> - **Шаг 5** (способности Q/W/E/R) — не в 1.0 и **не в ближайших планах**:
>   MOBA-логика в космосиме с автопилотом и фазовым боем перегружает бой, а не углубляет.



## 5. Чего НЕ делать

1. **Не вводить третий слой статов.** Сейчас их два (поля + `stats`).
   Добавление «мапы для модификаторов» сверху, без шага 1, даст три —
   тот же паттерн, что был с `questStats` (значение пишется в одном слое,
   клампится в другом, читается третьим).

2. **Не переносить NPC AI из `:combat-model`.** См. `COMBAT-ROADMAP.md` §8 / TD-152:
   `CombatState` используется в 56 местах трёх модулей. Разделение — риск без выгоды.

3. **Не начинать способности раньше эффектов.** Способность — это эффект
   с ценой и cooldown. Без `ActiveEffect` способности придётся писать дважды.

4. **Не делать панель предметов фиксированной на 6 слотов.**
   Пanelь зависит от корпуса (`providesSlots`: 6 у courier, 7 у mk1, 9 у freighter).
   Жёсткие 6 слотов сломают `hull_freighter_mk2`.

5. **Не смешивать `ItemResolver.mergedStats` (override) и `Recomputer` (сумма).**
   Один конвейер — одно правило сложения. Решается в шаге 1.

## 6. Открытые вопросы

- `Slot.size: Float` (TD-52, множитель гекса) нигде не используется в логике — только визуал?
  Нужно подтвердить, иначе это шестое поле-призрак.
- `SlotType.CARGO` даёт слоты, но `cargoCapacity` считается как `newMaxHull`
  (`ShipStatsRecomputer.kt:180`: правило «100 hull = 100 тонн»).
  Слоты CARGO при этом ни на что не влияют — проверить.
- `HullBlueprint.basePrice: Int` не используется в экономике (не проверялось глубоко).
