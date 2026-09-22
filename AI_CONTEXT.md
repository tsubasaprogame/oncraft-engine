# OnCraft — AI Context (2026-09-22, v4.9)

> Скидывать первым сообщением в новой сессии.
> Обновлён после сессий: TD-15 (полностью), TD-18 L1+L4, TD-4 (60%), save v1,
> :space-model, CelestialBody, :content-validator, counter походов.

## TL;DR

- **Проект:** OnCraft — космическая RPG в духе Space Rangers 2 + LLM + кооп.
- **Путь:** `C:\Users\User\IdeaProjects\oncraft`
- **Стек:** Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, Compose Desktop 1.7.3
- **Терминал:** PowerShell 5.1, UTF-8 через `chcp 65001`
- **Состояние:** 46+ модулей (:space-model добавлен), 900+ тестов, играбельный CLI + GUI
- **Фазы:** 0 ✅, 1 ✅, 2 ✅, 3 ⚪ (Бой — следующий)
- **Закрыто:** TD-6a, Фаза A, TD-15 (полностью), TD-27, TD-18 L1+L4, save v1
- **В работе:** TD-4 (60% — :space-model готов, 3 модуля переключены)
- **Следующее:** TD-4.4b-2 (CelestialBody consumers) → TD-4.5+ → TD-5 → TD-8 → TD-19 → TD-20
- **Ядро проекта:** модульность всего. Любой элемент — blueprint. Редактируемый UI. Собери что хочешь быстро. См. §2.0.
- **Позиционирование:** «Space Rangers 2 + кооп». Не MMO. Платформа, не игра.
- **Особенность:** GigaCode ошибается → проверять Get-Content.

---

## 1. ЧТО РАБОТАЕТ

**Ядро:** квесты (.qm/.qmm), формулы, i18n EN+RU, галактика (6 систем), NPC, blueprint'ы (11), миссии (4), диалоги (10 triggers, 13 actions), player state, save/load (format v1), EventBus (18+ типов).

**Орбиты и луны:** детерминированы от tick, `positionAt(tick)` во всех рендерах, `MoonLocation` + `Planet.moons`, landing end-to-end, breadcrumb с луной (TD-2).

**Flight:** векторный автопилот, lead pursuit (TD-16 ✅), render interpolation (TD-15a ✅), `canLand` + проверка дистанции (TD-1b), `safeSpeed`.

**Tick/FPS (TD-15 ✅):**
- `TickConfig` (30 Hz logic / 60 FPS render).
- `TickAccumulator` — чистая функция step(gameSpeed), персистится в `rememberUpdatedState`.
- `PausePolicy` enum в :tick-model.
- HUD: кнопки скорости + Pause/Resume.
- 10 юнит-тестов на accumulator.

**Content validation (TD-18 L1+L4 ✅):**
- Модуль `:content-validator`: `ContentSnapshot`, `ValidationIssue`, `ValidationReport`, `Severity`, `FixHint`, `FixAction`.
- Валидаторы: `MissionValidator`, `BlueprintValidator`, `FactionValidator`, `DuplicateIdValidator`.
- Интеграция в `AppContext`: fail-safe, skip битого, warning в stderr.
- `PlayerState.brokenRefs: List<String>` — save не вайпается, только помечается.

**GUI:** GalaxyMap, SystemMap, PlanetScreen, FacilityScreen, DialogueScreen, Quest*, MissionScreen. HUD с кнопками скорости + Pause. Auto-approach, session cache.

**CLI:** все команды, только ASCII. `QuestCli.kt: 1951 → 1480` (TD-6a). Хендлеры: `FlightHandler`, `GalaxyHandler`, top-level `GalaxyLoader`, `SystemStateView`.

**CLI vs GUI:**
- **CLI = отладка.** Мой инструмент. Не UX-продукт.
- **GUI = игра.** Всё UX — здесь.

---

## 2. КЛЮЧЕВЫЕ АРХИТЕКТУРНЫЕ РЕШЕНИЯ

### 2.0 Определение проекта

**Модульность всего. Редактируемый UI поверх. Собери что хочешь быстро.**

**Каждый элемент — blueprint:**
галактика, системы, планеты, луны, базы, корабли, корпуса,
модули, оружие, артефакты, скиллы, персонажи, UI.

**Fallback chain:** `custom → standard → default[type] → crash`.
Игра не ломается без контента.

