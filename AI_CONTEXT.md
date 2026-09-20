# OnCraft — AI Context

> Скидывай первым сообщением в новой сессии. Обновлено: 2026-09-20.
> Фаза 1 — ЗАКРЫТА. Фаза 2 — ЗАКРЫТА. GUI (2.5-2.10) — работает.

## TL;DR

- **Проект**: OnCraft — космическая RPG в духе Space Rangers 2. Kotlin/JVM, data-driven.
- **Путь**: `C:\Users\User\IdeaProjects\oncraft`
- **Стек**: Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, Compose Desktop 1.7.3
- **Терминал**: Windows PowerShell 5.1, UTF-8 через `chcp 65001`
- **Состояние**: 45+ модулей, 800+ тестов, играбельный CLI + GUI (Compose Desktop).
- **Фаза 1**: ✅ закрыта (Blueprint + Пространство).
- **Фаза 2**: ✅ закрыта (LOD, persistent NPC, reputation, factions).
- **GUI 2.5-2.10**: ✅ работает (полная петля: galaxy → system → planet → facility → dialogue → quest/mission).
- **Локализация 2.8**: ✅ закрыта (EN + RU end-to-end).
- **Миссии 2.9-2.10**: ✅ закрыты (Available/Active/Completed, rewards, HUD destination, GalaxyMap markers).
- **Следующее**: 2.10d (контент — 5 квестов + 10 диалогов) или Фаза 3 (бой).
- **Особенность**: работаем через GigaCode. Ошибается — проверяем Get-Content.

---

## 1. Проект

**Тип**: космический симулятор + RPG в духе КР2.
**Стек**: Kotlin 2.1.20, JVM 17, Gradle 8.13 (Kotlin DSL), Jackson 2.18.2, JLine 3.29, kotlinx-coroutines 1.10.1, SLF4J 2.0.16, Compose Desktop 1.7.3.

**Модули (45+)**: core, entity-model, template-model, item-model, inventory-model, character-model, ship-model, quest-model, formula, parser-qm, parser-qmm, engine, galaxy-model, galaxy-engine, player-model, player-engine, mission-model, mission-engine, dialogue-model, dialogue-engine, blueprint-model, blueprint-engine, grid-model, system-state, tick-model, flight-engine, event-model, event-engine, multiplayer-model, multiplayer-engine, save-model, i18n, ui-cli, ui-desktop, app, world-model, world-engine, reputation-model, reputation-engine, faction-model.

### Что работает

**Ядро:**
- Квесты (.qm/.qmm), формулы, локализация
- Галактика: 6 систем, 14 маршрутов, топливо, прыжки, автопилот
- Спавн NPC: детерминированный (seed), по зонам, persistent (в одной сессии)
- Blueprint'ы (11): ship + pilot + inventory + loot + faction
- Missions (4): objectives последовательны, rewards, progress
- Dialogues (JSON) с actions
- Player: кредиты, инвентарь, репутация, missionLog
- Save/load + миграции v1→v4 + атомарная запись
- EventBus (18+ типов)
- i18n: EN + RU + 8 заглушек

**GUI (ui-desktop, Compose Desktop):**
- GalaxyMap: 6 систем, 14 маршрутов, подписи, pan, markers активных миссий
- SystemMap: планеты, станции, NPC (цветные по faction), игрок (жёлтый с обводкой), pan
- PlanetScreen: посадка, заведения
- FacilityScreen: **хаб** — блок «Здесь» (Ready to turn in / Objective here), кнопки Talk / Missions / Contracts / Quests с counts
- DialogueScreen: узлы, выборы, actions (give_credits, set_flag)
- QuestListScreen: список с фильтром по QuestTrigger, локализация
- QuestScreen: переходы, параметры, локализация, formatParam
- MissionScreen: табы Available / Active / Completed. Available — **только из FacilityScreen** (from HUD → только Active/Completed)
- PlayerHud: Pilot, Credits, HP, Shield, Fuel, Rep, breadcrumb, active missions с destination, [EN]/[RU]

**Полная GUI-петля:**
GalaxyMap → SystemMap → PlanetScreen → FacilityScreen
→ DialogueScreen (+кредиты, HUD обновляется)
→ QuestListScreen (фильтр по триггерам)
→ QuestScreen (Campfire → Victory)
→ MissionScreen (Available → Accept → Active → 100% → Turn in → Reward)
→ HUD: destination + маркеры на GalaxyMap

text

**Тесты**: 800+ (все зелёные).

---

## 2. Пользователь

- **Одиночка**. Мыслит системно, архитектурно.
- **Устаёт** от долгих задач. Нужен отдых. **Не давить.**
- **Стиль**: русский, термины английские, прямые ответы без воды.
- **Принимает «не сейчас»**. Проверяет гипотезы.
- **Видит картинку в голове** — конкретно описывает геймплейные сцены.
- **Работает циклами**: 4-8 часов интенсива → отдых 1-2 дня.

---

## 3. Ключевые архитектурные решения

### 3.1 Game loop = B (real-time + manual pause)
Pause policy — runtime-опция хоста, в `GameState.pausePolicy`. Free / Vote / HostOnly / Disabled.

### 3.2 Replay
InputEvent, TimeCommand, seed, StartTick, stateful снаряды. Не записывает эффекты, лазеры.

### 3.3 Save — гибрид
snapshot + eventlog + meta. Snapshot каждые 60–300 тиков. Миграции накапливать.

### 3.4 Multiplayer-ready с первого дня
playerId в InputEvent/TimeCommand. tick везде. Server-authoritative. protocolVersion в handshake.

### 3.5 Platform abstraction
Всё через PlatformService. :platform-api + :platform-stub — Фаза 3.5.

