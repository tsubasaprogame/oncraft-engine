# OnCraft — AI Context (2026-09-23, v5.1)

> Скидывать первым сообщением в новой сессии.
> Обновлён: TD-15 (полностью), TD-18 L1+L4, TD-4 (95%), :space-model,
> :grid-model удалён, 6 систем пересобраны, AI Profile, combat tick 3s.

## TL;DR

- **Проект:** OnCraft — космическая RPG в духе Space Rangers 2 + LLM + кооп.
- **Путь:** `C:\Users\User\IdeaProjects\oncraft`
- **Стек:** Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, Compose Desktop 1.7.3
- **Терминал:** PowerShell 5.1, UTF-8 через `chcp 65001`
- **Состояние:** 45 модулей, 900+ тестов, играбельный CLI + GUI, 6 систем
- **Фазы:** 0 ✅, 1 ✅, 2 ✅, 3 ⚪ (Бой — следующий)
- **Закрыто:** TD-6a, Фаза A, TD-15 (100%), TD-27, TD-18 L1+L4, TD-4 (95%)
- **Следующее:** TD-5 → TD-8 → TD-19 → TD-20 (бой)
- **Три слоя:** алгоритм (код) / профиль (data) / контент (data). См. §2.0.
- **Ядро проекта:** модульность всего. Любой элемент — blueprint. Собери что хочешь быстро.
- **Позиционирование:** «Space Rangers 2 + кооп». Не MMO. Платформа, не игра.
- **Особенность:** GigaCode ошибается → проверять Get-Content.

---

## 1. ЧТО РАБОТАЕТ

**Ядро:** квесты (.qm/.qmm), формулы, i18n EN+RU, галактика (6 систем), NPC, blueprint'ы (11), миссии (4), диалоги, player state, save/load (format v1), EventBus (18+ типов).

**Орбиты и луны:** детерминированы от tick, `positionAt(tick)`, landing end-to-end, breadcrumb с луной.

**Flight:** векторный автопилот, lead pursuit, render interpolation, `canLand` + проверка дистанции, `safeSpeed`.

**Tick/FPS (TD-15 ✅):**
- `TickConfig` (30 Hz logic / 60 FPS render).
- `TickAccumulator` — чистая функция step(gameSpeed), персистится в `rememberUpdatedState`.
- `PausePolicy` enum в :tick-model.
- HUD: кнопки скорости + Pause/Resume.
- 10 юнит-тестов на accumulator.

**Content validation (TD-18 L1+L4 ✅):**
- Модуль `:content-validator`.
- `ContentSnapshot`, `ValidationIssue`, `ValidationReport`, `Severity`, `FixHint`, `FixAction`.
- Валидаторы: `MissionValidator`, `BlueprintValidator`, `FactionValidator`, `DuplicateIdValidator`.
- Интеграция в `AppContext`: fail-safe, skip битого, warning в stderr.
- `PlayerState.brokenRefs` — save не вайпается, только помечается.

**Единая модель (TD-4 95% ✅):**
- Модуль `:space-model` — единая модель системы.
- `StarSystem` (объединённый: id, name, description, starClass, galaxyCoordinates, width, height, planets, jumpPoints, stations, asteroidFields).
- `Planet` (id, name, type, description, population, coordinates, radius, orbit, facilities, moons).
- `Moon` (id, name, type, description, population, radius, orbit, facilities).
- `CelestialBody` — интерфейс для Planet + Moon.
- `Orbit`, `GridNavigator`, `JumpPoint`, `StationLocation`, `AsteroidField`.
- `Facility`, `FacilityType`, `PlanetType` (LAVA, ROCKY, DESERT, ICE, OCEAN, GAS_GIANT, HABITABLE, MOON).
- `GalaxyCoordinates` (Double).
- `StarSystemValidator`.

**6 систем пересобраны** (единый JSON):
- **Sol** (G) — Earth, Mars, Jupiter. Hab, hub.
- **Alpha Centauri** (G) — alpha_cen_ii (HABITABLE + moon), alpha_cen_iii (DESERT).
- **Sirius** (A) — sirius_i (LAVA), sirius_ii (DESERT), sirius_iii (ROCKY). Промзона.
- **Tau Ceti** (K) — tc1 (OCEAN), tc2 (ROCKY + 2 луны), tc3 (GAS_GIANT). Тихая окраина.
- **Ironhold** (K) — 3 планеты + moon + outpost. Торговый хаб.
- **Blackwater** (M) — bw_station, bw_ice, bw_ruin. Заброшенная.

**`:grid-model` удалён.** Всё через `:space-model`.

**GUI:** GalaxyMap, SystemMap, PlanetScreen, FacilityScreen, DialogueScreen, Quest*, MissionScreen. HUD с кнопками скорости + Pause. Auto-approach, session cache.

