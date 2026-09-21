markdown
# OnCraft — AI Context (2026-09-21, v3)

> Скидывать первым сообщением в новой сессии.
> Обновлён после сессий: орбиты, луны, кооп-дизайн, modding, UI-blueprint,
> TD-6a (FlightHandler+GalaxyHandler), Фаза A (7 багов закрыто).

## TL;DR

- **Проект:** OnCraft — космическая RPG в духе Space Rangers 2 + LLM + кооп.
- **Путь:** `C:\Users\User\IdeaProjects\oncraft`
- **Стек:** Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, Compose Desktop 1.7.3
- **Терминал:** Windows PowerShell 5.1, UTF-8 через `chcp 65001`
- **Состояние:** 45+ модулей, 800+ тестов, играбельный CLI + GUI
- **Фазы:** 0 ✅, 1 ✅ (Blueprint+Пространство), 2 ✅ (LOD+репутация), 3 ⚪ (Бой — следующий)
- **Только что закрыто:** TD-6a (рефакторинг CLI), Фаза A (TD-1b, TD-1c, TD-2, TD-3, TD-29, TD-30, TD-31)
- **Следующее:** TD-15 (tick/FPS) → TD-18 (referential integrity) → TD-8 (модули) → TD-19 (оружие) → TD-20 (бой)
- **Особенность:** GigaCode ошибается → проверять Get-Content. Иногда переписывает файлы без запроса.
- **Позиционирование:** Платформа, не игра. Modding. MMO-style кооп. Как KR2 + Minecraft + Skyrim.

---

## 1. ЧТО РАБОТАЕТ

**Ядро:**
- Квесты (.qm/.qmm), формулы, локализация (EN+RU)
- Галактика: 6 систем, 14 маршрутов, топливо, прыжки
- Спавн NPC: детерминированный, persistent
- Blueprint'ы (11): ship + pilot + inventory + loot + faction
- Миссии (4): objectives, rewards, progress
- Диалоги: 10 triggers, 13 actions
- Player: кредиты, инвентарь, репутация, missionLog
- Save/load + миграции v1→v4 + атомарная запись
- EventBus (18+ типов)
- i18n: EN + RU (runtime store = `i18n/messages_<locale>.properties`)

**Орбиты:**
- `Orbit` модель — детерминированная от tick
- Планеты, станции, луны на орбитах
- Реалистичные периоды: Earth 8760ч, Mars 16488ч, Jupiter 103992ч
- `positionAt(tick)` во всех рендерах

**Луны (7):**
- `MoonLocation` в grid-model (физика)
- `Planet.moons` в galaxy-model (семантика)
- `PlanetType.MOON`
- Luna (Earth), Phobos/Deimos (Mars), 4 Galilean (Jupiter)
- Landing end-to-end (CLI + GUI)
- Breadcrumb показывает имя луны (TD-2)

**Flight:**
- Векторный автопилот (vAlong/vPerp)
- Tracking target (`targetObjectId`, retarget каждый tick)
- Lead pursuit (TD-16 ✅)
- Render interpolation (TD-15a ✅)
- `canLand` (планеты + луны) — теперь проверяется в `handleLand` (TD-1b)
- Дискретное торможение (safeSpeed)

**GUI (Compose Desktop):**
- GalaxyMap, SystemMap, PlanetScreen, FacilityScreen
- DialogueScreen, QuestListScreen, QuestScreen, MissionScreen
- HUD: Pilot, Credits, HP, Shield, Fuel, Rep, breadcrumb, [EN]/[RU]
- Auto-tick (`LaunchedEffect(screen, timeSpeed)`, timeSpeed=60)
- Пауза вне полёта (как в КР2)
- Auto-approach: клик по планете/луне → автопилот → авто-ландинг
- Session cache (сессии выживают переключение экранов)
- Padding в GalaxyMapView разделён по X/Y (TD-30)
- YOU-подпись сдвинута ниже маркера (TD-29)

