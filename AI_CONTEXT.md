# OnCraft — AI Context (2026-09-26, v5.5)

> Скидывать первым сообщением в новой сессии.
> Обновлён: TD-20.0d.6/d.7, TD-20.0e.2, TD-20.0g закрыты.
> v5.5: Float-путь везде (камера, корабли, планеты, луны, станции),
> autopilot с Float-целью + deadzone + overshoot + lead pursuit,
> спрайты планет/корабля/солнца/лун, облака на HABITABLE, фон с параллаксом,
> debug-визуализация убрана, луны Марса/Юпитера замедлены.

## TL;DR

- **Проект:** OnCraft — космическая RPG в духе Space Rangers 2 + LLM + кооп.
- **Путь:** `C:\Users\User\IdeaProjects\oncraft`
- **Стек:** Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, Compose Desktop 1.7.3
- **Терминал:** PowerShell 5.1, UTF-8 через `chcp 65001`
- **Состояние:** 47 модулей, 1100+ тестов, играбельный GUI (спрайты, плавность на zoom 30), 6 систем, combat model
- **Фазы:** 0 ✅, 1 ✅, 2 ✅, 3 🟡 (Бой — модель + GUI UX готовы, overlay боя следующий)
- **Закрыто:** TD-6a, TD-15, TD-18 (100%), TD-4 (95%), TD-27, TD-8 (95%), TD-19, TD-20.0a, TD-20.0b-debug, TD-20.0c.1/d/e/g
- **Отменено:** TD-5 (@JsonCreator — правило было неверным).
- **Следующее:** TD-20.0c.2 (overlay боя) → TD-20.1 (стрельба)
- **Три слоя:** алгоритм (код) / профиль (data) / контент (data). См. §2.0.
- **Ядро проекта:** модульность всего. Любой элемент — blueprint. Собери что хочешь быстро.
- **Позиционирование:** «Space Rangers 2 + кооп». Не MMO. Платформа, не игра.
- **Особенность:** flash-модель ошибается → проверять Get-Content. UI тестирует ТОЛЬКО пользователь.

---

## 1. ЧТО РАБОТАЕТ

**Ядро:** квесты (.qm/.qmm), формулы, i18n EN+RU, галактика (6 систем), NPC, blueprint'ы (11), миссии (4), диалоги, player state, save/load (format v1), EventBus (18+ типов).

**Орбиты и луны:** детерминированы от tick, `positionAt(tick)`, `positionAtFloat(tick)`, landing end-to-end, breadcrumb с луной.

**Flight:** векторный автопилот, lead pursuit (Float), render interpolation, `canLand` + проверка дистанции, `safeSpeed`.

**Tick/FPS (TD-15 ✅):**
- `TickConfig` (30 Hz logic / 60 FPS render).
- `TickAccumulator` — чистая функция step(gameSpeed).
- `PausePolicy` enum в :tick-model.
- HUD: кнопки скорости + Pause/Resume.

**Content validation (TD-18 100% ✅):**
- Модуль `:content-validator`.
- `ContentSnapshot`, `ValidationIssue`, `ValidationReport`, `Severity`, `FixHint`, `FixAction`.
- Валидаторы: `MissionValidator`, `BlueprintValidator`, `FactionValidator`, `DuplicateIdValidator`, `DialogueValidator`.
- Интеграция в `AppContext`: fail-safe, skip битого, warning в stderr.
- `PlayerState.brokenRefs` — save не вайпается, только помечается.

**Единая модель (TD-4 95% ✅):**
- Модуль `:space-model` — единая модель системы.
- `StarSystem`, `Planet`, `Moon`, `CelestialBody`, `Orbit`, `GridNavigator`, `JumpPoint`, `StationLocation`, `AsteroidField`, `Facility`, `PlanetType`, `GalaxyCoordinates`.
- `:grid-model` удалён.

**6 систем пересобраны** (единый JSON): Sol, Alpha Centauri, Sirius, Tau Ceti, Ironhold, Blackwater.

**Корабли и модули (TD-8, TD-19):**
- `Slot` + `SlotType` в :entity-model (универсальные — корабль, станция, планета).
- `ShipBlueprint`: maxSlots, slots, baseMass, holdCapacity, image (AssetRef).
- `ShipInstance`: slots, installedModules, slotAt(index).
- `ModuleBlueprint`: id, name, type (SlotType), tier, hp, energyCost, stats, image, weaponSpec.
- `WeaponSpec`: damage, range, fireRate, projectileSpeed, initiative, critSystemBias, autoRetarget, overdriveEffect.
- `ModuleRegistry` + `FileModuleSource` (content/modules/).
- `PlayerState.Active`: ships (List<ShipInstance>), activeShipId, legacy ship, computed activeShip.
- 3 JSON-модуля: laser_mk1, shield_mk1, missile_light.