**CLI:** все команды, только ASCII. `QuestCli.kt: 1480`. Хендлеры: FlightHandler, GalaxyHandler, top-level GalaxyLoader, SystemStateView.

**CLI = отладка. GUI = игра.**

---

## 2. КЛЮЧЕВЫЕ АРХИТЕКТУРНЫЕ РЕШЕНИЯ

### 2.0 Определение проекта и три слоя

**Модульность всего. Редактируемый UI поверх. Собери что хочешь быстро.**

**Три слоя:**

| Слой | Что | Кто меняет |
|---|---|---|
| **Алгоритм** | Как работает: pathfinding, target selection, combat math, physics | Только я (код) |
| **Профиль** | Параметры: aggression, accuracy, weights, threshold | Моддер / я (JSON) |
| **Контент** | Кто есть кто: какой NPC, какая система | Моддер / я (JSON) |

**Правило:** поведение — код. Параметры поведения — профиль. Объекты — контент.

**Каждый элемент — blueprint:**
галактика, системы, планеты, луны, базы, корабли, корпуса,
модули, оружие, артефакты, скиллы, персонажи, AI профили, UI.

**Fallback chain:** `custom → standard → default[type] → crash`.

**Граница:** ядро (код) — обёртка (blueprint). Игрок/мододел меняет вид, не механику.

**Модель:** Minecraft / Skyrim / Factorio / RimWorld.

**Правило трёх:** паттерн появился 3 раза → data-driven.

### 2.1 Мини-полигон: Sol + 3-4 системы

**Sol — vertical slice.** Эталон. Reference для мододелов.

**Мини-полигон (4 системы):** Sol, Alpha Centauri, Sirius, Ironhold.

**Зачем не одна:** топливо, экономика, квесты с перелётами, фракции, мировые события.

**Когда:** Sol полируется параллельно с TD-8/19/20. Расширение — после проверки формул.

### 2.x Blueprint taxonomy — три уровня

1. **Content blueprint** (`content.blueprint`) — Ship/Module/Weapon/SystemBlueprint, AiProfile. Immutable.
2. **Asset blueprint** (`asset.blueprint`) — AssetRef { custom, fallback }.
3. **UI blueprint** (`ui.blueprint`) — ScreenBlueprint. Fallback → hardcoded Compose.

**Fallback chain per-asset:** `custom → standard → default[type] → crash`.

**Blueprint stateless. Save stateful.** Исключение: миссии — stateful.

**Blueprint — конструктор, не framework.** Проверка UX: добавить корабль за 5 минут.

**Template ≠ instance.**

### 2.y :content-validator

- `ContentSnapshot` — snapshot ids.
- `ValidationIssue` / `ValidationReport` / `Severity` / `FixHint` / `FixAction`.
- L1 startup: skip битого, warning в stderr.
- L4 save: `PlayerState.brokenRefs`.
- **Никогда не вайпать save. Всегда repair.**

### 2.z :space-model — единая модель системы

**Единый JSON на систему.** Никакого дублирования grid/galaxy.

**Что содержит:** StarSystem, Planet, Moon, CelestialBody, Orbit, GridNavigator, JumpPoint, StationLocation, AsteroidField, Facility, FacilityType, PlanetType, GalaxyCoordinates, StarSystemValidator.

**Координаты:**
- `Coordinates` (Int) — внутрисистемные (из :entity-model).
- `GalaxyCoordinates` (Double) — межсистемные.

**Eager-load:** `FileGalaxySource` подтягивает полные StarSystem из `content/systems/<id>.json` при загрузке. `milky_way.json` содержит только стабы (id, name, galaxyCoordinates, starClass) + routes.

**Отложено (TD-4.6):** `Galaxy.systems: Map<String, StarSystem>` → `systemIds: List<String>` (lazy для сети).

---

## 3. ПРАВИЛА ПРОЕКТА

**Общие:**
- Только ASCII в CLI и properties.
- Плейсхолдеры {0}, не %s.
- НЕ @JsonCreator в data-классах (кроме galaxy-model до TD-5).
- @get:JsonIgnore на computed getters.
- Иммутабельные состояния.
- Имена тестов — только буквы/цифры/подчёркивания.
- Не вызывать движки из Compose напрямую. Только через `ctx`.
- **1 баг = 1 коммит.**
- **Design note перед реализацией сложных TD.**
- **Recon перед сложными шагами.**

**Инструменты:**
- НЕ использовать PowerShell для `.properties` / JSON (ломает BOM/encoding).
- **`Remove-Item build` + `clean build --rerun-tasks` — только после git pull или смены build.gradle.kts.** Обычно: `gradlew :app:installDist` (3-10 сек).
- Закрыть GUI перед clean.
- **PowerShell .NET `File::ReadAllBytes` требует `Resolve-Path`.**
- **GigaCode галлюцинирует** — всегда `Get-Content` из диска.
- **НЕ трогать `core/src/main/resources/messages_*.properties`** (мёртвый store).
- Не перезаписывать файлы целиком без запроса.
- Не долбить GigaCode 5+ итераций.
- **В KDoc/комментариях НЕ использовать последовательность `/*`** — ломает парсер Kotlin.