**CLI:**
- Все квестовые команды, миссии, диалоги
- Полёт: enter, thrust, turn, autopilot, tick, speed, land, takeoff
- **Только ASCII-вывод** (TD-1c: `deg`, `->`, без `°`/`→`)
- `land` проверяет дистанцию через `session.canLand()` (TD-1b)
- `system` на планете/луне рендерит планету, не карту системы (TD-3)
- `QuestCli.kt` — 1951 → 1480 строк после TD-6a
- Хендлеры: `handler/FlightHandler.kt`, `handler/GalaxyHandler.kt`
- Top-level: `handler/GalaxyLoader.kt` (ensureGalaxyLoaded), `handler/SystemStateView.kt` (showSystemState)

---

## 2. КЛЮЧЕВЫЕ АРХИТЕКТУРНЫЕ РЕШЕНИЯ

**Детерминизм:** Орбиты от tick, seeded RNG, playerId в событиях, replay-готовность.
**EventBus:** 18+ типов, decoupling модулей, auto-append в store.
**Result<T>:** `org.oncraft.core.errors.Result`, без исключений.
**save:** Map<String, JsonNode> для секций, unknown sections preserved, атомарная запись.
**Blueprint:** data-driven корабли/NPC/лут/faction.
**Два клиента:** CLI + GUI, общая логика в :app.
**MMO-style фундамент:** playerId, tick, suspend, EventBus — готовность к коопу.
**Data-driven:** JSON везде. Контент отдельно от кода.
**Модульность:** каждая мини-игра = новый модуль.
**CLI-хендлеры (TD-6a):** класс с `ctx: CliContext` + callbacks. Top-level функции для cross-cutting (breaks Flight↔Galaxy цикл).
**i18n store:** runtime читает ТОЛЬКО `i18n/src/main/resources/i18n/messages_<locale>.properties` через `Messages.kt:getResourceAsStream`. `core/messages_*.properties` — мёртвый store, не трогать.

---

## 3. ПРАВИЛА ПРОЕКТА

- Только ASCII в CLI и properties. Unicode-декорации ломаются.
- Плейсхолдеры {0}, не %s.
- НЕ @JsonCreator в data-классах (Jackson+KotlinModule сам).
- @get:JsonIgnore на computed getters.
- НЕ использовать PowerShell для `.properties` (только IntelliJ / GigaCode edit / `.NET WriteAllText` с UTF8Encoding(false)).
- При изменениях в `src/main/resources/`: `Remove-Item build` + `clean build --rerun-tasks`.
- Закрыть GUI перед clean (java держит файлы).
- Имена тестов — только буквы/цифры/подчёркивания.
- Иммутабельные состояния.
- Не вызывать движки из Compose напрямую. Только через `ctx`.
- **1 баг = 1 коммит.** Не смешивать правки.
- **НЕ трогать `core/src/main/resources/messages_*.properties`** — мёртвый store (GigaCode иногда по ошибке лезет туда).
- **PowerShell .NET `File::ReadAllBytes` требует `Resolve-Path`** — .NET current directory ≠ $PWD в PS 5.1.

---

## 4. ТЕХНИЧЕСКИЕ ДОЛГИ

### ✅ ЗАКРЫТО в этой сессии

- **TD-6a** — FlightHandler + GalaxyHandler. `QuestCli.kt` 1951 → 1480.
- **TD-1b** — `handleLand` проверяет дистанцию через `session.canLand()`.
- **TD-1c** — Unicode `→`/`°` → ASCII в ui-cli.
- **TD-2** — breadcrumb на луне показывает луну.
- **TD-3** — `system` на планете/луне рендерит планету.
- **TD-29** — YOU-подпись сдвинута ниже маркера.
- **TD-30** — GalaxyMapView padding X/Y разделён.
- **TD-31** — `[Missions]` debug-логи удалены.
- **TD-16** — Lead pursuit.
- **TD-15a** — Render interpolation для ship.

### 🔴 КРИТИЧНО ДО БОЯ