**Asset-fallback (TD-8.1):**
- `AssetRef` (custom, standard) + `AssetRegistry` (fallback chain: custom → standard → default[type] → error).
- `content/blueprints/defaults/*.json` — 5 файлов (ship, module, planet, station, npc).

**Плавность и Float-путь (TD-20.0d.6/d.7/g):**
- Float-путь везде: `Planet.positionAtFloat`, `Moon.positionOfMoonFloat`, `Orbit.positionAtFloat`, `StationLocation.positionAtFloat`.
- `ShipInSpace`: `positionFloat` (coordinates + fractionalAccum), `targetFloatX/Y`.
- `CameraState`: `resolveCenter(Pair<Float,Float>?)`, `worldToScreenFloat`.
- `RenderState`: `interpolateShipFloat`, `interpolateCelestial`, `currentAlpha()`.
- `FlightEngine.autopilotTick`: Float-цель, deadzone 2.0, overshoot detection, maxTurnRate PI/16.
- `SystemSession`: `resolveTargetFloat`, `leadPositionFloat` (гибрид с прямой целью < 5).
- Спрайты (PNG + Kenney fallback): drawSpriteAt через `DrawScope.translate` (sub-pixel).

**Combat (TD-20.0a + TD-20.0b-debug):**
- `:combat-model`: CombatState, CombatPhase (IDLE/PLANNING/RESOLVING), CombatPlan.
- `:combat-engine`: CombatSession (жизненный цикл фаз), CombatEngine (tick через FlightEngine).
- CLI debug-команды: combat.start, combat.waypoint, combat.ready, combat.resolve, combat.status, combat.end.
- docs/TD-20-design.md — полный combat design.

**GUI UX (TD-20.0c.1 / 20.0c.1b / 20.0c.1c):**
- SystemMapView: камера следует за игроком.
- Zoom колесом: 0.3x .. 30x, pointScale 0.5x .. 30x.
- ПКМ + drag — панорама. ЛКМ click — waypoint. Double-ЛКМ — снять паузу + авто-посадка.
- Клик по планете в радиусе 8 → автоподлёт/посадка. Луна в радиусе 5.
- Нет границ карты.
- Все pointerInput используют rememberUpdatedState (stale-state fix).

**Визуал (TD-20.0e.2):**
- Спрайты планет: habitable.png, desert.png, lava.png, Kenney planet02/03/05/06/07 fallback.
- Облака (clouds.png) только у HABITABLE, вращаются.
- Спрайт корабля игрока: ships/player.png, поворот по velocity (headingDegreesFor).
- Спрайт солнца: stars/sol.png.
- Фон: backgrounds/galaxy.jpg с параллаксом 0.6, запас 1.8x.
- AssetLoader: кэш ImageBitmap, root из oncraft.assets.dir.
- Sprite rotation: rotate(degrees, pivot) через DrawScope.

**Луны Марса/Юпитера (TD-20.0g):**
- Phobos: radius 20, periodTicks 600. Deimos: 35/1800.
- Io: 45/900. Europa: 60/1800. Ganymede: 75/3200. Callisto: 90/5400.
- Reference: Luna (Земля) 50/3240.

**CLI = отладка. GUI = игра.**

---

## 2. КЛЮЧЕВЫЕ АРХИТЕКТУРНЫЕ РЕШЕНИЯ

### 2.0 Определение проекта и три слоя

**Модульность всего. Редактируемый UI поверх. Собери что хочешь быстро.**

| Слой | Что | Кто меняет |
|---|---|---|
| **Алгоритм** | Как работает: pathfinding, target selection, combat math, physics | Только я (код) |
| **Профиль** | Параметры: aggression, accuracy, weights, threshold | Моддер / я (JSON) |
| **Контент** | Кто есть кто: какой NPC, какая система | Моддер / я (JSON) |

**Правило:** поведение — код. Параметры поведения — профиль. Объекты — контент.

**Слоты — универсальный механизм.**
- Слот = `{ type, index, position, locked, unlockCost? }`.
- `maxSlots: Int` в blueprint — сколько показывается.
- Любое число слотов любого типа.

**Каждый элемент — blueprint:**
галактика, системы, планеты, луны, базы, корабли, корпуса,
модули, оружие, артефакты, скиллы, персонажи, AI профили, UI.

**Fallback chain:** `custom → standard → default[type] → crash`.

**Граница:** ядро (код) — обёртка (blueprint). Игрок/мододел меняет вид, не механику.

**Модель:** Minecraft / Skyrim / Factorio / RimWorld.