**Быстрый цикл сборки:**
- Код изменил: `gradlew :app:installDist` (3-10 сек) или `gradlew :ui-desktop:run`.
- JSON изменил: `gradlew :app:processResources :app:installDist`.
- `:app:run` **НЕ работает** для CLI (CWD = app/), только `installDist` + `.bat`.
- `:ui-desktop:run` работает из корня.

**Архитектурные инварианты:**
- Не хардкодить tick rate — `TickConfig.LOGIC_HZ` единственный источник.
- **Не путать логику и визуал.**
- **Не выдумывать механики.**
- Не делать X/Y/Z распределение — реактор + ползунки.
- Не давать щиту энергию — щит это HP + % блок.
- **Не blueprint'ить логику** Canvas-экранов — только обёртку.
- **Ядро — код. Обёртка — blueprint. Поведение — код. Параметры — профиль.**
- Blueprint stateless. Миссии stateful.

**Кооп-инварианты:**
- **Не считать бой на клиентах** — только хост.
- **Не делать автоматических таймаутов в коопе** — хост вручную.
- Мир физический — единый, хоста.
- **Миссии per-player. Никакой сшивки.**
- **Planning: все жмут «Готов». Force-start — спец. кнопка хоста, только для аварийных случаев.**

**Продуктовые:**
- Не продавать за $5.
- Не делать DRM. Не воевать с пиратами.
- Не обещать LLM как primary hook.
- Не ломать tone — «серый космос».
- Не начинать кооп до боя.
- Не гнать контент до ядра.
- Solo-first.

---

## 4. ТЕХНИЧЕСКИЕ ДОЛГИ

### ✅ ЗАКРЫТО
TD-1b, TD-1c, TD-2, TD-3, TD-6a, TD-15 (100%), TD-16, TD-18 L1+L4, TD-27, TD-29, TD-30, TD-31, save reset v1, **TD-4.1–4.5, 4.7, 4.8**.

### 🟠 В РАБОТЕ / ОСТАТКИ

**TD-4.6:** `Galaxy.systems: Map` → `systemIds: List` (lazy для сети). Отложено. 2-3 ч. Не блокер до TD-35.

**TD-18 (остаток 25%):**
- 18.5c DialogueValidator (1 диалог, не горит).
- L2 Pre-generation (Фаза F).
- L3 Runtime fallback (ContentResolver).
- 3-4 часа.

### 🔴 КРИТИЧНО ДО БОЯ

**TD-8: Корабли как data-driven система.**
- `ShipBlueprint`: id, name, image { custom, fallback }, slots, baseHp, baseMass, holdCapacity.
- `ModuleBlueprint`: type, tier, stats, slotCompatibility.
- `Loadout`: save = JSON.
- **Hangar:** много корпусов, летает на одном (`Player.activeShipId`).
- **Late-game = большие корпуса.**
- 3-4 дня, 🟡.

**TD-19: Data-driven оружие.**
`WeaponBlueprint`: damage, range, fireRate, energyCost (per weapon), projectileSpeed, initiative, critSystemBias, autoRetarget, overdriveEffect.
1-2 дня, 🟢.

**TD-20: Combat engine.**
7 подшагов (§7.15). MVP: 4-5 недель.
MVP-scope + сетевой контракт (§7.12, §7.13). AiProfile (§7.14).

**TD-20.1: Combat deep-repair + артефакты.**
Регенератор, робот, артефакты, инерция, коллизии, пресеты.
2-3 недели, 🟢.

### 🟠 АРХИТЕКТУРНЫЙ ДОЛГ

- **TD-5:** @JsonCreator в galaxy-model. 1 день, 🔴.
- **TD-6b:** дорефакторить QuestCli (Meta/Quest/Mission/Dialogue). После боя.
- **TD-6c:** AppContext god object → builder. После боя.
- **TD-7:** safeSpeed формула. 4 часа.
- **TD-35:** Co-op. 4.5–5.5 недель, 🟡.
- **TD-36:** UI Blueprint. 1-2 недели.

### 🟡 ФИЗИКА / ГЕЙМПЛЕЙ

TD-9 (game_time save), TD-10 (WorldTick), TD-17 (canLand хрупко), TD-21 (player stats).

**Save (уточнения — не сейчас):**
- Save-1: автосейв (2-3 ч).
- Save-2: ротация save (1-2 ч).
- Save-3: content version в save (2-3 ч).
- Save-4: Save UI (4-6 ч).
- **Принцип:** player save священен. Broken-flag, не delete.

### 🟢 ФИЧИ (после боя)

TD-22 (магазин), TD-23 (экономика), TD-24 (AI NPC), TD-25 (типы систем, multi-star, пульсары), TD-26 (zoom), TD-28 (moon facilities).