**TD-15: Разделить tick rate и render FPS.**
Сейчас tick = FPS. Логика привязана к Compose-эффекту (60/сек).
Бой невозможен (1 выстрел = 1 tick, при 60 tick/sec — абсурд).
Решение: LogicTick фиксированный (10-30 Hz) + Render loop + interpolation + pausePolicy.
Оценка: 2-3 дня. Риск: 🔴 высокий.
Прогресс: TD-15a ✅ (render interpolation для ship).

**TD-8: Модульная система корабля.**
`maxSpeed/maxAccel/maxTurnRate` hardcoded в FlightEngine.
Все корабли одинаковые. Нужны статы в ShipInstance + Engine classes 1-5.
Оценка: 2 дня + save-миграции. Риск: 🟡 средний.

**TD-18: Content referential integrity (~40% готово).**
Критично при процедурной генерации мира.
4 уровня: Startup validation, Validation перед generation, Runtime fallback, Save migration.
Что есть: GalaxyValidator, SaveMigrator, FileXSource паттерн.
Чего нет: cross-layer validation, unified ContentValidator.
Оценка: 1-2 недели. Риск: 🟡 средний.
⚠️ ДЕЛАТЬ ДО массовой генерации (30+ систем).

**TD-19: Data-driven оружие.**
`WeaponBlueprint` (damage, range, fireRate, energyCost, projectileSpeed).
Оценка: 1-2 дня. Риск: 🟢 низкий.

**TD-20: Combat engine (Фаза 3).**
`:combat-engine`, `:ai-pilot`, `:input-model`, CLI: fire/scan.
Оценка: 4 недели (может ×2). Риск: 🔴 высокий.

### 🟠 АРХИТЕКТУРНЫЙ ДОЛГ

**TD-4: Дублирование данных (grid vs galaxy).**
`content/systems/sol.json` + `app/src/main/resources/galaxy/milky_way.json`.
Одна система — два файла. Уже разъехались (луны).
Решение: единый JSON ИЛИ чёткое разделение + валидатор.
Оценка: 2-4 дня. Риск: 🔴 высокий.

**TD-5: @JsonCreator в galaxy-model.**
Нарушение правил. Файлы: Planet, StarSystem, Galaxy, Facility, Route.
Оценка: 1 день. Риск: 🔴 высокий (save-форматы).

**TD-6b: Дорефакторить QuestCli (Meta/Quest/Mission/Dialogue handlers).**
- TD-6a ✅ (FlightHandler + GalaxyHandler).
- TD-6b — после боя.

**TD-7: safeSpeed формула эмпирическая.**
Вывести из кинематики + property-тест. Оценка: 4 часа.

**TD-35: Co-op (Фаза 7, 6-8 недель).** См. §6.
**TD-36: UI Blueprint (ScreenBlueprint).** См. §7.

### 🟡 ФИЗИКА / ГЕЙМПЛЕЙ

**TD-9:** game_time не сохраняется в save. 2 часа.
**TD-10:** auto-tick только для активной сессии. Глобальный WorldTick. 1-2 дня.
**TD-17:** canLand / autopilot stop хрупко. Снимется с TD-15+TD-16.
**TD-21:** Player stats (learn-by-doing). Рост через EventBus. Diminishing returns. 1-2 недели. После боя+экономики.

### 🟢 ФИЧИ (после боя)

**TD-22:** Магазин кораблей + чертежи. 2-3 недели.
**TD-23:** Экономика / торговля. 2-3 недели.
**TD-24:** AI NPC с целями. 2-3 недели.
**TD-25:** Типы систем (PULSAR, BINARY, BLACK_HOLE, TRINARY). 3-5 дней.
**TD-26:** Zoom в SystemMapView. 1 день.
**TD-27:** Кнопки скорости времени в HUD. 3 часа.
**TD-28:** Facilities на лунах. Зависит от контента.

### 🎨 ВИЗУАЛ (перед релизом)