**Правило трёх:** паттерн появился 3 раза → data-driven.

### 2.1 Мини-полигон: Sol + 3-4 системы

**Sol — vertical slice. Эталон. Reference для мододелов.**

**Мини-полигон (4 системы):** Sol, Alpha Centauri, Sirius, Ironhold.

**Когда:** Sol полируется параллельно. Расширение — после проверки формул.

### 2.x Blueprint taxonomy — три уровня

1. **Content blueprint** (`content.blueprint`) — Ship/Module/Weapon/SystemBlueprint, AiProfile. Immutable.
2. **Asset blueprint** (`asset.blueprint`) — AssetRef { custom, fallback }.
3. **UI blueprint** (`ui.blueprint`) — ScreenBlueprint. Fallback → hardcoded Compose.

**Blueprint stateless. Save stateful.** Исключение: миссии — stateful.

**Template ≠ instance.**

### 2.y :content-validator

- `ContentSnapshot` — snapshot ids.
- `ValidationIssue` / `ValidationReport` / `Severity` / `FixHint` / `FixAction`.
- L1 startup: skip битого, warning в stderr.
- L4 save: `PlayerState.brokenRefs`.
- **Никогда не вайпать save. Всегда repair.**

### 2.z :space-model — единая модель системы

**Единый JSON на систему.** Никакого дублирования grid/galaxy.

**Координаты:**
- `Coordinates` (Int) — внутрисистемные.
- `GalaxyCoordinates` (Double) — межсистемные.

**Eager-load:** `FileGalaxySource` подтягивает полные StarSystem из `content/systems/<id>.json`.

**Float-путь:** для интерполяции и плавности — `positionAtFloat`/`positionOfMoonFloat` (Int не интерполируется — квантование).

---

## 3. ПРАВИЛА ПРОЕКТА

**Сериализация:**
- **@JsonCreator + @JsonProperty — рекомендованы для всего сериализуемого.**
- **Для `private constructor` — обязательны.**
- **Сетевая совместимость:**
  - Новое поле → **default value обязательно**.
  - Удаление поля → **save/packet migration**.
  - Новое значение enum → **только в конец**.
  - Nullable mismatch — явный `?`.
  - `FAIL_ON_UNKNOWN_PROPERTIES = false` — уже есть.
  - **Версия протокола — явное поле `version: Int` в пакете (TD-35).**
- **@get:JsonIgnore** на computed getters.

**Общие:**
- Только ASCII в CLI и properties.
- Плейсхолдеры {0}, не %s.
- Иммутабельные состояния.
- Имена тестов — только буквы/цифры/подчёркивания.
- Не вызывать движки из Compose напрямую. Только через `ctx`.
- **1 баг = 1 коммит.**
- **Design note перед реализацией сложных TD.**
- **Recon перед сложными шагами.**

**Инструменты:**
- НЕ использовать PowerShell для `.properties` / JSON / `.kt` / `.md` (ломает BOM/encoding).
- **Быстрый цикл сборки:**
  - Код изменил: `gradlew :app:installDist` (3-10 сек) или `gradlew :ui-desktop:run`.
  - JSON изменил: `gradlew :app:processResources :app:installDist`.
  - `clean` + `--rerun-tasks` — **только после git pull / смены build.gradle.kts**.
  - `:app:run` **НЕ работает** для CLI (CWD = app/), только `installDist` + `.bat`.
  - `:ui-desktop:run` работает из корня.
- Закрыть GUI перед clean.
- **GigaCode / flash галлюцинируют** — всегда `Get-Content` из диска.
- **НЕ трогать `core/src/main/resources/messages_*.properties`** (мёртвый store).
- Не перезаписывать файлы целиком без запроса.
- Не долбить GigaCode 5+ итераций.
- **В KDoc/комментариях НЕ использовать последовательность `/*`** — ломает парсер Kotlin.
- **Логи в hot path (рендер) — только редкие счётчики (раз в 100ms).** Иначе блокируют UI-поток.

**Архитектурные инварианты:**
- Не хардкодить tick rate — `TickConfig.LOGIC_HZ` единственный источник.
- **Не путать логику и визуал.**
- **Не выдумывать механики.**
- Не давать щиту энергию — щит это HP + % блок.
- **Не blueprint'ить логику** Canvas-экранов — только обёртку.
- **Ядро — код. Обёртка — blueprint. Поведение — код. Параметры — профиль.**
- **Float-путь для интерполяции — обязательно.** Int-координаты не интерполируются.
- Blueprint stateless. Миссии stateful.