### 🎨 ВИЗУАЛ

TD-32 (спрайты планет — сейчас планеты одноцветные), TD-33 (спрайты кораблей), TD-34 (чёрная дыра/пульсар).

### Открытые (не блокирует)

- **TD-8.x:** идеал-класс — сущность или «самый большой корпус»?
- **TD-20.x:** пресеты энергии, overdrive, лут в коопе.
- **TD-21:** список навыков пилота.
- **TD-35:** двое в разных системах, один вступает в бой.
- **TD-36:** глубина blueprint'а обёрток Canvas.

---

## 5. ПОРЯДОК РАБОТ

**Фазы (порядок):**
1. ✅ **TD-15** закрыт.
2. ✅ **TD-18 L1+L4** закрыт.
3. ✅ **TD-4** (95%) — 4.6 отложено.
4. **TD-5** (1 день): @JsonCreator.
5. **TD-8** (3-4 дня): blueprint-система + asset-fallback.
6. **TD-19** (1-2 дня) → **TD-20** (4-5 нед, 🔴) → **TD-20.1** (2-3 нед, 🟢).
7. **После боя** (4-6 нед): TD-6b, TD-6c, TD-36, TD-22.
8. **Живой мир** (4-6 нед): TD-23, TD-24, TD-21, TD-25, TD-26, TD-28.
9. **Контент** (месяцы): расширение до 20-30 систем.
10. **Кооп** (4.5–5.5 нед, 🟡): TD-35.
11. **Director + LLM** (8-10 нед).
12. **UI полный** (7-9 нед).
13. **Network + Platform** (2-3 мес).

**До играбельного боя: 4-6 недель.**
**До Steam-готов: 4-6 месяцев.**
**До 1.0: 12-18 месяцев.**

**Критические зависимости:**
1. TD-4 → 20+ систем. ✅
2. TD-8 → TD-22.
3. TD-19 → TD-20.
4. TD-23 → TD-24.
5. TD-35 после боя.
6. TD-36 до массового UI.
7. LLM после ядра.
8. TD-20 → TD-20.1.

---

## 6. CO-OP DESIGN (TD-35, Фаза 10)

### 6.0 Что это за мир
> **Space Rangers 2 + друзья.**

Не ММО. **Кооп-кампания для друзей.** Solo-first.

**Analogies:** Divinity OS 2, Borderlands, Deep Rock Galactic, Valheim.

### 6.1 Мир — единый, хоста. Миссии — личные.

**Мир (SHARED):** NPC, станции, орбиты, события, фракции, экономика.
Blueprint'ы у хоста. Клиент рендерит. Lazy (системы без игроков не симулируются).

**Персонажи (PER-PLAYER):** кредиты, инвентарь, корабль, квесты, NpcRelation, stats, флаги.

**Мир — две части:**
- **Физический** (SHARED): орбиты, станции, экономика.
- **Сюжетный** (PER-PLAYER): квесты, NPC-состояния, флаги.

### 6.2 Миссии — личные. Мир — общий. Divinity-style.

A прошёл → у A NPC спасён. B ещё ищет → у B пропал. **Оба видят свои версии.** Никакой сшивки.

**`once_global` УБРАН.** Остаётся: `repeatable`, `once_per_player`.

**Совместное прохождение — только со старта.** Откат — осознанный выбор.

### 6.3 Save — у каждого свой

Хост вылетел → B продолжает solo.

```json
{
  "playerId": "player_a",
  "personal": { "credits", "quests", "stats", "npcRelations", "inventory" },
  "worldSnapshot": { "currentSystemId", "factions", "worldEvents" },
  "history": [ ... append-only events ... ]
}
```

### 6.4 History log
Append-only + merge по timestamp+eventId.

### 6.5 Quest scope (counter, не флаг)

- **`QuestState.completedCount: Int`** — сколько раз пройдено.
- Проверка «проходил» = `completedCount >= 1`.
- Одна цифра вместо массива — проще save.

### 6.6 LLM-роли
Нарратор / Директор / Бортовой. Только на хосте. Сшивка миссий убрана.

### 6.7 Anti-cheat — НЕТ
Друзья, не ММО.

### 6.8 Пауза, время, AFK

Время ОБЩЕЕ. Скорость — только хост. Пауза — любой игрок.

**AFK:**

| Состояние | Поведение |
|---|---|
| AFK + «ход» нажат | Резолвим как есть |
| AFK + автоподтверждение ON | Авто-резолв, AI-play |
| AFK + автоподтверждение OFF | Ждём |
| Хост принудительно AFK'нул | AI-play до возврата |

Никаких автоматических таймаутов.

### 6.9 Подзадачи TD-35
TD-35a scope, TD-35b save, TD-35e history, TD-35f WorldEvent, TD-35g AppContext interface, TD-35h sync, TD-35i UI.
**Итого: 4.5–5.5 недель.** Риск 🟡.