**TD-32:** Спрайты планет (2D PNG, вращение через шейдер).
**TD-33:** Спрайты кораблей (2D, покачивание, спрайт-листы).
**TD-34:** Чёрная дыра / пульсар (процедурно, 1 вечер).

---

## 5. ПОРЯДОК РАБОТ

### ✅ Фаза A: Стабилизация — ЗАКРЫТА
TD-1b, TD-1c, TD-2, TD-3, TD-29, TD-30, TD-31

### Фаза B: Перед боем (3-4 недели)
1. ~~TD-6a~~ ✅
2. **TD-15 (tick/FPS)** — 2-3 дня 🔴 ← СЛЕДУЮЩЕЕ
3. TD-18 (referential integrity) — 1-2 недели 🔴
4. TD-8 (модули корабля) — 2 дня 🔴
5. TD-19 (оружие) — 1-2 дня 🔴

### Фаза C: Бой (4-6 недель)
6. TD-20 (combat engine) 🔴

### Фаза D: После боя (4-6 недель)
7. TD-4 (единая модель) — 2-4 дня
8. TD-5 (@JsonCreator) — 1 день
9. TD-6b (Meta/Quest/Mission/Dialogue handlers) — 1-2 дня
10. TD-36 (UI Blueprint) — 1-2 недели
11. TD-22 (магазин+чертежи) — 2-3 недели

### Фаза E: Живой мир (4-6 недель)
12. TD-23 (экономика) — 2-3 недели
13. TD-24 (AI NPC) — 2-3 недели
14. TD-21 (player stats) — 1-2 недели
15. TD-25 (типы систем) — 3-5 дней
16. TD-26, TD-27 — 1.5 дня

### Фаза F: Контент (месяцы)
17. 20-30 систем (процедурно + ручные hub)
18. 50-100 квестов, 500+ диалогов, 30+ кораблей
19. Спрайты, звук

### Фаза G: Кооп (6-8 недель)
20. TD-35

### Фаза H: Director + LLM (8-10 недель)
21. Script Kotlin, LLM, Director, Voice

### Фаза I: UI полный (7-9 недель)
22. Меню, settings, save/load UI

### Фаза J: Network + Platform (2-3 месяца)
23. LAN, Steam, протоколы, Steam Workshop

**До играбельного боя: 6-8 недель.**
**До Steam-готов (Early Access): 4-6 месяцев.**
**До 1.0: 12-18 месяцев.**

### КРИТИЧЕСКИЕ ЗАВИСИМОСТИ

1. TD-15 до TD-20 — бой невозможен без tick/FPS.
2. TD-18 до массовой генерации — иначе краши.
3. TD-8 до TD-22 — магазин без модулей бессмысленен.
4. TD-19 до TD-20 — оружие до боя.
5. TD-4 до 20+ систем — дублирование взорвётся.
6. TD-23 до TD-24 — NPC торгуют в экономике.
7. TD-35 после боя — иначе нечего делать вместе.
8. TD-36 до массового UI — иначе мододелы не смогут.
9. Фаза H после ядра — иначе хайп без игры.

---

## 6. CO-OP DESIGN (TD-35, Фаза 7)

### Модель: MMO-style в инди-обёртке

**Analogies:**
- Borderlands: мир shared, прогресс per-player.
- Destiny 2: server-authoritative.
- **Наш вариант:** shared world + **player-owned saves** + host validation + history log.

### Что SHARED, что PER-PLAYER

**SHARED:** мир, NPC, станции, орбиты, мировые события, фракционная репутация, последствия квестов, экономика.
**PER-PLAYER:** кредиты, инвентарь, корабль, активные/завершённые квесты, NpcRelation, Player stats, visited systems, диалоговые флаги. **Save — у каждого свой.**

### Quest scope (3 значения)
- `repeatable` — сколько угодно.
- `once_per_player` — один раз на игрока.
- `once_global` — один раз на мир.