### 3.6 Детерминизм
Double + server-authoritative. Fixed timestep. Seeded RNG.

### 3.11 MemoryStore (LLM, Фаза 5a)
Три слоя: working / episodic / semantic. Пирамида L0→L3. Narration LLM не знает будущее. Director — знает.

### 3.14 Instances: Blueprint vs Transient vs Persistent
Blueprint — шаблон. Transient — регенерируется. Persistent — instanceId + blueprintId + overrides + location.

### 3.15 Simulation LOD + NPC brain
Tier: NEAR / MID / FAR / DORMANT. `NpcBrain` интерфейс. LLM по событию.

### 3.16 NPC priority / relevance LOD
Флаги: Player-driven / World-driven / Temporal. Priority score → tier.

### 3.17 NpcRelations + personal reputation
Faction rep + personal rep per-NPC. `effectiveOpinion = factionRep * 0.6 + personalRep * 0.4`.

### 3.18 Reputation mechanics
4 источника, 4 механики (Request, Persuasion, Obligation, Mood). Фаза 2 — пассивные; активные — Фаза 2e.

### 3.19 NPC generation policy
Спавн — процедурный, seed-based. Косметика — LLM async. Уникальные — Director-driven.

### 3.20 Scripts — Kotlin Script вместо Lua
Для внутренних квестов и Director. Lua — только для моддинга.

### Карта — два уровня
Галактическая: системы, маршруты. Системная: планеты, NPC.

### QuestTrigger (2.5i-k)
8 подтипов: Galaxy / System / Planet / Facility / Npc / Event / Condition / Manual.
Фильтр по контексту. Manual fallback.

### Dialogue — универсальный модуль
10 типов триггеров (Npc, Facility, ShipBlueprint, ShipInstance, System, Event, ShipInRange, ScannerResult, Condition, Manual).
8 источников (NPC, FACTION, SHIP_COMPUTER, NARRATOR, DIRECTOR, SCANNER, SYSTEM, CUSTOM).
4 режима (PAUSE, OVERLAY, QUEUE, BLOCKING).
5 scopes (ONLY_ME, PLAYERS_IN_ZONE, PLAYERS_IN_SYSTEM, ALL_PLAYERS, PARTY).
**Готово, но используется только Manual.**

### Локализация (2.8)
- `.qm` — один язык.
- `.qmm` — мультиязык: `meta.localization[lang][key]` + `$key` в любых полях.
- `QmmParser` — **рекурсивная** локализация.
- `FileQuestSource.language` — var, меняется.
- Переключатель [EN]/[RU] в HUD.
- `MessagesRegistry.forLocale(lang)` + `messages.get("ui.*")`.

**Формат .qmm:**
```json
{
  "format": "qmm",
  "formatVersion": 1,
  "meta": { "localization": { "en": {...}, "ru": {...} } },
  "quest": { "id": "lost_cargo", "title": "$quest_title", ... }
}
```

4. Фазы (порядок: 1 → 2 → 4 → 3 → 3.5 → 5 → 6 → 7)

| # | Фаза | Время | Статус |
|---|---|---|---|
| 0 | Фундамент | — | ✅ 100% |
| 1 | Blueprint + Пространство | 4 нед | ✅ ЗАКРЫТА |
| 2 | Actions + World | 2 нед | ✅ ЗАКРЫТА |
| 4 | Квесты | 4 нед | 🟡 40% (инфра + 5 квестов) |
| 3 | Бой + AI-пилот | 4 нед | ⚪ 0% |
| 3.5 | Compose + Platform + Audio | 3 нед | 🟡 60% (Compose ✅, audio ⚪, platform stubs ⚪) |
| 5 | Director + Kotlin Script + Voice | 8–10 нед | ⚪ 0% |
| 6 | UI полный | 7–9 нед | 🟡 30% |
| 7 | Network + Platform | 2–3 мес | 🟡 10% |

Почему 4 до 3: бой требует LOD/priority из Фазы 2. Квесты не блокируются.

Критические приоритеты:

Фаза 1 → Фаза 2 → Бой.

Спавн → Бой.

5. Что сделано в последних сессиях (2026-09-19..20)

### Орбиты + векторный автопилот (2026-09-20)
- `Orbit` модель в `:grid-model` — детерминированная позиция от tick
- `PlanetLocation.orbit / StationLocation.orbit` (nullable, backward compat)
- `positionAt(tick)` во всех рендерах и `canLand`
- Звезда в центре карты (не в углу)
- Реалистичные периоды: Earth 8760ч, Mars 16488ч, Jupiter 103992ч
- Векторный автопилот: vAlong/vPerp декомпозиция, без сноса вбок
- `maxSpeed=30, maxAccel=20` (тюнинг через модули в Фазе 3)
- CLI: `tick 0` больше не двигает время

### Auto-tick в GUI (2026-09-20, Шаг 4)
- `LaunchedEffect(screen, timeSpeed)` в Main.kt тикает сессию
- Время идёт только на `Screen.System` — пауза бесплатно на всех других экранах
- `tickCounter` + регистрация чтения в SystemMapView → Compose перерисовывает
- `timeSpeed = 60` по умолчанию (x1 в реале = 1 сек, не видно движения)
- Session cache в AppContext: сессии живут между экранами, tick сохраняется

### Backlog GUI (следующее)
- Кнопки скорости времени в HUD: x1 / x10 / x60 / x100
- Tick-индикатор в HUD (Tick N · x60)
- Zoom в SystemMapView (колесо мыши)
- Масштаб кораблей / планет (в КР2 при zoom корабли крупнее)
- Tick в save (сейчас сбрасывается при перезапуске)
- Auto-tick для других сессий (сейчас только та, что на экране)