**Источник blueprint'а не важен:** руки / мод / AI — один формат, один пайплайн.

**Граница:**
- **Ядро (код):** физика, логика боя, AI поведения, расчёты.
- **Обёртка (blueprint):** контент, UI, вид Canvas-экранов (темы и шкурки).

**Принцип:** ядро — код. Обёртка — blueprint.

**Модель:** Minecraft / Skyrim / Factorio / RimWorld.

### 2.1 Мини-полигон: Sol + 3-4 системы

**Sol — vertical slice.** Эталон всех механик. Reference для мододелов.

**Мини-полигон (4 системы):**
- **Sol** — hub, обитаемая, стартовая.
- **Alpha Centauri** — обитаемая, конкурент Sol.
- **Sirius** — торговый/научный узел.
- **Ironhold** — пиратская зона.

**Зачем не одна Sol:** топливо и прыжки, экономика и цены, квесты с перелётами, фракции, мировые события, NPC между системами.

**Минимум для MVP.** Не 30 систем. Расширение — после проверки формул.

### 2.x Blueprint taxonomy — три уровня

1. **Content blueprint** (`content.blueprint`) — Ship/Module/Weapon/SystemBlueprint. Immutable.
2. **Asset blueprint** (`asset.blueprint`) — AssetRef { custom, fallback }.
3. **UI blueprint** (`ui.blueprint`) — ScreenBlueprint. Fallback → hardcoded Compose.

**Fallback chain per-asset:** `custom → standard → default[type] → crash`.

**Blueprint — stateless. Save — stateful.**
- Blueprint = шаблон. Save ссылается на `id`.
- **Исключение:** миссии — stateful. Удалён blueprint миссии → save wins.

**Blueprint — конструктор, не framework.**
Проверка UX: добавить корабль за 5 минут без документации.

**Template ≠ instance.** `ShipBlueprint` (template) ≠ `Ship` (runtime).

### 2.y :content-validator — модуль валидации (TD-18)

- `ContentSnapshot` — snapshot ids (system/planet/facility/faction/mission/blueprint/dialogue).
- `ValidationIssue` / `ValidationReport` / `Severity` / `FixHint` / `FixAction`.
- Валидаторы: `MissionValidator`, `BlueprintValidator`, `FactionValidator`, `DuplicateIdValidator`.
- L1 startup: skip битого, warning в stderr.
- L4 save: `PlayerState.brokenRefs`.
- **Никогда не вайпать save. Всегда repair.**

### 2.z :space-model — единая модель системы (TD-4, в работе)

**Проблема:** одна система — два JSON (`content/systems/sol.json` + `galaxy/milky_way.json`), две модели.

**Решение:** единый модуль `:space-model`, всё в одном JSON.

**Что содержит:**
- `StarSystem` (id, name, description, starClass, galaxyCoordinates, width, height, planets, jumpPoints, stations, asteroidFields).
- `Planet` (id, name, type, description, population, coordinates, radius, orbit, facilities, moons).
- `Moon` (id, name, description, population, radius, orbit, facilities).
- `CelestialBody` — интерфейс для Planet + Moon.
- `Orbit`, `GridNavigator`, `JumpPoint`, `StationLocation`, `AsteroidField`.
- `Facility`, `FacilityType`, `PlanetType`, `GalaxyCoordinates`.
- `StarSystemValidator`.

**Миграция:**
- `:galaxy-model` содержит `TypeAliases.kt` (`typealias StarSystem = org.oncraft.space.model.StarSystem` и т.д.). Внешние потребители работают без изменений.
- Позже: `Galaxy.systems: Map<String, StarSystem>` → `systemIds: List<String>` (lazy load для сети).

**Координаты:**
- `Coordinates` (Int) — внутрисистемные (из :entity-model).
- `GalaxyCoordinates` (Double) — межсистемные.

---

## 3. ПРАВИЛА ПРОЕКТА

**Общие:**
- Только ASCII в CLI и properties.
- Плейсхолдеры {0}, не %s.
- НЕ @JsonCreator в data-классах (кроме мигрируемых galaxy-model).
- @get:JsonIgnore на computed getters.
- Иммутабельные состояния.
- Имена тестов — только буквы/цифры/подчёркивания.
- Не вызывать движки из Compose напрямую. Только через `ctx`.
- **1 баг = 1 коммит.**
- **Design note перед реализацией сложных TD.**