**Кооп-инварианты:**
- **Не считать бой на клиентах** — только хост.
- **Не делать автоматических таймаутов в коопе** — хост вручную.
- Мир физический — единый, хоста.
- **Миссии per-player. Никакой сшивки.**
- **Planning: все жмут «Готов». Force-continue — спец. кнопка хоста, только аварийно, логируется.**

**Продуктовые:**
- Не продавать за $5.
- Не делать DRM.
- Не обещать LLM как primary hook.
- Не ломать tone — «серый космос».
- Не начинать кооп до боя.
- Solo-first.

---

## 4. ТЕХНИЧЕСКИЕ ДОЛГИ

### ✅ ЗАКРЫТО
TD-1b, TD-1c, TD-2, TD-3, TD-6a, TD-15 (100%), TD-16, TD-18 (100%), TD-27, TD-29, TD-30, TD-31, save reset v1, TD-4.1–4.5, 4.7, 4.8, TD-8.1–8.4c, TD-8.6, TD-8.8, TD-19, TD-20.0a, TD-20.0b-debug, TD-20.0c.1, TD-20.0c.1b, TD-20.0c.1c, TD-20.0d.6, TD-20.0d.7, TD-20.0e.2, TD-20.0g, TD-4.7c-lite.

### ❌ ОТМЕНЕНО
**TD-5** — правило «не @JsonCreator в data-классах» было неверным.

### 🟠 В РАБОТЕ / ОСТАТКИ

**TD-4.6:** `Galaxy.systems: Map` → `systemIds: List` (lazy для сети). Отложено до TD-35. 2-3 ч.

**TD-18 (остаток 0%, всё закрыто).**

### 🔴 СЛЕДУЮЩЕЕ

**TD-20.0c.2: Combat GUI overlay.** Кнопка «Готов», фаза (IDLE/PLANNING/RESOLVING), waypoint в бою, auto-pause каждые 3 сек, force-continue. 1-2 дня, 🟢.

**TD-20.1: Стрельба.** Орудия, цели, клик-клик. Выстрел по инициативе. Урон в корпус. Auto-retarget: заглушка. 3-4 дня.

**Спрайты NPC (опционально, до боя):** использовать Kenney enemies. 1-2 часа.

**Control scheme redesign (по UX КР2):** ПКМ pan, ЛКМ waypoint, double-клик посадка/пауза. Частично сделано в TD-20.0c.1b.

### 🟠 АРХИТЕКТУРНЫЙ ДОЛГ

- **TD-6b:** дорефакторить QuestCli. После боя.
- **TD-6c:** AppContext god object → builder. После боя.
- **TD-7:** safeSpeed формула. 4 часа.
- **TD-35:** Co-op. 4.5–5.5 недель, 🟡.
- **TD-36:** UI Blueprint. 1-2 недели.
- **TD-8.4a-gui:** В GUI не задан `oncraft.modules.dir` — `Loaded 0 modules`. Не блокер до TD-20.4. 30 мин.

### 🟡 ФИЗИКА / ГЕЙМПЛЕЙ

TD-9 (game_time save), TD-10 (WorldTick), TD-17 (canLand хрупко), TD-21 (player stats).

**Save (уточнения — не сейчас):**
- Save-1: автосейв (2-3 ч).
- Save-2: ротация save (1-2 ч).
- Save-3: content version в save (2-3 ч).
- Save-4: Save UI (4-6 ч).
- **Принцип:** player save священен. Broken-flag, не delete.

### 🟢 ФИЧИ (после боя)

TD-22 (магазин), TD-23 (экономика), TD-24 (AI NPC), TD-25 (типы систем), TD-26 (zoom), TD-28 (moon facilities).

### 🎨 ВИЗУАЛ

TD-32 (спрайты планет — ✅ сделано для 3 типов), TD-33 (спрайты кораблей — ✅ игрок, NPC ждут), TD-34 (чёрная дыра/пульсар).

**Остаётся:** спрайты NPC (Kenney enemies), спрайты остальных типов планет (ICE/OCEAN/ROCKY — сейчас Kenney fallback), астероиды, кометы.

### Открытые (не блокирует)

- **TD-8.x:** идеал-класс — сущность или «самый большой корпус»?
- **TD-20.x:** пресеты энергии — сколько, как переключаются.
- **TD-20.x:** overdrive-эффекты кроме штрафа.
- **TD-20.x:** лут в коопе.
- **TD-21:** список навыков пилота.
- **TD-35:** двое в разных системах, один вступает в бой.
- **TD-36:** глубина blueprint'а обёрток Canvas.

---

## 5. ПОРЯДОК РАБОТ