### Save структура (у КАЖДОГО свой)
```json
{
  "playerId": "player_a",
  "personal": { "credits", "quests", "stats", "npcRelations" },
  "worldSnapshot": { "currentSystemId", "factions", "worldEvents" },
  "history": [ ... append-only events ... ],
  "checksum": "sha256:..."
}
```

### Anti-cheat (host validation)
- Каждый игрок имеет checksum своего save.
- При соединении хост валидирует.
- Откат при чите.

### History log
Append-only, shared, merge при соединении.

### Solo ↔ Co-op transition
- Personal — всегда свой.
- World — от хоста.
- Solo — свой worldSnapshot.
- B вылетел → save сохранён. Прогресс не теряется.
- Хост вылетел → B продолжает solo.

### Подзадачи TD-35
- TD-35a: scope на квестах — 1 день
- TD-35b: Player-owned save format — 2-3 дня
- TD-35c: Checksum / signature — 2-3 дня
- TD-35d: Host validation — 1-2 недели
- TD-35e: History log + merge — 3-5 дней
- TD-35f: WorldEvent vs PlayerEvent — 2 дня
- TD-35g: AppContext → interface — 1 неделя
- TD-35h: Sync + Solo/Co-op transition — 1-2 недели
- TD-35i: UI (lobby, HUD) — 3-5 дней

**Итого: 6-8 недель.** Риск 🔴.

### Что уже заложено (~50%)
- playerId в events
- PlayerState отдельно от world
- NpcRelation личные
- EventBus
- SaveMigrator
- suspend API
- MultiplayerEngine каркас

### Ключевые правила коопа
1. Мир shared, персонажи личные, квесты per-player.
2. scope на квестах обязателен.
3. Server-authoritative (хост — истина).
4. **Save — у каждого свой (не у хоста).**
5. once_global = A проходит, B пропускает.
6. LLM — только на хосте, broadcast всем.
7. **MVP кооп можно выпустить с save у хоста (4 недели). Full — патч 2.0.**

---

## 7. UI BLUEPRINT (TD-36)

### Проблема
Каждый экран хардкод в Compose. Мододелы не могут делать UI. `PlanetScreen.kt`, `FacilityScreen.kt`, `MissionScreen.kt` — 700+ строк вручную.

### Решение
`ScreenBlueprint` — JSON-описание экрана. Один `BlueprintRenderer` в Compose.

```json
{
  "screenId": "planet_view",
  "title": "$planet.name",
  "sections": [
    { "type": "header", "text": "$planet.name" },
    { "type": "text", "text": "$planet.description" },
    { "type": "stat", "label": "Population", "value": "$planet.population" },
    { "type": "list", "title": "Facilities",
      "source": "$planet.facilities",
      "item": { "type": "button",
                "text": "$facility.name ($facility.type)",
                "action": { "type": "enter_facility", "id": "$facility.id" } } }
  ]
}
```

### Что blueprint'ить
- Меню, списки, формы, диалоги, PlanetScreen, FacilityScreen, MissionScreen, QuestListScreen.

### Что НЕ blueprint'ить
- SystemMap, GalaxyMap (Canvas).
- Бой (графика).

### Что даёт
- Мододелы делают UI без кода.
- Единый стиль, i18n автоматом.
- Быстрее добавление экранов.
- Тестируемость через JSON.

### Оценка
1-2 недели. **Когда:** Фаза D.

---

## 8. MODDING PLATFORM (Фаза 5+)

### Философия
Ты строишь **платформу**, не игру. Analogies: Minecraft, Skyrim, Factorio, KR2.
**Роль:** Ты — **автор платформы**, не создатель всего контента.

### Что готово (~60%)
- Модульная архитектура (45+ модулей)
- Data-driven (JSON)
- Blueprint / Quest / Dialogue системы
- EventBus, save-миграции, suspend API

### Что нужно
1. **Мод-API** — Kotlin Script + JSON (Lua отложен, см. §2 — выбран Kotlin Script).
2. **Редакторы** — квестов, систем, кораблей.
3. **Документация** — API, туториалы, примеры.
4. **Server tools** — standalone server, LAN setup.
5. **Steam Workshop** — интеграция.