**Инструменты:**
- НЕ использовать PowerShell для `.properties` / JSON (ломает BOM/encoding).
- `Remove-Item build` + `clean build --rerun-tasks` при изменениях в resources.
- Закрыть GUI перед clean.
- **PowerShell .NET `File::ReadAllBytes` требует `Resolve-Path`.**
- **GigaCode галлюцинирует** — всегда `Get-Content` из диска.
- **НЕ трогать `core/src/main/resources/messages_*.properties`** (мёртвый store).
- Не перезаписывать файлы целиком без запроса.
- Не долбить GigaCode 5+ итераций.

**Архитектурные инварианты:**
- Не хардкодить tick rate — `TickConfig.LOGIC_HZ` единственный источник.
- **Не путать логику и визуал.**
- **Не выдумывать механики.**
- Не делать X/Y/Z распределение — реактор + ползунки (§7).
- Не давать щиту энергию — щит это HP + % блок.
- Не blueprint'ить **логику** Canvas-экранов — только обёртку.
- Не хардкодить контент.
- **Ядро — код. Обёртка — blueprint.**
- Blueprint stateless. Миссии stateful.

**Кооп-инварианты:**
- **Не считать бой на клиентах** — только хост.
- **Не делать автоматических таймаутов в коопе** — хост вручную.
- Мир физический — единый, хоста.
- **Миссии per-player. Никакой сшивки.**

**Продуктовые:**
- Не продавать за $5.
- Не делать DRM.
- Не воевать с пиратами.
- Не обещать LLM как primary hook.
- Не ломать tone — «серый космос».
- Не начинать кооп до боя.
- Не гнать контент до ядра.
- Не делать LLM до работающей игры.
- Solo-first.

---

## 4. ТЕХНИЧЕСКИЕ ДОЛГИ

### ✅ ЗАКРЫТО

TD-1b, TD-1c, TD-2, TD-3, TD-6a, TD-15 (полностью), TD-16, TD-18 L1+L4, TD-27, TD-29, TD-30, TD-31, save reset to v1.

### 🟠 В РАБОТЕ

**TD-4: Data duplication (60%).**
- ✅ Design note (docs/TD-4-design.md).
- ✅ :space-model создан (13 файлов main + tests).
- ✅ :flight-engine, :system-state переключены.
- ✅ :galaxy-model — дубли удалены, typealias на :space-model.
- ✅ CelestialBody interface (Planet + Moon).
- ⏳ **4.4b-2:** CelestialBody для 8 потребителей `currentPlanet()`:
  - `GalaxyEngine` (2 места), `GalaxyEngineAPI`, `GalaxyHandler` (3), `Main.kt` (2).
  - Решение: `currentPlanet(): Result<CelestialBody?>`, `findPlanetOrMoon: CelestialBody?`.
  - PlanetScreen: `when (body) { is Planet -> ...; is Moon -> ... }`.
- ⏳ 4.5+: `:galaxy-engine`, `:world-*`, `:content-validator`, `:app`, `:ui-cli`, `:ui-desktop`.
- ⏳ 4.6: `Galaxy.systems: Map` → `systemIds: List` (lazy).
- ⏳ 4.7: удалить `:grid-model`, пересобрать JSON (6 систем).
- Осталось: ~2 дня.

### 🔴 КРИТИЧНО ДО БОЯ

**TD-18 (остаток 25%):**
- **18.5c DialogueValidator** ⏸ (1 диалог, не горит).
- **L2 Pre-generation** ⏸ Фаза F.
- **L3 Runtime fallback (ContentResolver)** ⏸ отложено.
- Остаток: 3-4 часа.

**TD-8: Корабли как data-driven система.**
- `ShipBlueprint`: id, name, image { custom, fallback }, slots { type, index, position }, baseHp, baseMass, holdCapacity.
- `ModuleBlueprint`: type, tier, stats, slotCompatibility.
- `Loadout`: save = JSON.
- **Hangar:** много корпусов, летает на одном (`Player.activeShipId`).
- **Late-game = большие корпуса.**
- Единый asset-принцип: корабли, модули, UI.
- 3-4 дня, 🟡.

**TD-19: Data-driven оружие.**
`WeaponBlueprint`: damage, range, fireRate, energyCost, projectileSpeed, initiative, critSystemBias, autoRetarget, overdriveEffect.
1-2 дня, 🟢.