**Фазы (порядок):**
1–8. ✅ (TD-15, TD-18, TD-4, TD-8, TD-19, TD-20.0a, TD-20.0b-debug, TD-20.0c.1 закрыты).
9. ✅ TD-20.0c.1b/1c (control scheme + интерполяция).
10. ✅ TD-20.0d.6/d.7 (float-путь, плавность).
11. ✅ TD-20.0e.2 (спрайты, фон, облака).
12. ✅ TD-20.0g (autopilot float + луны + уборка).
13. **TD-20.0c.2** (1-2 дня): overlay боя в GUI.
14. **TD-20.1** (3-4 дня): стрельба → **первая видимость.**
15. **TD-20.2–20.6** (2-3 недели): доработка боя.
16. **После боя** (4-6 нед): TD-6b, TD-6c, TD-36, TD-22, TD-8.5.
17. **Живой мир** (4-6 нед): TD-23, TD-24, TD-21, TD-25, TD-26, TD-28.
18. **Контент** (месяцы): 20-30 систем.
19. **Кооп** (4.5–5.5 нед, 🟡): TD-35.
20. **Director + LLM** (8-10 нед).
21. **UI полный** (7-9 нед): TD-36.
22. **Network + Platform** (2-3 мес).

**До играбельного боя с GUI: 1-2 недели.**
**До Steam-готов: 3-5 месяцев.**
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

### 6.2 Миссии — личные. Мир — общий. Divinity-style.

A прошёл → у A NPC спасён. B ещё ищет → у B пропал. **Оба видят свои версии.** Никакой сшивки.

**`once_global` УБРАН.** Остаётся: `repeatable`, `once_per_player`.

### 6.3 Save — у каждого свой

Хост вылетел → B продолжает solo.

### 6.4 History log
Append-only + merge по timestamp+eventId.

### 6.5 Quest scope (counter, не флаг)

- **`QuestState.completedCount: Int`** — сколько раз пройдено.

### 6.6 LLM-роли
Нарратор / Директор / Бортовой. Только на хосте. Сшивка миссий убрана.

### 6.7 Anti-cheat — НЕТ
Друзья, не ММО.

### 6.8 Пауза, время, AFK

Время ОБЩЕЕ. Скорость — только хост.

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
11. Planning: все жмут «Готов». Force-continue — кнопка хоста, логируется.

### 6.11 Что заложено (~50%)
playerId, PlayerState отдельно, NpcRelation, EventBus, SaveMigrator, suspend API, MultiplayerEngine каркас.

---

## 7. COMBAT DESIGN

Полный design doc: `docs/TD-20-design.md` (240+ строк). Здесь — резюме.

### 7.0 Философия
**Пошаговый, тактический, инженерный.** Три слова: энергия, повреждения, кооп.

**Кривая сложности:**
- Ранняя: 1-2 модуля — как КР2.
- Середина: 3-5 — выбор «что питать».
- Лейт: 6-10+ — микроменеджмент, пресеты, overdrive.

**Проверка fun: после TD-20.0, до TD-20.1. Если скучно — стоп.**

### 7.1 Референс: Space Rangers 2
**Берём:** пошаговый, автонаведение, инициатива, HP=грузоподъёмность.
**Не берём:** QWER, ручное наведение, real-time, 100+ кораблей.

### 7.2 Энергия: Реактор + модули
- Реактор — модуль с ёмкостью N.
- **Каждый модуль потребляет M** (per-weapon energyCost).
- Сломанный (HP=0) — не потребляет.
- **Ползунок per-weapon.**
- **Пресеты: PowerProfile в JSON.**
- **Overdrive:** `overdriveTolerance`, `overdriveDecayCurve`. Штраф — вывод модуля.

**Щит:** модуль с HP. Пока HP > 0 — блокирует X%.

### 7.3 Модульные повреждения + ремонт
- Попадания бьют в конкретную систему (случайно, с шансом).
- Модуль 0 HP = не работает.
- Ремонт в бою — только через модули (TD-20.1).
- Ремонт в доке за кредиты.
- Auto-retarget при смерти цели — default off, флаг per-weapon.

**Модулебьющие орудия:** `critSystemBias` у WeaponSpec. 0.0 = чисто корпус. 0.5+ = тактика. Не отдельная механика — параметр оружия.

### 7.4 Корпус и слоты

**Гибкие слоты:** `maxSlots`, `slots: [{type, index, x, y, locked, unlockCost?}]`. Любое число.

### 7.5 Модули
**Базовые:** двигатель, бензобак, щит, радар, сканер.
**Боевые:** оружие ×N, реактор, регенератор, робот.
**Специальные:** захват, артефакты.

### 7.6 Структура боя — Plan/Resolution + Auto-pause

**Формат:** такт 3 сек (`COMBAT_TICK_SECONDS`), auto-pause после такта.