### 6.10 Ключевые правила (11)

1. Мир — единый, хоста (физически).
2. Персонажи — личные.
3. Миссии — личные. Никакой сшивки.
4. Save — у каждого свой.
5. Совместное прохождение — только со старта.
6. LLM — только на хосте.
7. Никакого античита.
8. Время, скорость, пауза — общие.
9. Мир = хост. Экраны — у каждого.
10. Solo-first.
11. Planning: все жмут «Готов». Force-start — спец. кнопка хоста.

### 6.11 Что заложено (~50%)
playerId, PlayerState отдельно, NpcRelation, EventBus, SaveMigrator, suspend API, MultiplayerEngine каркас.

---

## 7. COMBAT DESIGN

Полный draft: `docs/combat-design-draft.md`.

### 7.0 Философия
**Пошаговый, тактический, инженерный.** Три слова: энергия, повреждения, кооп.

**Кривая сложности:**
- Ранняя: 1-2 модуля → как КР2.
- Середина: 3-5 → выбор «что питать».
- Лейт: 6-10+ → микроменеджмент, пресеты, overdrive.

### 7.1 Референс: Space Rangers 2
**Берём:** пошаговый, автонаведение, инициатива, HP=грузоподъёмность.
**Не берём:** QWER, ручное наведение, real-time, 100+ кораблей.

### 7.2 Энергия: Реактор + модули
- Реактор — модуль с ёмкостью N.
- **Каждый модуль потребляет M** (per-weapon energyCost).
- Сломанный (HP=0) — не потребляет.
- Ползунок: up → overdrive, down → меньше, 0 → off.
- **Ползунок на каждое орудие/модуль отдельно** (вариант A).
- M_total > N: дебаф `(M_total − N) / M_total` равномерно.
- **Overdrive:** эффекты заглушками. MVP без overdrive.

**Щит:** модуль с HP. Пока HP > 0 — блокирует X%. HP = 0 → off.

**Логика vs визуал:** LogicTick = 30 Hz. Ускорение — только визуальный множитель.

### 7.3 Модульные повреждения + ремонт
- Попадания бьют в конкретную систему (случайно, с шансом).
- Модуль 0 HP = не работает.
- Ремонт в бою — только через модули (регенератор обшивки, робот-ремонтник).
- Энергия ремонтом НЕ занимается.
- Ремонт в доке за кредиты.
- Цель умерла → авто-retarget по умолчанию НЕТ.

### 7.4 Корпус и слоты
- Корпус определяет N слотов.
- Late-game = большие корпуса.
- **Открытый вопрос:** идеал-класс.

### 7.5 Модули (черновой)
**Базовые:** двигатель, бензобак, щит, радар, сканер.
**Боевые:** оружие ×6, реактор, регенератор, робот.
**Специальные:** захват, артефакты.

### 7.6 Структура боя — Plan/Resolution + Auto-pause

**Формат:** такт 3 сек (`COMBAT_TICK_SECONDS`), auto-pause после такта.

**Раунд:**

**Planning (пауза):**
- Click-click: клик на орудие → клик на цель.
- Возможно указать точку манёвра.
- Жмёт «Готов».
- **Все готовы → такт стартует автоматически.**
- **Хост может форсировать** (спец. кнопка + подтверждение). Force-start логируется в history: кто был не готов.

**Resolution (3 сек real-time):**
- Корабли двигаются (прямая на MVP, инерция — TD-20.1).
- Орудия стреляют **в порядке инициативы** (`weapon.initiative`).
- Инициатива — только от оружия.
- **Same initiative → одновременное разрешение.** Урон применяется вместе, не последовательно.
- Успел убить врага раньше — враг не выстрелил.
- RNG seeded `(turnNumber, actorId, weaponId)`.

**Auto-pause** по завершении такта.
**Manual pause** — любой игрок, в любой момент.

**Опции:**
- Auto-continue через N сек — default OFF.
- `inertia: Boolean` — default FALSE (TD-20.1).
- `maxTurnRate: Double` — TD-20.1.

**Targeting:** click-click.
**Попадание:** `hitChance = baseAccuracy + weaponAccuracyMod + targetEvasionMod - distancePenalty`.
**Без коллизий на MVP.**

**Auto-target tie-break:** distance → ID (deterministic) → seeded RNG.

**Kill credit:** MVP — не делаем. TD-21 — пропорционально урону (для XP, репутации).

### 7.7 Weapon targeting UI — клик-клик
1. Клик на орудие → зелёное.
2. Клик на врага → наведено.
3. Ещё клик → оба наведены.
4. «Готов» → такт.
5. Отмена — весь Planning.

**Автонаведение:** галочка per-weapon. Default off. `autoRetarget: Boolean = false`.

Круг дальности только для выбранного орудия. Масштабирование панели.