**TD-20: Combat engine.**
Компоненты: TurnEngine, EnergySystem (реактор+ползунки), DamageSystem, AITargeting, AIPilot, CoopTurnManager.
MVP-scope + сетевой контракт (§7.12, §7.13).
4 недели, 🔴.

**TD-20.1: Combat deep-repair + артефакты.**
2-3 недели, 🟢.

### 🟠 АРХИТЕКТУРНЫЙ ДОЛГ

- **TD-5:** @JsonCreator в galaxy-model. 1 день, 🔴.
- **TD-6b:** дорефакторить QuestCli (Meta/Quest/Mission/Dialogue). После боя.
- **TD-7:** safeSpeed формула. 4 часа.
- **TD-35:** Co-op. 4.5–5.5 недель, 🟡. См. §6.
- **TD-36:** UI Blueprint. 1-2 недели.

### 🟡 ФИЗИКА / ГЕЙМПЛЕЙ

TD-9 (game_time save), TD-10 (WorldTick), TD-17 (canLand хрупко), TD-21 (player stats).

**Save (уточнения — не сейчас):**
- Save-1: автосейв — 2-3 ч.
- Save-2: ротация save (3 копии) — 1-2 ч.
- Save-3: content version в save — 2-3 ч.
- Save-4: Save UI — 4-6 ч.
- **Принцип:** player save священен. Broken-flag, не delete.

### 🟢 ФИЧИ (после боя)

TD-22 (магазин), TD-23 (экономика), TD-24 (AI NPC), TD-25 (типы систем), TD-26 (zoom), TD-28 (moon facilities).

### 🎨 ВИЗУАЛ

TD-32 (спрайты планет), TD-33 (спрайты кораблей), TD-34 (чёрная дыра).

### Открытые (не блокирует)

- **TD-8.x:** идеал-класс — сущность или «самый большой корпус»? (см. §7.4 vs §14)
- **TD-20.x:** пресеты энергии, эффекты overdrive, сцена боя, лут в коопе.
- **TD-21:** список навыков пилота.
- **TD-8.x:** где меняются корабли.
- **TD-35:** двое в разных системах, один вступает в бой.
- **TD-36:** глубина blueprint'а обёрток Canvas.

---

## 5. ПОРЯДОК РАБОТ

**Фазы (порядок):**
1. ✅ **TD-15** закрыт.
2. ✅ **TD-18 L1+L4** закрыт (остаток: 18.5c, L2, L3).
3. **TD-4** (в работе, 60%):
   - **4.4b-2:** CelestialBody — 8 потребителей currentPlanet().
   - **4.5+:** переключить остальные модули.
   - **4.7:** удалить :grid-model + пересобрать JSON.
4. **TD-5** (1 день): @JsonCreator.
5. **TD-8** (3-4 дня): blueprint-система + asset-fallback.
6. **TD-19** (1-2 дня) → **TD-20** (4 нед, 🔴) → **TD-20.1** (2-3 нед, 🟢).
7. **После боя** (4-6 нед): TD-6b, TD-36, TD-22. **Мини-полигон:** Sol + 3 системы.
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
1. TD-4 → 20+ систем.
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

Не ММО. **Кооп-кампания для друзей.** Каждый — свой корабль, прогресс, история. Летите вместе, расходитесь — прогресс не теряется.

**Analogies:** Divinity OS 2, Borderlands, Deep Rock Galactic, Valheim.
**Solo-first.** Solo полноценен. Кооп — опция.

### 6.1 Мир — единый, хоста. Миссии — личные.

**Мир (SHARED, от хоста):** NPC-местоположение, станции, орбиты, мировые события, фракции, экономика.
Blueprint'ы — у хоста. Клиент не имеет своего мира — только рендерит. Lazy (системы без игроков не симулируются).

**Персонажи (PER-PLAYER):** кредиты, инвентарь, корабль, квесты, NpcRelation, stats, visited, диалоговые флаги.

**Мир — две части:**
- **Физический** (SHARED): орбиты, станции, экономика, NPC-местоположение.
- **Сюжетный** (PER-PLAYER): состояния квестов, квестовые NPC, диалоговые флаги.

**У каждого игрока свой экран. Время общее.**

### 6.2 Миссии — личные. Мир — общий. Divinity-style.

Каждый игрок имеет свою копию миссий в save.
A прошёл квест → у A NPC «спасён». B ещё ищет → у B NPC «пропал». **Оба видят свои версии.** Никакой сшивки.