**Цикл:**
1. **Planning (пауза).** Все игроки параллельно отдают приказы.
2. **Все «Готов»** → хост фиксирует входы.
3. **Resolution (3 сек).** Анимация.
4. **Конец** → auto-pause → PLANNING.

**Planning:**
- **Манёвр:** клик по точке → превью траектории.
- **Оружие:** клик-клик. Флаг автобоя: per-weapon toggle.
- **AI заполняет пустое.**
- **Игрок видит результат AI до «Готов» и может править кликом.**

**Resolution:**
- Орудия стреляют по инициативе (`weapon.initiative`).
- **Same initiative → одновременное разрешение.**
- **Overkill не стреляет.**
- **Цель умерла до выстрела:** autoRetarget: false → не стреляет. true → reacquire.
- RNG seeded `(turnNumber, actorId, weaponId, targetId)`.

**Kill credit:** добившее орудие. Same-init → пропорция.

### Триггеры боя и паузы

**Начало боя:** урон по игроку. Принудительная пауза → PLANNING. Не кнопка.
TD-20.0: вход через debug-команду `combat.start`.

**Пауза для лута:** если не отжата пауза, авто-pause после такта.

**Наведение оружия:** игрок наводит сам, если `autoRetarget = false`. Иначе AI.

### 7.7 Weapon targeting UI — клик-клик
1. Клик на орудие → зелёное. 2. Клик на врага → наведено. 3. Ещё клик → оба. 4. «Готов». 5. Отмена — весь Planning.

### 7.8 Модули-визуал (asset-system)
`image { custom, fallback }`. Fallback: custom → standard → default[type] → crash.

### 7.9 Кооп-пошаговый бой
2-4 игрока. Роли emerge. Время общее. AFK — §6.8.

### 7.10 Формула
**A + B = C.** Энергия + повреждения = роль в коопе.

### 7.11 Решённые вопросы

| Вопрос | Решение |
|---|---|
| Такт | 3 сек |
| Auto-pause | Да, после такта |
| Manual pause | Любой игрок, в любой момент. Визуальный фриз |
| Planning | **Параллельный.** |
| Start | Все жмут «Готов». Force-continue — кнопка хоста, логируется |
| Auto-continue | Настройка лобби, дефолт OFF |
| Инициатива | Только от оружия |
| Same init | Одновременное разрешение |
| Kill credit | MVP: добившее. Same-init → пропорция |
| Overkill | Не стреляет |
| Auto-target tie | Distance → ID → RNG |
| Энергия | Per-weapon, ползунок |
| PowerProfile | Early = 1 ползунок, late = per-weapon |
| Overdrive | Параметры профиля |
| Перегрев | ❌ Нет |
| Автонаведение | Флаг per-weapon, default off |
| Ремонт в бою | Только через модули (TD-20.1) |
| Сетевой контракт | §7.13 |
| AI | Один AIPilot |
| RNG seed | `(turnNumber, actorId, weaponId, targetId)` |
| Инерция | TD-20.1 (fun-риск) |

### 7.12 MVP-scope vs Post-combat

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
| Auto-retarget | Заглушка | Реализовано |
| Overdrive | Штраф-вывод | Реальные эффекты |
| Коллизии | Нет | Есть |
| AiProfile | aggression, accuracy, retreat | Расширенные |

### 7.13 Сетевой контракт боя
1. Хост-авторитет. 2. Seed RNG: `(turnNumber, actorId, weaponId, targetId)`. 3. Resolve-then-render. 4. Скорость — только хост. 5. Planning без таймаута. 6. Auto-continue дефолт OFF. 7. Manual pause — любой. 8. Force-continue — только хост. 9. Отмена — только Planning. 10. Kill credit по инициативе.

### 7.14 AI Profile — алгоритм / профиль

**Один AIPilot для всего:** NPC, автобой, бортовой, reacquire.

**AiProfile (JSON):** aggression, accuracy, reaction_ticks, retreat_hp_percent, target_priority, weapon_preference.

**Что в код:** target selection, retreat threshold, reaction delay.
**Что в профиль:** параметры (5-8).
**Fallback:** `default:npc`.

### 7.15 Порядок реализации TD-20