### 7.8 Модули-визуал (asset-system)
`image { custom, fallback }`. Fallback: custom → standard → default[type] → crash.

### 7.9 Кооп-пошаговый бой
2-4 игрока. Роли emerge. Время общее. AFK — §6.8.

### 7.10 Формула
**A + B = C.** Энергия + повреждения = роль в коопе.

### 7.11 Решённые вопросы

| Вопрос | Решение |
|---|---|
| Такт | 3 сек (тюнинг позже) |
| Auto-pause | Да, после каждого такта |
| Manual pause | Любой игрок, в любой момент |
| Start | Все жмут «Готов». Force-start — кнопка хоста |
| Инициатива | Только от оружия |
| Same init | Одновременное разрешение |
| Kill credit | MVP: нет. TD-21: пропорция |
| Auto-target tie | Distance → ID → RNG |
| Энергия | Per-weapon, ползунок на каждое орудие |
| Overdrive | Заглушки (MVP) |
| Перегрев | ❌ Нет |
| Автонаведение | Галочка per-weapon, default off |
| Ремонт в бою | Только через модули |
| Сетевой контракт | §7.13 |
| AI | Алгоритм + профиль (§7.14) |
| Инерция | TD-20.1 (может не зайти по fun) |

### 7.12 MVP-scope vs Post-combat

| Слой | TD-20 (MVP) | TD-20.1 |
|---|---|---|
| Движение | Прямая | Инерция + maxTurnRate |
| Такт | 3 сек + auto-pause | + auto-continue |
| Энергия | Реактор + модули + ползунки per-weapon | — |
| Щит | Модуль с HP | — |
| Модули | Попадание, 0 HP = off | — |
| Ремонт | В доке | Регенератор, робот |
| Корпуса | Базовые | Большие |
| Артефакты | — | Поверх |
| Автонаведение | Галочка | — |
| Overdrive | Заглушки | Реальные |
| Пресеты | — | Лейт-гейм |
| Коллизии | Нет | Есть |
| AiProfile | aggression, accuracy | Расширенные |

### 7.13 Сетевой контракт боя
1. Хост-авторитет. Клиенты только рендерят.
2. Seeded RNG от `(turnNumber, actorId, weaponId)`.
3. Resolve-then-render.
4. Скорость игры — только хост.
5. Planning без таймаута.
6. Отмена — только Planning.
7. Force-start только хост, с подтверждением и логированием.

### 7.14 AI Profile — алгоритм / профиль (как CS botprofile)

**AiProfile (JSON):**
```json
{
  "id": "pirate_aggressive",
  "aggression": 0.9,
  "accuracy": 0.6,
  "reaction_ticks": 2,
  "retreat_hp_percent": 0.2,
  "target_priority": {
    "weakest_first": 0.7,
    "closest_first": 0.3
  },
  "weapon_preference": "highest_damage"
}
```

**EntityBlueprint:** `"aiProfile": "pirate_aggressive"`.

**Что в код (AIPilot):** target selection, retreat threshold, reaction delay.
**Что в профиль:** параметры (5-8 максимум).
**Что в контент:** какой NPC — какой профиль.

**Fallback:** нет aiProfile → `default:npc`.

**Правило:** каждый параметр должен использоваться. Иначе — удалить.

### 7.15 Порядок реализации TD-20

7 подшагов (каждый — компилируемый, тестируемый):

1. **TD-20.0:** skeleton — такт, auto-pause, ready-system, кнопки UI. **Без оружия.** 3-4 дня.
2. **TD-20.1:** стрельба без инициативы. Все орудия одновременно. 3-4 дня.
3. **TD-20.2:** инициатива. Лазер → ракета → пушка. Same-init → одновременно.
4. **TD-20.3:** энергия. Реактор, ползунки per-weapon.
5. **TD-20.4:** damage system. Попадание в модуль, 0 HP = off.
6. **TD-20.5:** AI. 2 правила (nearest target).
7. **TD-20.6:** edge cases, балансировка.

**После TD-20.0 — первая проверка fun.** Если ритм не зайдёт — правишь такт. Не после 4 недель.

**Итого MVP: 4-5 недель.**

---

## 8. UI BLUEPRINT (TD-36)

### Решение
`ScreenBlueprint` — JSON. Один `BlueprintRenderer`.

### Что blueprint'ить
- Меню, списки, формы, диалоги.
- PlanetScreen, FacilityScreen, MissionScreen, QuestListScreen.
- **Обёртки Canvas:** SystemMap, GalaxyMap, бой — темы, шкурки, спрайты.

### Что НЕ blueprint'ить
- **Логика** движка.
- **Логика** Canvas-экранов.
- Сам ScreenBlueprint-рендерер.

**Ядро — код. Обёртка — blueprint.**

### Scope v1
4 типа секций: header, stat, list, button. Только paths. 80% / 20% хардкод.

### Оценка
1-2 недели. **Когда:** Фаза 7.