**`once_global` — УБРАН.** Остаётся:
- `repeatable`.
- `once_per_player`.

**Совместное прохождение — только со стартовой позиции.**
Откат/отмена — осознанный выбор игрока (теряет прогресс, чтобы пройти вместе).

### 6.3 Save — у каждого свой

Не для античита — для независимости. Хост вылетел → B продолжает solo.

```json
{
  "playerId": "player_a",
  "personal": { "credits", "quests", "stats", "npcRelations", "inventory" },
  "worldSnapshot": { "currentSystemId", "factions", "worldEvents" },
  "history": [ ... append-only events ... ]
}
```

### 6.4 History log — per-player + merge
Append-only + merge по timestamp+eventId.

### 6.5 Quest scope (counter, не флаг)

- `repeatable`, `once_per_player`.
- **`QuestState.completedCount: Int`** — сколько раз пройдено.
- Проверка «проходил» = `completedCount >= 1`.
- Одна цифра вместо массива — проще save.

### 6.6 LLM-роли
Нарратор / Директор / Бортовой. Только на хосте, broadcast. Сшивка миссий убрана.

### 6.7 Anti-cheat — НЕТ
Друзья, не ММО. Удалены TD-35c, TD-35d. Экономия 1.5–2 недели.

### 6.8 Пауза, время, AFK

Время ОБЩЕЕ. Скорость игры — только хост.

Пауза: любой игрок может нажать. Общая (BG3-style).

**AFK:**

| Состояние | Поведение |
|---|---|
| AFK + «ход» нажат | Резолвим как есть |
| AFK + автоподтверждение ON | Авто-резолв, AI-play |
| AFK + автоподтверждение OFF + ход не нажат | Ждём |
| Хост принудительно AFK'нул | AI-play до возврата |

Никаких автоматических таймаутов. Хост решает вручную.

### 6.9 Подзадачи TD-35

TD-35a scope, TD-35b save, TD-35e history, TD-35f WorldEvent/PlayerEvent, TD-35g AppContext interface, TD-35h sync + transition, TD-35i UI.
**Итого: 4.5–5.5 недель.** Риск 🟡.

### 6.10 Ключевые правила (10)

1. Мир — единый, хоста (физически).
2. Персонажи — личные.
3. Миссии — личные. Никакой сшивки.
4. Save — у каждого свой.
5. Совместное прохождение — только со старта. Откат — на выбор.
6. LLM — только на хосте.
7. Никакого античита.
8. Время, скорость, пауза — общие.
9. Мир = хост. Экраны = у каждого свои.
10. Solo-first.

### 6.11 Что заложено (~50%)
playerId в events, PlayerState отдельно, NpcRelation личные, EventBus, SaveMigrator, suspend API, MultiplayerEngine каркас.

---

## 7. COMBAT DESIGN

Полный draft: `docs/combat-design-draft.md`. Здесь — резюме.

### 7.0 Философия
**Пошаговый, тактический, инженерный.** Три слова: энергия, повреждения, кооп.

**Кривая сложности:**
- Ранняя: 1-2 модуля → играется как КР2.
- Середина: 3-5 → выбор «что питать».
- Лейт: 6-10+ → микроменеджмент, пресеты, overdrive.

### 7.1 Референс: Space Rangers 2
**Берём:** пошаговый, автонаведение, инициатива, HP=грузоподъёмность, скорость от массы.
**Не берём:** QWER, ручное наведение, real-time, 100+ кораблей.

### 7.2 Энергия: Реактор + модули
- Реактор — модуль с ёмкостью N.
- Каждый модуль потребляет M.
- Сломанный (HP=0) — не потребляет.
- Ползунок: up → overdrive, down → меньше, 0 → off.
- M_total > N: дебаф равномерно `(M_total − N) / M_total`.
- **Overdrive:** эффекты заглушками. MVP без overdrive.

**Щит:** модуль с HP. Пока HP > 0 — блокирует X%. HP = 0 → off.
**Убрано:** X/Y/Z распределение.

**Логика vs визуал:** LogicTick = 30 Hz. Ускорение — только визуальный множитель.