1. **TD-20.0:** Skeleton. CombatState, CombatPlan, CombatTick. Planning. «Готов». Resolution — корабли летят, без оружия. Manual pause. Force-continue. **Проверка fun.** ✅ Модель + CLI + GUI UX готовы.
2. **TD-20.0c.2:** GUI overlay (в работе).
3. **TD-20.1:** Стрельба. Орудия, цели, клик-клик. Выстрел по инициативе. Урон в корпус. Overkill: не стреляет. Auto-retarget: заглушка.
4. **TD-20.2:** Инициатива. Same-init → одновременное. Kill credit. Tie-break.
5. **TD-20.3:** Энергия. Реактор, ползунки per-weapon + PowerProfile. Overdrive: штраф.
6. **TD-20.4:** Повреждения. Попадание в модуль. 0 HP = off. UI.
7. **TD-20.5:** AI. AIPilot, AiProfile, fallback. Флаг автобоя. AI заполняет пустое. Reacquire.
8. **TD-20.6:** Edge cases, баланс, animation.

**MVP: ~4-5 недель.**

**Открытые вопросы:** пресеты, overdrive-эффекты, лут в кооп, идеал-класс, коллизии.

---

## 8. UI BLUEPRINT (TD-36)

### Решение
`ScreenBlueprint` — JSON. Один `BlueprintRenderer`.

### Что blueprint'ить
Меню, списки, формы, диалоги. PlanetScreen, FacilityScreen, MissionScreen, QuestListScreen.
**Обёртки Canvas:** SystemMap, GalaxyMap, бой — темы, шкурки, спрайты.

### Что НЕ blueprint'ить
**Логика** движка. **Логика** Canvas-экранов. Сам ScreenBlueprint-рендерер.

**Ядро — код. Обёртка — blueprint.**

### Scope v1
4 типа секций: header, stat, list, button. Только paths. 80% / 20% хардкод.

### Оценка
1-2 недели. **Когда:** Фаза 7.

---

## 9. MODDING PLATFORM (Фаза 5+)

**Философия:** платформа, не игра.

**Что готово (~65%):** модульная архитектура, Data-driven, Blueprint/Quest/Dialogue, EventBus, save-миграции, blueprint-fallback, AI Profile, универсальные слоты.

**Что нужно:** Мод-API (Kotlin Script + JSON), редакторы, документация, server tools, Steam Workshop.

**Фишка blueprint'ов (4 слоя):**
1. Ты делаешь контент быстро.
2. Игра не ломается без контента.
3. Мододелы делают вместо тебя.
4. Процедурная генерация + LLM на том же языке.

**Игра → в экосистему.**

---

## 10. ПИРАТСТВО + ЦЕНООБРАЗОВАНИЕ

**Философия:** пиратство = free marketing. Не DRM. Честная цена. Free demo. Steam Workshop.

| Сценарий | Цена |
|---|---|
| Early Access | $10-12 |
| 1.0 | $18-22 |
| Definitive | $25-30 |

**Правило:** цена = сигнал качества.

---

## 11. ТОН / СЕТТИНГ

**Серый космос** (Firefly, Expanse, KR2).

**Что работает:** у каждого NPC своя правда, у каждой фракции интересы, у каждого выбора цена.
**Что плохо:** Starfield (скучно), Warhammer (утомляет), морализаторство.

**Усиление:** названия баров (Rust Bucket, The Last Drop, Proxima Bar), описания планет с лором, репутация с последствиями.

**Управление (по UX КР2):**
- ПКМ + drag — панорама карты.
- ЛКМ по пустому — waypoint.
- ЛКМ по планете — летит, не садится.
- Двойной ЛКМ по пустому — отжимает паузу, летит.
- Двойной ЛКМ по планете — автопилот + авто-посадка.
- Двойной ЛКМ по своему кораблю — камера центрируется.
- Колесо — zoom.
- Space — пауза (планируется).
- Enter — «Готов» (планируется).

Цель: мышечная память игрока КР2 работает в OnCraft.

---

## 12. КЛЮЧЕВЫЕ ФАЙЛЫ