### Backlog Фаза 3+ (модульная система)
- Статы корабля в ShipInstance: maxSpeed, maxAccel, maxTurnRate, inertialDamp
- Engine classes 1-5 как в КР2 (двигатели, маневровые, гасители)
- Blueprint-расширение на все объекты в космосе (планеты, станции, астероиды)
- Системный спавнер по seed

### Луны end-to-end (2026-09-20, Шаги 5+6)
**grid-model (физика):**
- MoonLocation: moonId, parentPlanetId, radius, orbit
- Orbit.offsetAt(tick) — локальная орбита без центра
- PlanetLocation.moons: List<MoonLocation>
- SystemMap.findMoon / allMoons
- 7 лун в sol.json (периоды ускорены ×5 от реальных)

**galaxy-model (семантика):**
- PlanetType.MOON
- Planet.moons: List<Planet> (рекурсивно — луна это Planet)
- 7 лун в milky_way.json

**galaxy-engine:**
- findPlanetOrMoon(system, id) — резолвит на 2 уровня
- land / currentPlanet понимают луны

**CLI:**
- handleLand делегирует ge.land(target) — сам не резолвит
- Tracking autopilot: ShipInSpace.targetObjectId, retarget каждый tick
- canLand (планеты + луны)

**GUI:**
- Клик по луне в SystemMapView → onPlanetClick(moonId)
- PlanetScreen работает с лунами как есть (Planet)
- Breadcrumb на луне неполный (показывает систему, не «> Luna")

**Техдолг:**
- `@JsonCreator` в galaxy-model.Planet / StarSystem / Galaxy — нарушение правил проекта (легаси)
- Дублирование данных: sol.json (grid) и milky_way.json (galaxy) — разные модели одной системы
- Breadcrumb: `sys.planets.find { it.id == ... }` не ищет в moons

### Backlog Фаза 3+ (приоритет)
1. Рефакторинг CLI (QuestCli.kt = 74 KB монолит → handlers)
2. Фасилити на лунах (data-driven, если нужно)
3. Breadcrumb fix для лун
4. Модульная система (maxSpeed/maxAccel/dampeners в ShipInstance)
5. Фаза 3 — бой
6. Zoom в SystemMapView
7. Кнопки скорости времени в HUD (x1/x10/x60/x100)
8. Save tick persistence

Фаза 1 — закрыта
SystemSpawner: seed, зоны (sol/ac → patrol+trader 3, sirius/tc → trader+aggressive 4, ironhold → aggressive+trader 5, blackwater → aggressive 6).

SystemMapRenderer в CLI (ASCII 50×20).

Persistent NPC через InstanceRegistry.

Фаза 2 — закрыта
2a: world-model + world-engine (LOD).

2b-1..4: PersistentInstance, InstanceRegistry, SystemSpawner (persistent), NpcFlag, NpcPriorityScorer.

2c: NpcRelation.

2d-1..4: reputation end-to-end (QuestCompletedRule → faction rep).

2d-4-fix: sync questFactions.

2d-5a..c: faction-model + 4 JSON + FactionRegistry в AppContext.

2e-1..2: AppContext + main() refactored (350 → 113 строк).

Локализация 2.8 — закрыта
QmmParser рекурсивный.

FileQuestIndexSource: .qm + .qmm, resolveTitle.

Переключатель [EN]/[RU] в HUD.

i18n UI (ui.*).

lost_cargo.qmm — EN + RU, 12 локаций, 3 концовки.

Миссии 2.9 — закрыта
MissionScreen: Available / Active / Completed.

Screen.Missions(returnTo: Screen) — Back возвращает куда пришёл.

enterFacility / exitFacility синхронизируют galaxyEngine с GUI.

4 миссии: find_brother, patrol_sol (repeatable), bounty_pirate, delivery_run.

PlayerProgress из PlayerState.

Objectives последовательны (canMarkObjective).

Progress отслежива��тся через EventBus.

SystemJumpedEvent публикуется в GUI (вручную).

2.10 — закрыта
2.10a: FacilityScreen хаб + блок «Здесь» (Ready to turn in / Objective here) + rewards (credits/items/rep при Turn in).

2.10b: Missions vs Contracts (разделение), Available обновляется после Accept.

2.10c-1: HUD destination (— лететь в Sirius / — сдать в Earth Spaceport), fix ui.back.

2.10c-2: GalaxyMap markers ⚠ N — сколько активного контента ждёт.

2.10c-3: Available таб только из FacilityScreen (из HUD — только Active/Completed).

Breadcrumb HUD (2.9c)
🌌 > Solar System > Earth > Earth Spaceport — пересчитывается через LaunchedEffect(screen).

Active Missions widget
Под breadcrumb — строки активных миссий с destination и прогрессом.

6. Backlog

Срочно (1-2 дня)
- Save-секция для InstanceRegistry — NPC persistent только в одной сессии.
- 2b-5: интеграция NpcPriorityScorer в SystemSession.tick().
- repeatable миссия: после Turn in возвращается в Available, но при следующем accept reward снова даётся. Проверить, что это желаемое поведение.
- GetProcess java перед clean: java держит файлы, clean падает. Правило — закрыть GUI перед clean.

Средне (1 неделя)
- 2.10d: 5 новых квестов .qmm + 10 диалогов + 3 миссии.
- QuestScreen завершение — что происходит при Completed (автонаграда?).
- Меню в GUI: New Game / Load / Settings / Quit.
- Save/Load UI.
- Рефакторинг QuestCli.kt (74 KB монолит → handlers).
- Баг: YOU накладывается на alpha_centauri (сдвинуть).
- Баг: Blackwater обрезается справа в GalaxyMap (padding).

Большое
- Фаза 3 — бой.
- Фаза 4 — контент (20+ квестов, 30+ планет, 500+ диалогов).
- Фаза 5 — Director + LLM + Voice.
- 2.5h — звук.

### Backlog Фаза 3+ — модульная система
- Статы корабля (maxSpeed, maxAccel, maxTurnRate, dampeners) в `ShipInstance`
- Engine classes 1-5 как в КР2
- Blueprint-расширение на все объекты в космосе (планеты, станции, астероиды)
- Спавнер систем по seed

## Запланировано: модульная система + data-driven статы (Фаза 3+)

### Проблема
FlightEngine имеет hardcoded maxSpeed/maxAccel/maxTurnRate.
Сейчас это ок, но в бою и для разных кораблей — нужны разные статы.

### Модули корабля
- Engine class 1-5 (как в КР2) → maxSpeed, maxAccel, fuelBurn
- Maneuvering thrusters → maxTurnRate
- Inertial dampeners → пассивное торможение без thrust
  - 0.0 = нет, 1.0 = гасит скорость за 1 тик
- Hull / Shield / Cargo / Scanner — параллельно

Реализация: ShipInstance получает поля статов.
FlightEngine читает их из ship.ship (ShipInstance), а не из конструктора.

### Обобщение: blueprints для ВСЕХ объектов в космосе
Не только корабли. Blueprint-модель расширяется:
- Планеты (атмосфера, гравитация, ресурсы)
- Станции (размер, экономика, оборона)
- Астероиды (плотность, лут)
- Jump points (тип, стабильность)
- Аномалии, туманности, поля

### Спавнер систем (после Фазы 3)
Генерация звёздных систем по seed:
- Звезда (класс, масса, орбиты)
- Планеты из пула blueprints
- Население по экономическому уровню
- NPC из blueprints (patrol / trader / pirate / smuggler)
- Случайные аномалии, обломки

Всё data-driven. Никаких хардкодов. Контент — JSON.

### Порядок
1. Статы в ShipInstance — по ходу Фазы 3 (бой)
2. Модульная система для игрока — Фаза 3.5
3. Расширение blueprints на все объекты — Фаза 4 (контент)
4. Спавнер систем — Фаза 4
5. Моддинг (Lua) — Фаза 5+

Backlog-мелочи
- Убрать debug [Missions] ... логи из Main.kt после отладки.
- Планеты одинакового размера в SystemMap — не используют radius.
- Нет tick-кнопки для симуляции полёта в GUI.
- Нет команд thrust/turn/autopilot в GUI.
- Нет визуализации land на SystemMap.
- Dual language — «Готово к сдаче / Ready to turn in» — UI или data?

7. Правила проекта

Только ASCII в CLI и properties. Unicode-декорации (─, │, 📍, ★) — ломаются.

Плейсхолдеры {0}, не %s.

Messages — параметр/класс, не object.

api для библиотечных, implementation для прикладных.

Иммутабельные состояния.

org.oncraft.core.errors.Result, не kotlin.Result.

@JsonTypeInfo + @JsonSubTypes для sealed.

FAIL_ON_UNKNOWN_PROPERTIES = false.

Save-секции — Map<String, JsonNode>.

НЕ @JsonCreator в data-классах.

@get:JsonIgnore на computed getters.

Атомарная запись save: writeString(tmp) → move(ATOMIC_MOVE).

playerId в каждом InputEvent и TimeCommand.

tick везде.

InputEvent и GameEvent — раздельно.

Pause policy — в GameState, не в LobbyConfig.

Все платформенные вызовы — через PlatformService.

Не вызывать движки из Compose напрямую. Только через ctx.

.properties — КРИТИЧНО
НИКОГДА PowerShell для записи. CP1251 + BOM + склейка строк.

Использовать: GigaCode write_file, Kotlin-скрипт с Charsets.UTF_8, или [System.IO.File]::WriteAllText($path, $text, [System.Text.UTF8Encoding]::new($false)).

Проверка: счёт LF/CR байтов (100+ каждого).

Gradle-кэш ловушка
При изменениях в src/main/resources/:

text
.\gradlew.bat clean build :ui-desktop:build --rerun-tasks
Перед clean — закрыть GUI. Иначе java держит app/build/libs/*.jar.

8. GigaCode — ошибки и правила

Частые ошибки
- Показывает diff, но не применяет → проверять Get-Content.
- Создаёт файлы, которых нет → проверять Get-ChildItem.
- Склеивает строки в properties.
- Теряет параметры методов.
- Забывает второй похожий метод.
- Залезает в чужие модули.
- Использует kotlin.Result вместо org.oncraft.core.errors.Result.
- Пишет в CP1251 → chcp 65001.
- Создаёт BOM.
- Заменяет {0} на %s.
- Хардкодит строки.
- Оставляет Unicode-декорации.
- «Улучшает» без запроса.
- Пишет «BUILD SUCCESSFUL», когда сборка была не того модуля.

Правила
- Маленькие шаги. 1 файл = 1 промт.
- Проверять с диска (Get-Content + Get-ChildItem).
- Явные запреты на чужие модули.
- Стоп после каждого шага.
- git checkout -- <модуль> при поломке.
- git commit перед рискованными шагами.

Формат промта
text
[ЧАСТЬ X — задача]

ЖЁСТКИЕ ПРАВИЛА
- НЕ трогать :<список>.
- Только :<целевые>.
- Сначала Get-Content файла.

СНАЧАЛА ПРОВЕРЬ (покажи):
1. ...

ЗАДАЧА
...

ПРОВЕРКА
    .\gradlew.bat :<модуль>:build --rerun-tasks
    <верификация через Get-Content>

ПОДТВЕРЖДЕНИЕ
    Get-Content <файл> | Select-String "<ключ>"
    Ожидаем: N совпадений.
    git status

ФОРМАТ ОТВЕТА
1. Diff <файл>.
2. Подтверждение.
3. git status.
4. BUILD SUCCESSFUL / FAILED.
5. Стоп.

НАЧИНАЙ С ПРОВЕРКИ.

9. Окружение

PowerShell 5.1
Нет Format-Hex -Count.

Out-File -Encoding UTF8 добавляет BOM — не использовать.

UTF-8 без BOM: [System.IO.File]::WriteAllText($path, $text, [System.Text.UTF8Encoding]::new($false)).

Сборка CLI
powershell
cd C:\Users\User\IdeaProjects\oncraft
Remove-Item -Recurse -Force .\app\build -ErrorAction SilentlyContinue
.\gradlew.bat clean build :app:installDist --rerun-tasks
chcp 65001
.\app\build\install\app\bin\app.bat

Сборка GUI
powershell
cd C:\Users\User\IdeaProjects\oncraft
# ЗАКРЫТЬ GUI перед clean!
Get-Process java -ErrorAction SilentlyContinue | Stop-Process -Force
Remove-Item -Recurse -Force .\app\build -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force .\ui-desktop\build -ErrorAction SilentlyContinue
.\gradlew.bat clean build :ui-desktop:build --rerun-tasks
.\gradlew.bat :ui-desktop:run

JLine dumb terminal — норма, TYPE_DUMB фикс применён.

10. Ключевые файлы

text
oncraft/
├── AI_CONTEXT.md
├── README.md
├── CHANGELOG.md
├── settings.gradle.kts              ← 45+ модулей
│
├── app/src/main/kotlin/org/oncraft/app/
│   ├── Main.kt                      ← DI, 113 строк
│   ├── AppContext.kt                ← createAppContext() (307 строк)
│   └── system/
│       ├── SystemSession.kt
│       └── SystemSpawner.kt
│
├── ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/
│   ├── Main.kt                      ← 700+ строк, навигация + Screen sealed
│   ├── PlayerHud.kt
│   ├── GalaxyMapView.kt             ← pan, markers
│   ├── SystemMapView.kt             ← session-based
│   ├── PlanetScreen.kt
│   ├── FacilityScreen.kt            ← хаб
│   ├── DialogueScreen.kt
│   ├── QuestScreen.kt
│   ├── QuestListScreen.kt
│   └── MissionScreen.kt             ← Available только из Facility
│
├── ui-cli/src/main/kotlin/org/oncraft/ui/cli/
│   ├── QuestCli.kt                  ← 74 KB монолит
│   └── render/
│       ├── SystemMapRenderer.kt
│       └── GalaxyRenderer.kt
│
├── content/
│   ├── systems/*.json               ← 6 grid-моделей
│   ├── blueprints/*.json            ← 11 blueprints
│   ├── missions/*.json              ← 4 миссии
│   ├── dialogues/*.json             ← 1 диалог
│   └── factions/*.json              ← 4 фракции
│
├── quests/
│   ├── example.qm
│   ├── gelios.qm
│   ├── formula_test.qm
│   ├── short_circuit_test.qm
│   └── lost_cargo.qmm               ← EN + RU, 12 локаций
│
└── app/src/main/resources/
    ├── templates/starter.json
    └── galaxy/milky_way.json

11. Что НЕ делать

- Не переписывать работающее.
- Не забегать вперёд.
- Не делать большие промты (8 частей в одном).
- Не залезать в чужие модули.
- Не использовать @JsonCreator в data-классах.
- Не использовать Out-File -Encoding UTF8.
- Не забывать clean перед installDist.
- Не вызывать движки из Compose напрямую.
- Не запускать clean при работающем GUI.
- Не пытаться сделать сеть/3D/MMO раньше времени.
- Не забывать играть каждые 2 недели.
- Не верить GigaCode «BUILD SUCCESSFUL» — проверять команду и модуль.

12. Философия

- Маленькие шаги. Один модуль за раз.
- Фундамент важнее фич.
- Data-driven. Контент в JSON.
- Без переписывания. Наращивание модулями.
- Архитектура — 30%. Ощущение — 70%.
- Играть каждые 2 недели. Находить дыры. Чинить.
- Если после этапа не нашёл дыр при игре — недостаточно играл.

13. Networking debt (Фаза 7)

Правило: не вызывать движки из Compose напрямую. Только через ctx.

□ playerRefresh++ → Flow<PlayerState> из сервера
□ questTick++ → Flow<QuestState>
□ dialogueTick++ → Flow<DialogueSession>
□ sessionLoader: (String) -> FlightSession? → suspend (String) -> FlightSession?
□ ctx.galaxyEngine.land(...) → ctx.sendCommand(LandCommand(...))
□ AppContext → интерфейс + LocalAppContext + RemoteAppContext
□ Compose: produceState → collectAsState()

Оценка: 1-2 дня. Модели, движки, events — НЕ трогаются.

14. Первые шаги при возобновлении

1. Прочитать AI_CONTEXT.md.
2. Проверить сборку GUI:
   ```powershell
   cd C:\Users\User\IdeaProjects\oncraft
   Get-Process java -ErrorAction SilentlyContinue | Stop-Process -Force
   Remove-Item -Recurse -Force .\ui-desktop\build -ErrorAction SilentlyContinue
   .\gradlew.bat clean build :ui-desktop:build --rerun-tasks
   .\gradlew.bat :ui-desktop:run
   ```
3. Спросить:
   - Отдохнул?
   - С чего начинаем?
   - Новые идеи?
4. Следующий шаг по плану: 2.10d (5 квестов + 10 диалогов) или Фаза 3 (бой).
5. Не давить.

---

## ТЕХНИЧЕСКИЕ ДОЛГИ (на 2026-09-20)

> Обновлять при каждом значимом изменении. Сортировать по приоритету.

### 🔴 КРИТИЧНО — баги (не долги)

**TD-1: `galaxyEngine.land` не проверяет дистанцию.**
- Симптом: `land luna` сработает из любой точки системы — телепорт.
- Причина: `canLand` есть в `SystemSession`, но **никем не вызывается**.
- Правильно: `handleLand` (CLI) и `onPlanetClick` (GUI) сначала `session.canLand(targetId)`, потом `ge.land`.
- Оценка: 30 минут.
- Риск: средний — трогаем GUI + CLI.

**TD-2: Breadcrumb не показывает луны.**
- Симптом: на луне breadcrumb = «Solar System», без «> Luna».
- Причина: `Main.kt` → `sys.planets.find { it.id == ... }` не ищет в `.moons`.
- Правильно: `sys.planets.find { ... } ?: sys.planets.flatMap { it.moons }.find { ... }`.
- Оценка: 10 минут.
- Риск: низкий.

**TD-3: `system` в CLI на луне показывает карту системы, не инфо о луне.**
- Симптом: сидишь на Luna, пишешь `system` — карта Sol, не «Luna, moon of Earth».
- Причина: `handleSystem` приоритизирует `systemSession` над `galaxyEngine.currentPlanet`.
- Правильно: если `currentPlanetId != null` — показать инфо о планете/луне.
- Оценка: 30 минут.
- Риск: низкий.

### 🟠 АРХИТЕКТУРНЫЙ ДОЛГ

**TD-4: Дублирование данных между `content/systems/sol.json` и `app/src/main/resources/galaxy/milky_way.json`.**
- Симптом: одна система описана в 2 файлах. Луны добавлены в оба. Уже разъехались: в grid `radius: 15`, в galaxy радиуса нет.
- Причина: `FileSystemMapSource` (grid) и `FileGalaxySource` (galaxy) — параллельные парсеры.
- Варианты:
  - **(a)** Объединить: один JSON на систему, два reader-а на разные части.
  - **(b)** Разделить чётко: grid = физика (координаты, орбиты), galaxy = семантика (имена, facilities). Дублировать только `id`, синхронизацию проверять валидатором.
- Оценка: **2-4 дня**.
- Риск: высокий — трогаем загрузку, все системы.

**TD-5: `@JsonCreator` в galaxy-model.**
- Нарушение правил проекта. Ломает default values — пришлось явно писать `"moons": []` в JSON.
- Файлы: `Planet.kt`, `StarSystem.kt`, `Galaxy.kt`, `Facility.kt`, `Route.kt`.
- Причина: legacy, старый код до правил.
- Правильно: убрать `@JsonCreator`, оставить `@JsonProperty` — Jackson + KotlinModule сам найдёт constructor с defaults.
- Оценка: 1 день (плюс проверка сериализации тестами).
- Риск: **высокий** — используется везде, есть save-форматы.

**TD-6: `QuestCli.kt` — монолит 74 KB.**
- Симптом: один файл = все команды, все хендлеры, вся логика.
- Причина: естественный рост без рефакторинга.
- Правильно: разделить на:
  - `QuestCli.kt` — точка входа + dispatch
  - `handlers/FlightHandlers.kt` (thrust, turn, autopilot, tick, land, takeoff)
  - `handlers/QuestHandlers.kt` (start, select, complete)
  - `handlers/MissionHandlers.kt`
  - `handlers/DialogueHandlers.kt`
  - `handlers/GalaxyHandlers.kt` (map, goto, system)
  - `render/SystemMapRenderer.kt` — уже есть
- Оценка: **2-3 дня**.
- Риск: средний — чистая механика без смены логики.

### 🟡 ФИЗИКА / ГЕЙМПЛЕЙ

**TD-7: `safeSpeed` формула подобрана эмпирически.**
- Файл: `FlightEngine.autopilotTick`.
- Текущая: `min(sqrt(2*a*dist), dist)` + `effectiveDist = dist - 5.0`.
- Работает, но нет вывода. Если менять `maxAccel` — надо перепроверять.
- Правильно: вывести из кинематики (uniformly accelerated motion), покрыть property-тестом «за N тиков долетел».
- Оценка: 4 часа.
- Риск: низкий.

**TD-8: `ShipInstance.speed = 5` не используется физикой.**
- В тестах есть поле `speed`, но `FlightEngine` его игнорирует (использует собственные `maxSpeed`/`maxAccel`).
- Симптом: разные корабли летают одинаково.
- Правильно: модульная система — `maxSpeed`/`maxAccel`/`maxTurnRate`/`inertialDamp` в `ShipInstance`, `FlightEngine` читает из `ship.ship`.
- Оценка: **2 дня** + save-миграции.
- Риск: средний.

### 🟢 МЕЛОЧИ

**TD-9: `game_time` не сохраняется в save.**
- Tick сбрасывается при перезапуске. Планеты «прыгают» на начальные позиции.
- Правильно: `GameTime.currentTick` в save-секцию player.
- Оценка: 2 часа.

**TD-10: Auto-tick только для активной сессии.**
- Сейчас `LaunchedEffect(screen, timeSpeed)` тикает **одну** сессию (та что на экране).
- В КР2 все системы «живут» одновременно.
- Правильно: глобальный `WorldTick` в `AppContext`, все сессии подписываются.
- Оценка: **1-2 дня**.
- Риск: средний — нужен мультисессионный дизайн.

**TD-11: `tick 0` обрабатывается в CLI, но не в GUI.**
- `handleTick(count=0)` → skip. В GUI нет «tick 0» — там auto-tick.
- После TD-10 будет неактуально.

**TD-12: Zoom / масштаб в `SystemMapView`.**
- Нет зума. В КР2 колесо мыши.
- Оценка: 1 день.

**TD-13: Кнопки скорости времени в HUD.**
- Сейчас `timeSpeed=60` хардкод.
- Правильно: `[x1] [x10] [x60] [x100]` в HUD + индикатор tick.
- Оценка: 3 часа.

**TD-14: Фасилити на лунах.**
- Сейчас `facilities: []`. Дизайн-решение: будут ли базы на Луне?
- Если да — data-driven, тот же `Facility` что и у планет.
- Оценка: зависит от контента.

---

### Порядок исправления (рекомендуемый)

1. **TD-1** (критично, 30 мин) — телепорт-баг.
2. **TD-2, TD-3** (мелочи, 40 мин) — UX консистентность.
3. **TD-6** (рефакторинг CLI, 2-3 дня) — база для всего дальнейшего.
4. **TD-8** (модульная система, 2 дня) — нужно для боёв.
5. **TD-4, TD-5** (дублирование + @JsonCreator, 3-5 дней) — фундаментальный рефакторинг.
6. **TD-10** (глобальный WorldTick) — перед мультиплеером.
7. Остальное — по мере.

---

### Правила при работе с долгами

- **Один TD = один коммит.** Не смешивать.
- **Тесты перед и после.** Если тестов нет — сначала тест, потом фикс.
- **Не трогать два TD за раз.** Даже если «по пути».
- **Обновлять этот файл** после закрытия TD — статус ✅.

---

### Статусы

| TD | Статус | Дата |
|---|---|---|
| TD-1 (distance check) | 🔴 открыт | 2026-09-20 |
| TD-2 (breadcrumb moons) | 🔴 открыт | 2026-09-20 |
| TD-3 (system on moon) | 🔴 открыт | 2026-09-20 |
| TD-4 (data duplication) | 🔴 открыт | 2026-09-20 |
| TD-5 (@JsonCreator) | 🔴 открыт | 2026-09-20 |
| TD-6 (CLI refactor) | 🟡 шаг 1 ✅ | 2026-09-20 |
| TD-7 (safeSpeed derive) | 🟡 известен | 2026-09-20 |
| TD-8 (ship stats) | 🔴 открыт | 2026-09-20 |
| TD-9 (save game_time) | 🔴 открыт | 2026-09-20 |
| TD-10 (global WorldTick) | 🔴 открыт | 2026-09-20 |
| TD-11 (tick 0 GUI) | 🟡 устареет с TD-10 | — |
| TD-12 (zoom) | 🟡 фича, не долг | — |
| TD-13 (time speed buttons) | 🟡 фича | — |
| TD-14 (moon facilities) | 🟡 дизайн | — |

---

Обновлять при значительных изменениях. При новой сессии — скинуть первым сообщением.

---

## ДОБАВЛЕНО 2026-09-20 (после сессии орбит/лун/GUI)

### Что сделано
- Орбиты (планеты, станции, луны) — детерминированные от tick
- Луны: 7 штук, две модели (grid + galaxy), лендинг работает
- Tracking autopilot для движущихся целей
- GUI auto-approach: клик по планете/луне → автопилот → авто-лендинг
- Session cache, auto-tick, пауза вне полёта (как в КР2)
- TD-1 (land distance check) → закрыт через canLand + auto-land

### Что понял на этой сессии (важное для будущего)

**Проблема 1: тики привязаны к FPS.**
Сейчас `timeSpeed=60` → tick вызывается из Compose-эффекта 60 раз/сек.
- Логика и рендер связаны. Работает для полёта, **сломается в бою**.
- В КР2: tick = ход. Игрок думает → стреляет → tick.
- Если tick = 60/сек, то пушка стреляет 60 раз/сек — абсурд.

**Проблема 2: autopilot летит к текущей позиции цели.**
- Для медленных планет сходит.
- Для быстрой цели (или цели на орбите) — **всегда промахивается**.
- Нужен lead pursuit (упреждение).

---

## ТЕХНИЧЕСКИЕ ДОЛГИ — ДОБАВЛЕНО

### 🟢 TD-15a: Render interpolation (2026-09-20) — ЗАКРЫТО

**Сделано:**
- `prevShips: Map<String, Coordinates>` в Main.kt
- Tick loop захватывает позиции **до** tick
- Render loop (`withFrameNanos`) считает `renderAlpha = sinceTick / interval`
- `interpolateShip()` в SystemMapView — lerp по alpha
- Корабли плавно движутся при любом tick rate

**Решение:** плавность достигнута. TD-15b (интерполяция планет/лун по углу орбиты) **отложен** — планеты медленные, визуально не критично. Вернуться если понадобится.

**Открыто (перенесено в TD-15-full):**
- `pausePolicy` в GameState (для боя)
- Fixed tick rate независимый от Compose
- 1 tick = 1 ход (полу-пошаговый, как в КР2)

**Приоритет:** 🟡 TD-15-full — перед Фазой 3 (бой), но не блокирует.

---

### 🔴 TD-16: Lead pursuit (автопредсказание траектории)

**Проблема:**
Autopilot летит к **текущей** позиции цели. Пока долетаешь — цель уехала.
- Для планет на орбите — промах на несколько units (терпимо).
- Для быстрой цели (корабль в бою) — **полный промах**.

**Решение — итеративное упреждение:**

```kotlin
fun leadPosition(
    shooter: Coordinates,
    targetId: String,
    shipSpeed: Double,
    tick: Long
): Coordinates {
    var targetPos = resolveTarget(targetId, tick)
    repeat(4) {
        val dist = distance(shooter, targetPos)
        val timeToHit = dist / shipSpeed  // в тиках
        targetPos = resolveTarget(targetId, tick + timeToHit.toLong())
    }
    return targetPos
}
```

Сходится за 3-4 итерации. Работает для любой траектории (круговая орбита, побег, манёвр).

**Что делать:**
1. В SystemSession.resolveTarget(targetId) — уже есть.
2. В autopilotTick — рассчитывать lead position вместо текущей.
3. Использовать в бою для наведения пушек/ракет.
4. Стандарт в Elite Dangerous, EVE, Homeworld.

**Оценка:** полдня.
**Приоритет:** 🔴 нужен до боя (все цели движутся).

---

### 🟡 TD-17: canLand / autopilot stop distance — стало лучше, но хрупко

**Текущее состояние (после TD-1g):**
- canLand: dist ≤ 5.0 до центра планеты.
- Autopilot: не стопается для tracked planet (продолжает следовать).
- Ship телепортируется в центр после land.

**Хрупкость:**
- Для быстрой Луны (период 3240) ship может не успеть в 5 units.
- Параметры подобраны эмпирически.

**Правильно:** после TD-15 + TD-16 — стабилизируется.

**Оценка:** снимется автоматически после TD-15/TD-16.

---

## ПОРЯДОК РАБОТ (следующая сессия)

1. Коммит текущего (уже сделан / сделать сейчас).
2. **TD-16** (lead pursuit) — полдня. Быстрый результат: автопилот станет точнее.
3. **TD-15** (tick/FPS separation) — 2-3 дня. Фундамент для боя.
4. Рефакторинг CLI (TD-6) — 2-3 дня. Параллельно с TD-15.
5. Фаза 3 (бой) — после TD-15 + TD-16 + TD-6.

**Почему такой порядок:**
- TD-16 — маленький, немедленный эффект.
- TD-15 — большой, но без него бой невозможен.
- Рефакторинг CLI — можно делать параллельно с TD-15 (разные модули).
- Бой — только после TD-15, TD-16, TD-6.

---

### TD-6: Рефакторинг CLI — прогресс

**Шаг 0 ✅** — CliContext создан (20 deps + 11 state)
**Шаг 1 ✅** — делегаты state (12 полей, get/set → ctx)
**Шаг 1-fix ✅** — currentQuestFile/currentGalaxyFile остались public (используются app/Main.kt)

**Smoke test пройден:** map, land, visit, missions, take, questlog, lang ru, player, help, quit — всё работает. Язык переключается через делегат.

**Осталось:**
- **Шаг 2:** MetaHandler — help, quit, lang, player, events, templates, blueprints, mode, players, whoami, initiative, endTurn (12 методов)
- **Шаг 3:** GalaxyHandler — map, goto, system, land, takeoff, visit, leave, exitContext
- **Шаг 4:** FlightHandler — thrust, turn, turnDegrees, autopilot, tick, speed, enterSystem
- **Шаг 5:** QuestHandler — start, choose, status, transitions, save, load, questlog
- **Шаг 6:** MissionHandler — missions, take, completeMission
- **Шаг 7:** DialogueHandler — dialogue, dialogueSelect

**Паттерн:** каждый handler = класс с `CliContext` + callbacks на helpers, которые пока в QuestCli (requireSession, savePlayerState, showSystemState).

**Файловая структура:**
```
ui-cli/src/main/kotlin/org/oncraft/ui/cli/
├── CliContext.kt ← создан (Шаг 0)
├── QuestCli.kt ← постепенно ужимается
├── handlers/ ← ещё не создан
│ ├── MetaHandler.kt
│ ├── GalaxyHandler.kt
│ ├── FlightHandler.kt
│ ├── QuestHandler.kt
│ ├── MissionHandler.kt
│ └── DialogueHandler.kt
```

---

## АРХИТЕКТУРНАЯ ЗАМЕТКА (важно!)

**Тики — это не FPS.**

Сейчас: 1 tick = 1 кадр = 1 итерация логики.
Правильно: tick — детерминированный ход, независимый от рендера.

**В бою:**
- Пушка: 1 выстрел = 1 tick (не 60/сек).
- Абилка: cooldown в тиках (не в мс).
- Игрок: думает → действует → tick.

Real-time feel достигается интерполяцией рендера, не ускорением tick.

**Это ключевой архитектурный принцип. Сейчас он нарушен. TD-15 его восстановит.**

В КР2: 1 tick = 1 ход. Pause policy — runtime-опция хоста.

---

## СТАТУС НА 2026-09-20

| Область | Статус |
|---|---|
| Орбиты (планеты/станции/луны) | ✅ работает |
| Физика полёта (векторный autopilot) | ✅ работает, но без lead pursuit |
| Луны (end-to-end) | ✅ работает (grid + galaxy + CLI + GUI) |
| GUI auto-tick | ✅ работает, но tick привязан к FPS |
| GUI auto-approach (click → auto-land) | ✅ работает |
| Рефакторинг CLI | 🔴 не начат (QuestCli.kt = 74 KB) |
| Модульная система (ship stats) | 🔴 не начата |
| Lead pursuit | 🔴 не начат (TD-16) |
| Tick/FPS separation | 🔴 не начат (TD-15) |
| Фаза 3 (бой) | 🔴 не начата |

## ИТОГ СЕССИИ

**Сделано:** орбиты, луны, tracking autopilot, GUI auto-land, session cache, auto-tick, пауза вне полёта.
**Готово к:** игре в GUI (клик → планета → dialogue → quest → mission).
**Не готово к:** бою (нет TD-15, TD-16).

**Следующая сессия — начать с:** TD-16 (lead pursuit), потом TD-15 (tick/FPS).