### 7.3 Модульные повреждения + ремонт
- Попадания бьют в конкретную систему (случайно, с шансом).
- Модуль 0 HP = не работает.
- Ремонт в бою — только через модули (регенератор обшивки, робот-ремонтник).
- Энергия ремонтом НЕ занимается.
- Ремонт в доке за кредиты.
- Цель умерла → прицел остаётся, авто-retarget по умолчанию НЕТ.

### 7.4 Корпус и слоты
- Корпус определяет N слотов.
- Late-game = большие корпуса.
- **Открытый вопрос:** идеал-класс = сущность или просто «самый большой корпус»? См. §14.

### 7.5 Модули (черновой)
**Базовые:** двигатель, бензобак, щит, радар, сканер.
**Боевые:** оружие ×6, реактор, регенератор обшивки, робот-ремонтник.
**Специальные:** захват (притягивает корабли и лут).
**Артефакты** — слой поверх.

### 7.6 Структура боя — Plan/Resolution + Авто/Тактика

**Авто:** корабли сами маневрируют, real-time визуально.
**Тактика (пауза):** игрок распределяет энергию, назначает цели, жмёт «Начать ход».

**Раунд:**
- **Planning:** параллельно игрок + AI + все игроки. Цели меняются свободно. Отмена — часть Planning.
- **Resolution:** по кнопке хоста. Планы зафиксированы. Считается мгновенно на хосте. Клиенты рендерят resolved events. RNG seeded `(turnNumber, actorId, weaponId)`.

**Инициатива** — по орудиям: только от оружия (`weapon.initiative`).

### 7.7 Weapon targeting UI — клик-клик
1. Клик на орудие → зелёное.
2. Клик на врага → наведено.
3. Ещё клик на другое орудие → оба наведены.
4. Кнопка «Начать ход» → выстрелы по инициативе.
5. Отмена — весь Planning.

**Автонаведение:** галочка per-weapon. Default off. В blueprint: `autoRetarget: Boolean = false`.

Круг дальности только для выбранного орудия. Масштабирование панели. Оружие по порядку.

### 7.8 Модули-визуал (asset-system)
Единый паттерн: корабли, модули, планеты, системы, UI.
`image { custom, fallback }`. Fallback: custom → standard → default[type] → crash.
Добавить = 5 минут, без кода.

### 7.9 Кооп-пошаговый бой
2-4 игрока, каждый — свой корабль. Роли emerge сами. Время общее. AFK — см. §6.8.

### 7.10 Формула
**A + B = C.** Энергия + повреждения = роль в коопе.

### 7.11 Решённые вопросы

| Вопрос | Решение |
|---|---|
| Скорость Resolution | Визуальный множитель, только хост |
| Отмена выстрела | Часть Planning |
| Инициатива орудия | Только от оружия |
| AFK | §6.8 |
| Перегрев | ❌ Нет |
| Модульные повреждения | MVP: попадание, 0 HP = off, ремонт в доке |
| Автонаведение | Галочка per-weapon, default off |
| Ремонт в бою | Только через модули |
| Сетевой контракт | Хост-авторитет, seeded RNG, resolve-then-render (§7.13) |
| Кривая сложности | Ранняя — КР2. Лейт — тактика энергии |

### 7.12 MVP-scope vs Post-combat

| Слой | TD-20 (MVP) | TD-20.1 |
|---|---|---|
| Энергия | Реактор + модули + ползунки | — |
| Щит | Модуль с HP | — |
| Модули | Попадание, 0 HP = off | — |
| Ремонт | В доке | Регенератор, робот |
| Корпуса | Базовые | Большие |
| Артефакты | — | Поверх |
| Автонаведение | Галочка | — |
| Overdrive | Заглушки | Реальные эффекты |
| Пресеты | — | Лейт-гейм |

**TD-20 = MVP.** Всё остальное — TD-20.1+.

### 7.13 Сетевой контракт боя (в TD-20 сразу)
1. Хост-авторитет. Клиенты только рендерят.
2. Seeded RNG от `(turnNumber, actorId, weaponId)`.
3. Resolve-then-render. Хост считает → шлёт resolved events → клиенты играют анимацию.
4. Скорость игры — только хост.
5. Planning без таймаута. Хост вручную.
6. Отмена — только Planning.

**Заложить сейчас:** TD-35 слой = 1-2 недели.
**Не заложить:** переписывать Resolution.

---

## 8. UI BLUEPRINT (TD-36)

### Проблема
Каждый экран хардкод в Compose. Мододелы не могут.