```
oncraft/
├── AI_CONTEXT.md
├── docs/
│   ├── TD-4-design.md, TD-15-design.md, TD-18-design.md
│   ├── TD-20-design.md          ← полный combat design
│   └── ...
│
├── :core, :entity-model, :template-model, :item-model, :inventory-model
├── :quest-model, :formula, :parser-qm, :parser-qmm, :engine
├── :galaxy-model (TypeAliases → :space-model), :galaxy-engine
├── :space-model                 ← единая модель (TD-4)
├── :player-model, :player-engine, :mission-model, :mission-engine
├── :dialogue-model, :dialogue-engine
├── :blueprint-model, :blueprint-engine
├── :combat-model, :combat-engine   ← TD-20.0a
├── :content-validator           ← TD-18
├── :system-state, :tick-model, :flight-engine
├── :event-model, :event-engine
├── :multiplayer-model, :multiplayer-engine (заглушка)
├── :save-model, :i18n, :ui-cli, :ui-desktop, :app
│
├── entity-model/.../Slot.kt, SlotType.kt           ← TD-8.2
├── system-state/.../ShipInSpace.kt                 ← positionFloat, targetFloatX/Y
│
├── blueprint-model/.../ModuleBlueprint.kt, ModuleRegistry.kt, WeaponSpec.kt, AssetRef.kt
├── blueprint-engine/.../AssetRegistry.kt           ← TD-8.1
│
├── combat-model/.../CombatState.kt, CombatPhase.kt, CombatPlan.kt
├── combat-engine/.../CombatEngine.kt, CombatSession.kt
│
├── ui-cli/.../handler/CombatHandler.kt             ← CLI debug
├── ui-desktop/.../SystemMapView.kt                 ← TD-20.0c.1/d/e/g
├── ui-desktop/.../Main.kt                          ← onWorldClick/onWorldDoubleClick
├── ui-desktop/.../render/RenderState.kt            ← Float-интерполяция
├── ui-desktop/.../render/CameraState.kt            ← Float-центр
├── ui-desktop/.../render/AssetLoader.kt            ← TD-20.0e.2
├── flight-engine/.../FlightEngine.kt               ← Float-autopilot, maxTurnRate PI/16
├── app/.../source/FileModuleSource.kt, FileAssetDefaultsSource.kt
│
├── i18n/src/main/resources/i18n/   ← РЕАЛЬНЫЙ runtime store
│
├── content/
│   ├── systems/*.json (6)
│   ├── blueprints/*.json (11)
│   ├── blueprints/defaults/ (5)
│   ├── modules/*.json (3)
│   ├── missions/*.json (4)
│   ├── dialogues/*.json (1)
│   ├── factions/*.json (7)
│   └── assets/
│       ├── backgrounds/galaxy.jpg
│       ├── planets/{habitable,desert,lava,clouds}.png
│       ├── ships/player.png
│       ├── stars/sol.png
│       ├── kenney_planets/                      ← fallback
│       └── kenney_space-shooter-remastered/     ← fallback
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

**Быстрый цикл:**
- Код изменил: `gradlew :app:installDist` (3-10 сек).
- JSON изменил: `gradlew :app:processResources :app:installDist`.
- `clean` + `--rerun-tasks` — только после git pull / смены build.gradle.kts.

**Ожидаемо:**
```
Loaded 5 templates
Loaded 7 factions
Loaded 11 blueprints
Loaded 3 modules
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
**Часов 100:** большой корпус, 6+ орудий, пресеты, свои истории.

**Кор — цикл: летаешь → решаешь → дерёшься → растёшь.**

### Потенциал

- **50k–500k копий** при удаче.
- Ниша: фанаты KR2 + кооп-RPG + мододелы.

**Что убьёт:**
1. Не дойдёшь до релиза.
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
- **Проверка на диске.** GigaCode/flash врёт.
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
- **Слоты универсальные.**
- **Миссии per-player.**
- **Solo-first.**
- **MVP прежде всего.**
- **Sol — эталон, полигон — 4 системы.**
- **Правило трёх.**
- **Правило можно отменить, если оно неверное** (TD-5).
- **UI тестирует ТОЛЬКО пользователь.** Модель не оценивает визуал.
- **Float-путь для интерполяции — обязательно.** Int → рывок.
- **Stale state в pointerInput — классический баг Compose.** `rememberUpdatedState`.
- **Debug-визуализация** (стрелки/крестики) — рисовать для диагностики, убирать после теста.
- **Логи в hot path — только редкие счётчики (раз в 100ms).**
- **Знаешь, что хочешь.** Vision-driven development.
- **Строишь не игру — способ делать игру.**

### Что хочет пользователь

- Космический симулятор в стиле КР2.
- Полёт в системе — не телепорт.
- Живой мир — NPC с целями, экономика.
- Мини-игры как в КР2.
- Кооп — solo и вместе.
- LLM — Director (Фаза 11).
- Тон: серый космос.
- 20-30 систем.
- Идеал-класс корабль.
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
**GigaCode / flash** — исполнитель. Часто ошибаются. Ты **проверяешь**.

**Стиль:**
- Проверяешь каждую гипотезу (Get-Content).
- Отказываешься от «идеала» — «приемлемо» работает.
- Держишь архитектуру в голове.
- Не сорвёшься на контент.
- Дисциплина в приоритетах.
- Не выдумываешь механики.
- **Знаешь, что хочешь.** Vision-driven development.
- **Строишь не игру — способ делать игру.**
- **Можешь отменить собственное правило, если оно неверное.**

**Цель:** работающее ядро + платформа для модов.

---

*Обновлять при значительных изменениях.*
*Скидывать первым сообщением в новой сессии.*
*Версия: 2026-09-26 v5.5.*