---

## 9. MODDING PLATFORM (Фаза 5+)

**Философия:** платформа, не игра.

**Что готово (~65%):** модульная архитектура, Data-driven, Blueprint/Quest/Dialogue, EventBus, save-миграции, blueprint-fallback, AI Profile.

**Что нужно:** Мод-API (Kotlin Script + JSON), редакторы, документация, server tools, Steam Workshop.

**Что НЕ делать:** не закрывать API, не делать DLC, не игнорировать мододелов.

**Фишка blueprint'ов (4 слоя):**
1. Ты делаешь контент быстро.
2. Игра не ломается без контента.
3. Мододелы делают вместо тебя.
4. Процедурная генерация + LLM на том же языке.

**Игра → в экосистему.**

---

## 10. ПИРАТСТВО + ЦЕНООБРАЗОВАНИЕ

**Философия:** пиратство = free marketing.
Не DRM. Честная цена. Free demo. Steam Workshop.

| Сценарий | Цена |
|---|---|
| Early Access | $10-12 |
| 1.0 | $18-22 |
| Definitive | $25-30 |

**$5 — ошибка.** Steam 30%, tax ~20%.
**Правило:** цена = сигнал качества.

---

## 11. ТОН / СЕТТИНГ

**Серый космос** (Firefly, Expanse, KR2).

**Что работает:** у каждого NPC своя правда, у каждой фракции интересы, у каждого выбора цена.
**Что плохо:** Starfield (скучно), Warhammer (утомляет), морализаторство.

**Усиление:** названия баров (Rust Bucket, The Last Drop, Proxima Bar), описания планет с лором, репутация с последствиями.

---

## 12. КЛЮЧЕВЫЕ ФАЙЛЫ

```
oncraft/
├── AI_CONTEXT.md
├── docs/
│   ├── TD-4-design.md, TD-15-design.md, TD-18-design.md
│   └── combat-design-draft.md
│
├── :core, :entity-model, :template-model, :item-model, :inventory-model
├── :quest-model, :formula, :parser-qm, :parser-qmm, :engine
├── :galaxy-model (TypeAliases → :space-model), :galaxy-engine
├── :space-model               ← единая модель (TD-4)
├── :player-model, :player-engine, :mission-model, :mission-engine
├── :dialogue-model, :dialogue-engine
├── :blueprint-model, :blueprint-engine
├── :content-validator         ← TD-18
├── :system-state, :tick-model, :flight-engine
├── :event-model, :event-engine
├── :multiplayer-model, :multiplayer-engine (заглушка)
├── :save-model, :i18n, :ui-cli, :ui-desktop, :app
│
├── space-model/src/main/kotlin/org/oncraft/space/model/
│   ├── StarSystem.kt, Planet.kt, Moon.kt, CelestialBody.kt
│   ├── Facility.kt, FacilityType.kt, PlanetType.kt
│   ├── Orbit.kt, GridNavigator.kt, GalaxyCoordinates.kt
│   ├── JumpPoint.kt, StationLocation.kt, AsteroidField.kt
│   └── validation/StarSystemValidator.kt
│
├── content-validator/src/main/kotlin/org/oncraft/content/validator/
│   ├── ContentSnapshot.kt, ValidationIssue.kt, ValidationReport.kt
│   ├── Severity.kt, FixHint.kt, FixAction.kt
│   ├── MissionValidator.kt, BlueprintValidator.kt
│   ├── FactionValidator.kt, DuplicateIdValidator.kt
│
├── tick-model/src/main/kotlin/org/oncraft/tick/model/
│   ├── GameTime.kt, TimeScale.kt, TickConfig.kt
│   ├── PausePolicy.kt, TickAccumulator.kt
│
├── app/src/main/kotlin/org/oncraft/app/
│   ├── Main.kt, AppContext.kt (~700 строк, god object — TD-6c)
│   ├── source/ (FileGalaxySource, FileSystemMapSource, ...)
│   └── system/SystemSession.kt, SystemSpawner.kt
│
├── ui-cli/src/main/kotlin/org/oncraft/ui/cli/
│   ├── QuestCli.kt (1480 строк)
│   ├── CliContext.kt, FlightSession.kt
│   ├── command/, handler/, render/
│
├── ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/
│   ├── Main.kt, PlayerHud.kt
│   ├── SystemMapView.kt, GalaxyMapView.kt
│   ├── PlanetScreen.kt, FacilityScreen.kt, DialogueScreen.kt
│   └── QuestListScreen.kt, QuestScreen.kt, MissionScreen.kt
│
├── i18n/src/main/resources/i18n/   ← РЕАЛЬНЫЙ runtime store
│
├── content/
│   ├── systems/*.json (6: sol, alpha_centauri, sirius, tau_ceti, ironhold, blackwater)
│   ├── blueprints/*.json (11)
│   ├── blueprints/defaults/
│   ├── missions/*.json (4)
│   ├── dialogues/*.json (1)
│   └── factions/*.json (7: federation, independents, pirates, traders, neutral, corsairs, patrol)
│
└── app/src/main/resources/galaxy/milky_way.json
```