### Решение
`ScreenBlueprint` — JSON. Один `BlueprintRenderer`.

### Что blueprint'ить
- Меню, списки, формы, диалоги.
- PlanetScreen, FacilityScreen, MissionScreen, QuestListScreen.
- **Обёртки Canvas-экранов:** SystemMap, GalaxyMap, бой — темы, шкурки, спрайты, layout.

### Что НЕ blueprint'ить
- **Логика** движка (бой, физика, AI).
- **Логика** Canvas-экранов (рендер-цикл, hit-testing).
- Сам ScreenBlueprint-рендерер.

**Ядро — код. Обёртка — blueprint.**

### Scope v1
4 типа секций: header, stat, list, button. Только paths. Conditions — bool paths. 80% blueprint / 20% хардкод.

### Оценка
1-2 недели. **Когда:** Фаза 7.

---

## 9. MODDING PLATFORM (Фаза 5+)

**Философия:** платформа, не игра. Analogies: Minecraft, Skyrim, Factorio.

**Что готово (~60%):** модульная архитектура, Data-driven, Blueprint/Quest/Dialogue, EventBus, save-миграции, blueprint-fallback.

**Что нужно:** Мод-API (Kotlin Script + JSON), редакторы, документация, server tools, Steam Workshop.

**Что НЕ делать:** не закрывать API, не делать DLC, не игнорировать мододелов.

**Фишка blueprint'ов (4 слоя):**
1. Ты делаешь контент быстро.
2. Игра не ломается без контента.
3. Мододелы делают вместо тебя.
4. Процедурная генерация + LLM на том же языке.

Игра из продукта → в **экосистему**.

---

## 10. ПИРАТСТВО + ЦЕНООБРАЗОВАНИЕ

**Философия:** пиратство = free marketing.
Не DRM. Честная цена. Free demo (2-3 системы). Steam Workshop.

| Сценарий | Цена |
|---|---|
| Early Access | $10-12 |
| 1.0 | $18-22 |
| Definitive | $25-30 |

**$5 — ошибка.** Steam берёт 30%, tax ~20%.
**Правило:** цена = сигнал качества.

---

## 11. ТОН / СЕТТИНГ

**Серый космос** (Firefly, Expanse, KR2). Не оптимистичный, не grimdark.

**Что работает:** у каждого NPC своя правда, у каждой фракции интересы, у каждого выбора цена, мир не судит.
**Что плохо:** Starfield (скучно), Warhammer (утомляет), морализаторство.

**Усиление:** названия баров (Rust Bucket, The Last Drop), описания планет с лором, репутация с последствиями.

---

## 12. КЛЮЧЕВЫЕ ФАЙЛЫ

```
oncraft/
├── AI_CONTEXT.md
├── docs/
│   ├── TD-4-design.md         ← TD-4 (в работе)
│   ├── TD-15-design.md        ← TD-15 ✅
│   ├── TD-18-design.md        ← TD-18 L1+L4 ✅
│   └── combat-design-draft.md
│
├── :core, :entity-model, :template-model, :item-model, :inventory-model
├── :quest-model, :formula, :parser-qm, :parser-qmm, :engine
├── :galaxy-model (TypeAliases → :space-model), :galaxy-engine
├── :space-model               ← НОВОЕ (TD-4)
├── :grid-model                ← НА УДАЛЕНИЕ (TD-4.7)
├── :player-model, :player-engine, :mission-model, :mission-engine
├── :dialogue-model, :dialogue-engine
├── :blueprint-model, :blueprint-engine
├── :content-validator         ← TD-18
├── :system-state, :tick-model, :flight-engine
├── :event-model, :event-engine
├── :multiplayer-model, :multiplayer-engine (заглушка)
├── :save-model, :i18n, :ui-cli, :ui-desktop, :app
│
├── app/src/main/kotlin/org/oncraft/app/
│   ├── Main.kt, AppContext.kt (~700 строк, god object — TD-6c)
│   ├── source/ (10 File*Source)
│   └── system/SystemSession.kt, SystemSpawner.kt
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
│   ├── Severity.kt, FixHint.kt, FixAction.kt, ContentValidator.kt
│   ├── MissionValidator.kt, BlueprintValidator.kt
│   ├── FactionValidator.kt, DuplicateIdValidator.kt
│
├── tick-model/src/main/kotlin/org/oncraft/tick/model/
│   ├── GameTime.kt, TimeScale.kt, TickConfig.kt
│   ├── PausePolicy.kt, TickAccumulator.kt
│
├── i18n/src/main/resources/i18n/   ← РЕАЛЬНЫЙ runtime store
│   ├── messages_en.properties, messages_ru.properties
│
├── content/
│   ├── systems/*.json
│   ├── blueprints/*.json (11)
│   ├── blueprints/defaults/
│   ├── missions/*.json (4)
│   ├── dialogues/*.json (1)
│   └── factions/*.json (7)
│
└── app/src/main/resources/galaxy/milky_way.json
```