### Мод-API дизайн
- **Kotlin Script** для ядра (производительность).
- **JSON** для контента.
- **Sandbox** — мод не ломает игру.
- **Semantic versioning** — совместимость.

### Порядок
- Фаза 5: базовый мод-API.
- После релиза: редакторы, документация, Workshop.

### Что НЕ делать
- Не закрывать API (комьюнити уйдёт).
- Не делать DLC «моды за деньги».
- Не игнорировать мододелов (это твоя армия).

---

## 9. ПИРАТСТВО — СТРАТЕГИЯ

**Философия:** пиратство = free marketing, не потеря.

### Что делать
- Не DRM.
- Честная цена ($15-20).
- Free demo (2-3 системы).
- Steam Workshop (моды только там).
- Регулярные обновления.
- Комьюнити-ориентированность.

### Модели
- Cave Story, Dwarf Fortress — freeware → Steam (успех).
- Factorio, RimWorld — утечки → миллионы продаж.

### Что не делать
- Не воевать с пиратами.
- Не Denuvo.
- Не кастрат-версии.

**Ключ:** пират = потенциальный покупатель.

---

## 10. ЦЕНООБРАЗОВАНИЕ

**$5 — ошибка.** Сигнал «маленькая поделка».

| Сценарий | Что есть | Цена |
|---|---|---|
| Early Access (3-4 мес) | Бой, 10 систем, 20 квестов, спрайты | $10-12 |
| 1.0 релиз (12-18 мес) | Бой, экономика, NPC AI, 30 систем, кооп MVP | $18-22 |
| Definitive (2-3 года) | Полный кооп, LLM, моды, 50+ систем | $25-30 |

**Конкуренты:** Starsim $15, VoidExpanse $10, SpaceBourne 2 $20, Star Valor $20, Avorion $25.
**Steam берёт 30%, tax ~20%.** При $20: ~$11 чистыми.

**Правило:** цена = сигнал качества.

---

## 11. ТОН / СЕТТИНГ

**Серый космос** (Firefly, Expanse, KR2). Не оптимистичный, не grimdark.

**Что работает:**
- У каждого NPC — своя правда.
- У каждой фракции — свои интересы.
- У каждого выбора — своя цена.
- Мир **не судит** игрока.
- Игрок **сам делает выводы**.

**Что плохо:**
- Чистый оптимизм (Starfield) — скучно.
- Чистый пессимизм (Warhammer) — утомляет.
- Морализаторство — не верят.

**Усиление деталями:**
- Названия баров: «The Drunken Pilot», «Rust Bucket», «The Last Drop».
- Описания планет с лором, не «Homeworld of humanity».
- Репутация с последствиями.

---

## 12. СТАТУСЫ TD