---

## 13. КОМАНДЫ

**GUI:**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat :ui-desktop:run
```

**CLI:**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat :app:installDist
chcp 65001
.\app\build\install\app\bin\app.bat
```

**Быстрый цикл (при активной разработке):**
- Код изменил: `gradlew :app:installDist` (3-10 сек).
- JSON изменил: `gradlew :app:processResources :app:installDist`.
- `clean` + `--rerun-tasks` — только после git pull / смены build.gradle.kts.

**Ожидаемо:**
```
Loaded 5 templates
Loaded 7 factions
Loaded 11 blueprints
Loaded 4 missions
Loaded 1 dialogues
```

**`:app:run` НЕ работает для CLI** (CWD = app/). Только `installDist` + `.bat`.

---

## 14. ФИЛОСОФИЯ + CORE LOOP + ПОЗИЦИОНИРОВАНИЕ

### Core loop

**Час 1:** станция, первый контракт, простой бой, апгрейд.
**Часов 5:** 3-4 системы, знаешь где дешевле, репутация, серьёзный бой.
**Часов 20:** кооп, роли emerge, моральный выбор.
**Часов 100:** большой корпус, 6 орудий, пресеты, свои истории.

**Кор — цикл: летаешь → решаешь → дерёшься → растёшь.** Впечатление от 30 минут игры.

### Потенциал (честно)

- **50k–500k копий** при удаче.
- Ниша: фанаты KR2 + кооп-RPG + мододелы.
- Не «мечта о миллионе». Работа, которая окупится.

**Что убьёт:**
1. Не дойдёшь до релиза (90% инди).
2. Бой скучный.
3. Кооп не заработает.
4. Контента не будет.
5. Tone не сработает.

**Что сделает сильной:**
1. Первый час цепляет.
2. Бой — то, ради чего проходят квесты.
3. Кооп в 2 раза лучше solo.
4. Моды через 2 недели после релиза.
5. Позиционирование конкретное.

### Философия

- **Модульность всего.**
- **Ядро прежде косметики.**
- **Маленькие шаги.** Один TD = один коммит.
- **Проверка на диске.** GigaCode врёт.
- **Одиночка не может всё.**
- **КР2-дух.**
- **Платформа, не игра.**
- **12-18 месяцев до 1.0.**
- **Играть каждые 2 недели.**
- **Серый космос.**
- **Пиратство — маркетинг.**
- **Кооп — MMO-style.** Player-owned saves.
- **Blueprint + fallback.**
- **Конструктор, не framework.**
- **Ядро — код. Обёртка — blueprint. Поведение — код. Параметры — профиль.**
- **Миссии per-player.**
- **Solo-first.**
- **MVP прежде всего.**
- **Sol — эталон, полигон — 4 системы.**
- **Правило трёх.**

### Что хочет пользователь

- Космический симулятор в стиле КР2.
- Полёт в системе — не телепорт.
- Живой мир — NPC с целями, экономика.
- Мини-игры как в КР2.
- Кооп — solo и вместе.
- LLM — Director (Фаза 11).
- Тон: серый космос.
- 20-30 систем (после Sol-эталона).
- Идеал-класс корабль (открытый вопрос).
- Learn-by-doing.
- Модульная архитектура, data-driven.
- Платформа для мододелов.
- Цена: $15-20.

### Позиционирование

> **«Космическая RPG, где ты и до 3 друзей живёте свои истории в общем мире. У каждого свой корабль, свой прогресс, своя память. Летите вместе, разлетаетесь — никто не теряет ничего.»**

**Слоган:** *Your story. Their world. Both real.*

**Не говорить:** «открытый мир», «infinite content», «MMO», «реалистичная физика».
**Говорить:** «Space Rangers 2 spiritual successor», «co-op for 1-4 players», «grey cosmos», «player-owned saves», «modding from day 1».

---

## 15. КОМАНДА

**Ты** — один человек. Техлид. Оркестрируешь AI.
**Claude** — архитектор.
**GigaCode** — исполнитель. Часто ошибается. Ты **проверяешь**.

**Стиль:**
- Проверяешь каждую гипотезу (Get-Content).
- Отказываешься от «идеала» — «приемлемо» работает.
- Держишь архитектуру в голове.
- Не сорвёшься на контент.
- Дисциплина в приоритетах.
- Не выдумываешь механики.
- **Знаешь, что хочешь.** Vision-driven development.
- **Строишь не игру — способ делать игру.**

**Цель:** работающее ядро + платформа для модов.

---

*Обновлять при значительных изменениях.*
*Скидывать первым сообщением в новой сессии.*
*Версия: 2026-09-23 v5.1.*