---

## 13. КОМАНДЫ

**GUI:**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
Get-Process java -ErrorAction SilentlyContinue | Stop-Process -Force
Remove-Item -Recurse -Force .\ui-desktop\build -ErrorAction SilentlyContinue
.\gradlew.bat clean build :ui-desktop:build --rerun-tasks
.\gradlew.bat :ui-desktop:run
```

**CLI:**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
Remove-Item -Recurse -Force .\app\build -ErrorAction SilentlyContinue
.\gradlew.bat clean build :app:installDist --rerun-tasks
chcp 65001
.\app\build\install\app\bin\app.bat
```

**Ожидаемо:**
```
Loaded 5 templates
Loaded 7 factions
Loaded 11 blueprints
Loaded 4 missions
Loaded 1 dialogues
```

---

## 14. ФИЛОСОФИЯ + ПОЗИЦИОНИРОВАНИЕ

### Философия

- **Модульность всего.**
- **Ядро прежде косметики.**
- **Маленькие шаги.** Один TD = один коммит.
- **Проверка на диске.** GigaCode врёт.
- **Одиночка не может всё.** Модули, мини-игры.
- **КР2-дух.**
- **Платформа, не игра.**
- **12-18 месяцев до 1.0.**
- **Играть каждые 2 недели.**
- **Серый космос.**
- **Пиратство — маркетинг.**
- **Кооп — MMO-style.** Player-owned saves.
- **Blueprint + fallback.**
- **Конструктор, не framework.**
- **Мир редактируемый.** Blueprint stateless, save stateful.
- **Ядро — код. Обёртка — blueprint.**
- **Миссии per-player.** Divinity-style.
- **Solo-first.**
- **MVP прежде всего.**
- **Sol — эталон, полигон — 4 системы.**

### Что хочет пользователь

- Космический симулятор в стиле КР2.
- Полёт в системе — не телепорт.
- Живой мир — NPC с целями, экономика.
- Мини-игры как в КР2.
- Кооп — solo и вместе. Прогресс не теряется.
- LLM — Director (Фаза 11).
- Тон: серый космос.
- 20-30 систем (после Sol-эталона).
- Идеал-класс корабль — цель за 50-100 часов *(открытый вопрос — §7.4)*.
- Learn-by-doing.
- Модульная архитектура, data-driven.
- Платформа для мододелов.
- Цена: $15-20.
- Пиратство — не проблема.

### Позиционирование

> **«Космическая RPG, где ты и до 3 друзей живёте свои истории в общем мире. У каждого свой корабль, свой прогресс, своя память. Летите вместе, разлетаетесь — никто не теряет ничего.»**

**Слоган:** *Your story. Their world. Both real.*

**Не говорить:** «открытый мир», «infinite content», «MMO», «реалистичная физика».
**Говорить:** «Space Rangers 2 spiritual successor», «co-op for 1-4 players», «grey cosmos», «player-owned saves», «modding from day 1».

**Правило:** фича, не поддерживающая позиционирование, — не в приоритете.

---

## 15. КОМАНДА

**Ты** — один человек. Техлид. Оркестрируешь AI.
**Claude** — архитектор. Даёт промты. Думает системно.
**GigaCode** — исполнитель. Часто ошибается. Ты **проверяешь**.

**Стиль:**
- Проверяешь каждую гипотезу (Get-Content).
- Отказываешься от «идеала» — «приемлемо» работает.
- Держишь архитектуру в голове.
- Не сорвёшься на контент.
- Дисциплина в приоритетах.
- Не выдумываешь механики — берёшь из AI_CONTEXT.

**Цель:** работающее ядро + платформа для модов.

---

*Обновлять при значительных изменениях.*
*Скидывать первым сообщением в новой сессии.*
*Версия: 2026-09-22 v4.9.*