| TD | Тема | Приоритет | Готовность |
|---|---|---|---|
| TD-1b | CLI land distance | ✅ | 100% |
| TD-1c | Unicode→ASCII CLI | ✅ | 100% |
| TD-2 | Breadcrumb moon | ✅ | 100% |
| TD-3 | system on moon | ✅ | 100% |
| TD-4 | Data duplication | 🟠 арх | 0% |
| TD-5 | @JsonCreator | 🟠 арх | 0% |
| TD-6a | CLI refactor (Flight+Galaxy) | ✅ | 100% |
| TD-6b | CLI refactor (Meta+Quest+Mission+Dialogue) | 🟠 арх | 0% |
| TD-7 | safeSpeed formula | 🟡 физ | 0% |
| TD-8 | Ship modules | 🔴 до боя | 0% |
| TD-9 | game_time save | 🟡 физ | 0% |
| TD-10 | World tick | 🟡 арх | 0% |
| TD-15 | tick/FPS | 🔴 до боя | 25% (15a ✅) |
| TD-16 | Lead pursuit | ✅ | 100% |
| TD-17 | canLand dist | 🟡 физ | 50% |
| TD-18 | Referential integrity | 🟠 арх | 40% |
| TD-19 | Weapon data | 🔴 до боя | 0% |
| TD-20 | Combat engine | 🔴 до боя | 0% |
| TD-21 | Player stats | 🟢 фича | 0% |
| TD-22 | Ship shop | 🟢 фича | 0% |
| TD-23 | Economy | 🟢 фича | 0% |
| TD-24 | NPC AI | 🟢 фича | 0% |
| TD-25 | System kinds | 🟢 фича | 0% |
| TD-26 | Zoom | 🟢 фича | 0% |
| TD-27 | Time speed UI | 🟢 фича | 0% |
| TD-28 | Moon facilities | 🟢 фича | 0% |
| TD-29 | YOU overlap station | ✅ | 100% |
| TD-30 | Blackwater clip | ✅ | 100% |
| TD-31 | Debug [Missions] | ✅ | 100% |
| TD-32-34 | Art | 🎨 визуал | 0% |
| TD-35 | Co-op | 🔴 арх | 50% фундамент |
| TD-36 | UI Blueprint | 🟠 арх | 0% |

---

## 13. КЛЮЧЕВЫЕ ФАЙЛЫ

```
oncraft/
├── AI_CONTEXT.md                    ← этот файл
├── settings.gradle.kts              ← 45+ модулей
│
├── :core, :entity-model, :template-model
├── :item-model, :inventory-model, :character-model, :ship-model
├── :quest-model, :formula, :parser-qm, :parser-qmm, :engine
├── :galaxy-model, :galaxy-engine
├── :player-model, :player-engine
├── :mission-model, :mission-engine
├── :dialogue-model, :dialogue-engine
├── :blueprint-model, :blueprint-engine
├── :grid-model, :system-state, :tick-model, :flight-engine
├── :event-model, :event-engine
├── :multiplayer-model, :multiplayer-engine (заглушка)
├── :save-model, :i18n, :ui-cli, :ui-desktop, :app
│
├── app/src/main/kotlin/org/oncraft/app/
│   ├── Main.kt (113 строк)
│   ├── AppContext.kt (307 строк)   ← DI-граф
│   ├── source/                     ← File*Source
│   └── system/SystemSession.kt, SystemSpawner.kt
│
├── ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/
│   ├── Main.kt (700+ строк)
│   ├── SystemMapView.kt, GalaxyMapView.kt
│   ├── PlanetScreen.kt, FacilityScreen.kt, DialogueScreen.kt
│   ├── QuestListScreen.kt, QuestScreen.kt, MissionScreen.kt
│   └── PlayerHud.kt
│
├── ui-cli/src/main/kotlin/org/oncraft/ui/cli/
│   ├── QuestCli.kt (1480 строк, TD-6a)
│   ├── CliContext.kt
│   ├── FlightSession.kt
│   ├── command/
│   │   ├── Command.kt, CommandParser.kt
│   ├── handler/                    ← НОВОЕ (TD-6a)
│   │   ├── FlightHandler.kt
│   │   ├── GalaxyHandler.kt
│   │   ├── GalaxyLoader.kt         ← top-level ensureGalaxyLoaded
│   │   └── SystemStateView.kt      ← top-level showSystemState
│   └── render/
│       ├── SystemMapRenderer.kt, GalaxyRenderer.kt, AnsiRenderer.kt, Style.kt
│
├── content/
│   ├── systems/sol.json (grid: координаты, орбиты, луны)
│   ├── blueprints/*.json (11)
│   ├── missions/*.json (4)
│   ├── dialogues/*.json (1)
│   └── factions/*.json (4)
│
├── app/src/main/resources/galaxy/milky_way.json  ← galaxy: имена, facilities, луны
│
├── i18n/src/main/resources/i18n/   ← ⚠️ РЕАЛЬНЫЙ runtime store
│   ├── messages_en.properties
│   ├── messages_ru.properties
│   └── messages_<locale>.properties (de, es, fr, it, ja, ko, pt-BR, zh)
│
└── quests/ (example.qm, lost_cargo.qmm, ...)
```

---

## 14. КОМАНДЫ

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
Loaded 4 factions
Loaded 11 blueprints
Loaded 4 missions
Loaded 1 dialogues
```

---

## 15. ЧТО НЕ ДЕЛАТЬ

- Не делать unified save (отложено).
- Не добавлять @JsonCreator в data-классы.
- Не использовать PowerShell для `.properties`.
- Не долбить GigaCode если застрял 5+ итераций — сменить подход.
- Не делать 2 фазы в одной сессии.
- Не забывать `Remove-Item` + `clean` перед `installDist`.
- Не верить отчётам GigaCode — проверять `Get-Content`.
- Не начинать кооп до боя.
- Не гнать контент до ядра.
- Не делать LLM до работающей игры.
- Не удалять системы из content, если на них есть ссылки (TD-18).
- Не продавать игру за $5.
- Не делать DRM.
- Не воевать с пиратами.
- Не blueprint'ить Canvas-экраны.
- **Не трогать `core/src/main/resources/messages_*.properties`** — мёртвый store.
- **Не перезаписывать файлы целиком без запроса** (GigaCode иногда «улучшает»).

---

## 16. ФИЛОСОФИЯ

- **Ядро прежде косметики.** Архитектура прежде контента.
- **Маленькие шаги.** Один TD = один коммит.
- **Проверка на диске.** GigaCode врёт.
- **Одиночка не может всё.** Модули, мини-игры, наращивание.
- **КР2-дух.** Оболочка + мини-игры. Не «Space Skyrim».
- **Платформа, не игра.** База + комьюнити.
- **Долгосрочная перспектива.** 12-18 месяцев до 1.0.
- **Играть каждые 2 недели.** Находить дыры. Чинить.
- **Серый космос.** Не оптимистичный, не grimdark.
- **Пиратство — маркетинг.** Не бороться.
- **Кооп — MMO-style.** Player-owned saves.

---

## 17. ЧТО ХОЧЕТ ПОЛЬЗОВАТЕЛЬ

- **Космический симулятор в стиле КР2**, не «RPG с квестами».
- **Полёт в системе** — не телепорт.
- **Живой мир** — NPC с целями, экономика, события.
- **Мини-игры как в КР2** — оболочка + модули.
- **Кооп** — solo и вместе. Прогресс не теряется.
- **LLM** — Director, narration, генерация (Фаза 5).
- **Тон:** серый космос.
- **20-30 систем** — не 1000.
- **Идеал-класс корабль** — легендарная цель за 50-100 часов.
- **Learn-by-doing** — stats растут от действий.
- **Модульная архитектура** — мини-игры подключаются.
- **Data-driven** — контент в JSON.
- **Платформа для мододелов** — tools, API, Workshop.
- **Мододелы делают мясо.** Ты — база.
- **MMO-style кооп в инди-обёртке.**
- **Цена:** $15-20, не $5.
- **Пиратство — не проблема.** Стратегия.
- **UI Blueprint** — для мододелов и скорости.

---

## 18. КОМАНДА

**Ты** — один человек. Техлид. Оркестрируешь AI (Claude + GigaCode).
**Claude** — архитектор. Даёт промты. Думает системно.
**GigaCode** — исполнитель в IDE. Часто ошибается. Ты **проверяешь**.

**Твой стиль работы (важно!):**
- Проверяешь каждую гипотезу (Get-Content).
- Отказываешься от «идеала» — «приемлемо» работает.
- Держишь архитектуру в голове.
- Не сорвёшься на контент.
- Дисциплина в приоритетах.

**Цель:** построить **работающее ядро** и **платформу** для модов. Не «выпустить игру за месяц».

---

*Обновлять при значительных изменениях.*
*Скидывать первым сообщением в новой сессии.*
*Версия: 2026-09-21 v3.*