# OnCraft — AI Context

> Скидывай первым сообщением в новой сессии.
> Обновлено: 2026-09-20 (Фаза 1 закрыта, Фаза 2 — 30%, 2.9 — миссии в GUI).

---

## TL;DR

- **Проект**: OnCraft — космическая RPG в духе Space Rangers 2. Kotlin/JVM, data-driven.
- **Путь**: `C:\Users\User\IdeaProjects\oncraft`
- **Стек**: Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, coroutines
- **Терминал**: Windows PowerShell 5.1 (НЕ 7), UTF-8 через `chcp 65001`
- **Состояние**: 40+ модулей, 800+ тестов, играбельный CLI.
- **Фаза 1 закрыта**: спавн NPC + системная карта работают.
- **Фаза 2**: ⚪ 30% (LOD, persistent NPC, reputation end-to-end, missions GUI).
- **Следующее**: 2.9b-fix3 (reactive missionLog), 2.9c (breadcrumb), 2.9e (rewards), content gen.
- **Особенность**: работаем через GigaCode. Ошибается — проверяем каждый шаг через Get-Content.

---

## 1. Проект

**Тип**: космический симулятор + RPG в духе КР2.
**Стек**: Kotlin 2.1.20, JVM 17, Gradle 8.13 (Kotlin DSL), Jackson 2.18.2, JLine 3.29, kotlinx-coroutines 1.10.1, SLF4J 2.0.16.

**Модули (40+)**: core, entity-model, template-model, item-model, inventory-model,
character-model, ship-model, quest-model, formula, parser-qm, parser-qmm, engine,
galaxy-model, galaxy-engine, player-model, player-engine, mission-model, mission-engine,
dialogue-model, dialogue-engine, blueprint-model, blueprint-engine, grid-model,
system-state, tick-model, flight-engine, event-model, event-engine, multiplayer-model,
multiplayer-engine, save-model, i18n, ui-cli, app.

**Что работает:**
- Квесты (.qm/.qmm), формулы
- Галактика: 6 систем, 14 маршрутов, топливо, прыжки, автопилот
- Спавн NPC: детерминированный (seed), по зонам, LRU-кэш
- Системная карта в CLI: ASCII, 50×20
- Планеты, станции, jump points
- Blueprint'ы (11): ship + pilot + inventory + loot + faction
- Missions, Dialogues (JSON)
- Игрок: кредиты, инвентарь, репутация
- Save/load + миграции v1→v4 + атомарная запись
- EventBus (18+ типов)
- i18n: EN + RU + 8 заглушек

- **Полный игровой цикл** ✅ (проверено 2026-09-19)
  - enter → autopilot → land → visit → leave → takeoff → start quest → choose → status
  - Все 10 шагов работают без ошибок.

- **Persistent NPC** ✅ (2b-3)
  - NPC переживают enter/leave: `InstanceRegistry` хранит их с stable ID
  - Координаты/фракция сохраняются, координаты восстанавливаются из location
  - В одной сессии (в памяти)

- **Репутация работает end-to-end** ✅ (2d-4)
  - QuestCompletedRule → faction rep
  - example.qm: factionId="federation" → +20 за квест
  - `player` показывает Reputation
  - ReputationEngine: чистая логика (event + context → deltas)
  - ReputationRuleRegistry + QuestCompletedRule с factionIdProvider
  - questFactions Map: QuestStartedEvent → currentQuestSync() → factionId (sync)
  - CoroutineScope(Dispatchers.Default + SupervisorJob()) для suspend вызовов
  - PlayerEngine.addReputation(factionId, delta) применяется через EventBus subscribe

- **AppContext** ✅ (2e-1..2)
  - createAppContext() — DI-граф в отдельном файле (307 строк)
  - Main.kt: 350 → 113 строк (-68%)
  - createStarterShip: private → internal

- **Mission system end-to-end** ✅ (2.9)
  - MissionScreen: Available / Active / Completed
  - Миссии в разных заведениях (Spaceport, Bar, Government)
  - Objectives последовательны (`canMarkObjective` — только по порядку)
  - Progress 0% → 33% → 66% → 100%
  - Прогресс отслеживается через EventBus (SystemJumpedEvent, FacilityEnteredEvent, и т.д.)

- **Фаза 2 — ЗАКРЫТА** ✅ (2026-09-19)
  - 2a: world-model + world-engine (LOD tiers)
  - 2b-1..4: PersistentInstance, InstanceRegistry, persistent NPC,
    NpcFlag + NpcPriorityScorer
  - 2c: NpcRelation (personal reputation, effectiveOpinion)
  - 2d-1..4: reputation end-to-end (QuestCompletedRule → faction rep) + 2d-4-fix (sync questFactions)
  - 2d-5a..c: faction-model + JSON (4 фракции), FileFactionSource, FactionRegistry в AppContext, показ имени фракции в player info
  - 2e-1..2: AppContext + main() refactored (350 → 113 строк)
  
- **GUI-слой (ui-desktop)** ✅ работает:
  - 2.5a: Compose Desktop окно + jvmArgs для resource dirs
  - 2.5b: GalaxyMap на Canvas (6 систем, 14 маршрутов, подписи, pan)
  - 2.5c: SystemMap + навигация Screen.Galaxy ↔ Screen.System
  - 2.5d-1: PlayerHud (credits, HP, shield, fuel, rep) + AppContext + pan
  - 2.5d-2: игрок (жёлтый с обводкой) + NPC (по faction: red/teal/gray)
  - 2.5d-fix: credits из save (`-Doncraft.saves.dir=../saves`), оранжевая звезда
  - 2.5e-1: клик по планете → galaxyEngine.land → PlanetScreen → takeOff → Screen.System
  - 2.5e-2: клик на facility → FacilityScreen (заглушка)
  - 2.5f: DialogueScreen + actions (give_credits, set_flag) + observable HUD (playerRefresh++)
  - 2.5g: QuestScreen + интеграция с QuestEngine + formatParam (9.0 → 9)
  - 2.5h: QuestListScreen + FileQuestIndexSource (index по .qm)
  - 2.5i: QuestTrigger model (8 подтипов) + parsing в FileQuestIndexSource
  - 2.5j: QuestTrigger.matches() + фильтрация квестов по контексту
  - 2.5k: QuestTriggerContext из galaxyEngine (systemId, planetId)

- **QuestTrigger** ✅ (2.5i-k)
  - 8 подтипов: Galaxy, System, Planet, Facility, Npc, Event, Condition, Manual
  - Фильтрация по контексту: systemId, planetId, facilityId
  - Manual fallback: если triggers пусто → квест виден везде
  - Data-driven: положил .qm с trigger → квест появился где надо
  - Для AI-нарратора и DLC

### Полная GUI-петля
GalaxyMap → SystemMap → PlanetScreen → FacilityScreen
  → DialogueScreen (кредиты +500, HUD обновляется)
  → QuestScreen (Campfire → Dark Cave → Treasure → Victory)
  → Close → обратно на FacilityScreen

**Тесты**: 800+ (все зелёные).

---

## 2. Пользователь

- **Одиночка**. Мыслит системно, архитектурно.
- **Устаёт** от долгих задач. Нужен отдых. **Не давить.**
- **Стиль**: русский, термины английские, прямые ответы без воды.
- **Принимает «не сейчас»**. Проверяет гипотезы.
- **Видит картинку в голове** — конкретно описывает геймплейные сцены.

---

## 3. Ключевые архитектурные решения

### 3.1 Game loop = B (real-time + manual pause)
Pause policy — runtime-опция хоста, в `GameState.pausePolicy`, не в `LobbyConfig`.
Значения: `Free / Vote / HostOnly / Disabled`.

### 3.2 Replay
Записывает: `InputEvent`, `TimeCommand`, seed, `StartTick`, stateful снаряды.
Не записывает: эффекты, лазеры. `InputEvent` и `GameEvent` — разные потоки.

### 3.3 Save — гибрид
`snapshot.json + eventlog.json + meta.json`. Snapshot каждые 60–300 тиков.
Миграции накапливать, не удалять. Расположение: `%USERPROFILE%\Saved Games\OnCraft\`.

### 3.4 Multiplayer-ready с первого дня
`playerId` в каждом InputEvent/TimeCommand. `tick` везде. Сервер авторитетен.
`protocolVersion` в handshake.

### 3.5 Platform abstraction
Всё через `PlatformService`. `:platform-api` + `:platform-stub` — Фаза 3.5.
`:platform-steam` — Фаза 7c. Никогда не звать Steam напрямую.

### 3.6 Детерминизм
Double + сервер-авторитет. Fixed timestep. Seeded RNG везде.
Клиент предсказывает, сервер — истина. Периодический snapshot sync.

### 3.11 MemoryStore (память бортового компьютера)
- Три слоя: **working / episodic / semantic**.
- Hierarchical summarization (пирамида L0→L3).
- Retrieval по тегам + важности, топ-K в контекст.
- Narration LLM **НЕ знает будущее**.
- Director — отдельная система, знает сценарий, говорит через события.
- Модули: `:memory-model`, `:memory-engine` (5a), `:director-model`, `:director-engine` (5c).

### 3.14 Instances (persistent vs transient)
- Blueprint — шаблон, не сохраняется.
- Transient — не сохраняется, регенерируется.
- Persistent — сохраняется: `instanceId + blueprintId + overrides + location`.
- Location: `InSystem / OnPlanet / InTransit / Destroyed / Unknown`.
- Uniqueness: `maxAlive, respawnable, uniqueName` в blueprint.
- `InstanceDirectory` — индекс, строится при load.

### 3.15 Simulation LOD + NPC brain
Tier: `NEAR / MID / FAR / DORMANT`. Near 60Hz, Mid 10Hz, Far раз в 100 тиков.
`NpcBrain` интерфейс. `RuleBasedBrain` (массовка), `LlmBrain` (5–20 важных).
LLM по событию, не по тику. Лимиты: 10k NPC с LOD, 1k без.

### 3.16 NPC priority / relevance LOD
Флаги: Player-driven (Nearby, Targeted, Attacked, Helped, Met), World-driven,
Temporal. Priority score → tier. Флаги снимаются через время.
Save: только Player-driven + `lastAttackTick`.

### 3.17 NpcRelations + personal reputation
Faction rep (есть) — общая. Personal rep (новое) — per-NPC, per-player.
Notes — факты для LLM. Effective = `factionRep * 0.6 + personalRep * 0.4`.

### 3.18 Reputation mechanics
4 источника: пассивные (EventBus), активные (persuade/bribe/intimidate/gift),
косвенные (factions/rumors), временные (распад).
4 механики: Request, Persuasion, Obligation, Mood.
Модули: `:reputation-engine`, `:persuasion-engine` (Фаза 2).

### 3.19 NPC generation policy
Спавн — процедурный, seed-based. **Без LLM.**
Косметика (имя, описание) — LLM async, не блокирует. Fallback: имя из blueprint.
Уникальные NPC — Director-driven, 5–20 за игру. Валидация + fallback.
Модули: `:npc-generator`, `ProceduralGenerator`, `LlmGenerator`, `HybridGenerator` (5a).

### 3.20 Scripts — Kotlin Script вместо Lua
Для внутренних квестов и Director — **Kotlin Script**.
Кэшировать скомпилированные скрипты. API экспериментальный.
Lua — только для моддинга от игроков (если появится).

### Карта — два уровня
- **Галактическая**: системы, маршруты, прокладка пути, autopilot.
- **Системная**: солнце, планеты, станции, корабли, игрок.
- Карта — не модуль, а вид. `:navigation-engine` + `:ui-map` (Фаза 3.5+).

---

## 4. Фазы (порядок: 1 → 2 → 4 → 3 → 3.5 → 5 → 6 → 7)

| # | Фаза | Время | Статус |
|---|---|---|---|
| 0 | Фундамент | — | ✅ 100% |
| 1 | Blueprint + Пространство | 4 нед | ✅ ЗАКРЫТА |
| 2 | Actions + World (LOD, priority, relations, rep) | 2 нед | ⚪ 0% |
| 4 | Квесты | 4 нед | 🟡 35% |
| 3 | Бой + AI-пилот | 4 н��д | ⚪ 0% |
| 3.5 | Compose + Platform + Audio | 3 нед | 🟡 10% |
| 5 | Director + Kotlin Script + Voice | 8–10 нед | ⚪ 0% |
| 6 | UI полный | 7–9 нед | 🟡 8% |
| 7 | Network + Platform | 2–3 мес | 🟡 10% |

**Почему 4 до 3:** квесты не блокируются, бой требует LOD/priority из Фазы 2.
Заглушка боя — в Фазе 2.

**Критические приоритеты (не двигать):**
- Фаза 1 → Фаза 2 (мир).
- Спавн → Бой.
- Фаза 2 → Бой (LOD обязателен).

---

## 5. Что сделано в последней сессии (2026-09-19)

### Спавн NPC — Фаза 1 ЗАКРЫТА
- `SystemSpawner` (app/.../system/): детерминированный спавн.
- Seed: `gameSeed.xor(systemId.hashCode().toLong())`.
- Зоны: sol/ac → patrol+trader (3), sirius/tc → trader+aggressive (4),
  ironhold → aggressive+trader (5), blackwater → aggressive (6).
- Мин. дистанция от игрока: 200 ед., между NPC: 50 ед.
- `SystemSession.start(map, playerShip, extraShips = emptyList())`.
- Связано: `Main.kt → sessionLoader → enter <system>`.

### Системная карта в CLI
- `SystemMapRenderer` (ui-cli/.../render/): ASCII 50×20.
- Bounding box с padding 10%, Y-инверсия.
- Символы: `@` игрок, `*` звезда, `o` планета, `#` станция, `^` jump, `n` NPC.
- Приоритеты: игрок > NPC > станция > планета > jump > звезда.
- Вызов: `showSystemState` в QuestCli.kt.

### Проверка
enter ironhold
→ карта + Contacts (pirates, corsairs, traders)

### README.md обновлён
- 40+ модулей, 800+ тестов, Фаза 1 закрыта.

### Известные мелочи (backlog)
- Дубликаты имён NPC — у blueprint'ов фиксированный customName.
- Кириллические `с`, `а`, `е` в CLI не распознаются. Нормализация — backlog.

### Persistent NPC — что НЕ работает (backlog)
1. **Реестр не сохраняется в save.** `instanceRegistry` — локальная переменная в main(). При перезапуске приложения — пустая. NPC создаются заново. Значит: в одной сессии NPC стабильны, между сессиями — нет. Это следующий подшаг — `:save-model` + InstanceSaveSection.
2. **DEAD NPC не удаляются из реестра.** Если NPC убит — остаётся в registry навсегда. При fresh spawn добавится новый рядом. Backlog 2b-4: `cleanupDead()`.
3. **ID не видны в Contacts.** Координаты совпадают — доказательство есть. Но чтобы видеть явно, можно было бы добавить `[a3f8c201]` в вывод. Backlog.

### Фаза 2 — backlog интеграции
- InstanceRegistry не сохраняется в save — NPC stable только в одной сессии (backlog 2b-5)
- NpcPriorityScorer не интегрирован в tick (backlog)
- NpcRelation не используется в gameplay (backlog)
- `ControllerType.AI_PIRATE` у всех NPC (включая трейдеров).
- Aspect ratio 50×20 при range ~950×950 даёт сжатие по Y.
- `minDistanceFromPlayer` в SpawnRules — декоративный (хардкод в randomPosition).

### Репутация — backlog
- questFactions Map растёт вечно, нет очистки — memory leak
- Race condition: Dispatchers.Unconfined + mutableMapOf — небезопасно
- currentTick=0L в ReputationContext — заглушка, не используется
- `c 1` после COMPLETED даёт «индекс вне диапазона» вместо «квест завершён»
- Нет ShipAttackedEvent/ShipDestroyedEvent — нельзя добавить combat rep rules
- Нет faction JSON файлов — фракции ещё не процедурные

---

## 6. Открытые баги (не критично)

- `goto` до `map` → «Galaxy not loaded. Use 'map' first». Должно быть lazy-load.
- Кириллица в именах тестов (`Bg3 round-trip ╤Б initiative`) — риск на Gradle 9.
  Заменить на латиницу.
- Gap в templateIds: blueprints ссылаются на `raider_ship`, `corvette`,
  `aggressive_pirate`, `laser_mk1` — которых нет в `starter.json`. Fallback работает.
- `behavior: "trader" / faction: "corsairs"` — не проверено, есть ли enum.

---

## 7. Content gaps

- 6 систем, но миссии/диалоги только для `sol`.
- Миссии (5) и диалоги (4) — не генерировались.
- .qm квесты (3) — не генерировались.
- Level designer AI на паузе (пока нет спавна).

---

## 8. Правила проекта

1. Только ASCII в CLI и properties. Unicode-декорации (`─`, `│`, `📍`, `★`) — ломаются.
2. Плейсхолдеры `{0}`, `{1}`, не `%s`.
3. `Messages` — параметр/класс, не object.
4. `api` для библиотечных, `implementation` для прикладных.
5. Иммутабельные состояния.
6. `org.oncraft.core.errors.Result`, не `kotlin.Result`.
7. `@JsonTypeInfo` + `@JsonSubTypes` для sealed.
8. `FAIL_ON_UNKNOWN_PROPERTIES = false`.
9. Save-секции — `Map<String, JsonNode>`.
10. НЕ `@JsonCreator` в data-классах.
11. `@get:JsonIgnore` на computed getters.
12. Атомарная запись save: `writeString(tmp)` → `move(ATOMIC_MOVE)`.
13. `playerId` в каждом InputEvent и TimeCommand.
14. `tick` везде.
15. InputEvent и GameEvent — раздельно.
16. Pause policy — в `GameState`, не в `LobbyConfig`.
17. Все платформенные вызовы — через `PlatformService`.

### .properties — КРИТИЧНО
- **НИКОГДА** PowerShell для записи. CP1251 + BOM + склейка строк.
- Использовать: GigaCode `write_file`, Kotlin-скрипт с `Charsets.UTF_8`,
  или `[System.IO.File]::WriteAllText($path, $text, [System.Text.UTF8Encoding]::new($false))`.
- Проверка: счёт LF/CR байтов (должно быть 100+ каждого).

### Gradle-кэш ловушка
При изменениях в `src/main/resources/`:
.\gradlew.bat clean --rerun-tasks
.\gradlew.bat build :app:installDist --rerun-tasks

Не `--rerun-tasks` без `clean`.

---

## 9. GigaCode — ошибки и правила

**Частые ошибки:**
- Показывает diff, но не применяет → проверять `Get-Content`.
- Создаёт файлы, которых нет → проверять `Get-ChildItem`.
- Склеивает строки в properties.
- Теряет параметры методов.
- Забывает второй похожий метод.
- Залезает в чужие модули.
- Использует `kotlin.Result` вместо `org.oncraft.core.errors.Result`.
- Пишет в CP1251 → `chcp 65001`.
- Создаёт BOM.
- Заменяет `{0}` на `%s`.
- Хардкодит строки.
- Оставляет Unicode-декорации.
- «Улучшает» без запроса.

**Правила:**
1. Маленькие шаги. 1 файл = 1 промт.
2. Проверять с диска (`Get-Content` + `Get-ChildItem`).
3. Явные запреты на чужие модули.
4. Стоп после каждого шага.
5. `git checkout -- <модуль>` при поломке.
6. `git commit` перед рискованными шагами.

**Формат промта:**
[ЧАСТЬ X — задача]
ЖЁСТКИЕ ПРАВИЛА

НЕ трогать :<список>.

Только :<целевые>.

Сначала Get-Content файла.
[Пошаговый план]
ПРОВЕРКА
.\gradlew.bat :<модуль>:build --rerun-tasks
<верификация через Get-Content>
ФОРМАТ ОТВЕТА

Diff <файл>.

Подтверждение (Get-Content / Select-String).

git status.

BUILD SUCCESSFUL / FAILED.

Стоп.

---

## 10. Окружение

**PowerShell 5.1** (НЕ 7):
- Нет `Format-Hex -Count`.
- `Out-File -Encoding UTF8` добавляет BOM — не использовать.
- UTF-8 без BOM: `[System.IO.File]::WriteAllText($path, $text, [System.Text.UTF8Encoding]::new($false))`.

**Сборка:**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
Remove-Item -Recurse -Force .\app\build -ErrorAction SilentlyContinue
.\gradlew.bat clean build :app:installDist --rerun-tasks
chcp 65001
.\app\build\install\app\bin\app.bat
```

JLine dumb terminal — норма, TYPE_DUMB фикс уже применён.

---

## 11. Ключевые файлы

```
oncraft/
├── AI_CONTEXT.md                    ← этот файл
├── README.md                        ← витрина
├── settings.gradle.kts              ← 40+ модулей
│
├── app/src/main/kotlin/org/oncraft/app/
│   ├── Main.kt                      ← точка входа, DI
│   └── system/
│       ├── SystemSession.kt         ← сессия полёта
│       └── SystemSpawner.kt         ← спавн NPC (новый)
│
├── ui-cli/src/main/kotlin/org/oncraft/ui/cli/
│   ├── QuestCli.kt                  ← главный цикл, 74 KB
│   └── render/
│       ├── SystemMapRenderer.kt     ← ASCII-карта (новый)
│       └── GalaxyRenderer.kt
│
├── content/
│   ├── systems/*.json               ← 6 grid-моделей
│   ├── blueprints/*.json            ← 11 blueprints
│   ├── missions/, dialogues/
│
├── app/src/main/resources/
│   ├── templates/starter.json
│   └── galaxy/milky_way.json
│
└── quests/example.qm, gelios.qm
```

---

## 12. Что НЕ делать

- Не генерировать контент, пока нет спавна (спавн есть — можно).
- Не LLM в hot path спавна.
- Не LLM для массовки/мусора.
- Не делать бой раньше квестов.
- Не делать Compose раньше данных.
- Не пихать всё в один модуль.
- Не хардкодить строки.
- Не использовать Unicode-декорации.
- Не доверять отчётам GigaCode.
- Не делать большие промты.
- Не залезать в чужие модули.
- Не использовать `@JsonCreator` в data-классах.
- Не использовать `Out-File -Encoding UTF8`.
- Не забывать clean перед installDist.
- Не пытаться сделать сеть/3D/MMO раньше времени.
- Не забывать играть каждые 2 недели.
- Не забегать вперёд. Забег = долг по интеграции.

---

## 13. Философия

- Маленькие шаги. Один модуль за раз.
- Фундамент важнее фич.
- Data-driven. Контент в JSON.
- Без переписывания. Наращивание модулями.
- Архитектура — 30%. Ощущение — 70%.
- Играть каждые 2 недели. Находить дыры. Чинить.
- Если после этапа не нашёл дыр при игре — недостаточно играл.

---

## 14. Первые шаги при возобновлении

1. Прочитать AI_CONTEXT.md.
2. Проверить сборку:
   ```powershell
   cd C:\Users\User\IdeaProjects\oncraft
   .\gradlew.bat clean build :app:installDist --rerun-tasks
   chcp 65001
   .\app\build\install\app\bin\app.bat
   ```
3. Спросить:
   - Отдохнул?
   - С чего начинаем?
   - Новые идеи?
4. Следующий шаг по плану: Фаза 2 — Actions + World (LOD, NPC priority, relations, reputation).
5. Не давить.

---

## 14. Фаза 2 — прогресс (2026-09-19)

### Готово
- **2a**: world-model + world-engine (LOD tiers: NEAR/MID/FAR/DORMANT)
- **2b-1..4**: PersistentInstance, InstanceRegistry, InstanceFactory,
  SystemSpawner (persistent NPC), NpcFlag, NpcPriorityScorer
- **2c**: NpcRelation (personal reputation, effectiveOpinion)
- **2d-1..4**: reputation-model + reputation-engine + QuestCompletedRule +
  интеграция в Main.kt (EventBus → ReputationEngine.process → PlayerEngine.addReputation)
- **2d-4-fix**: currentQuestSync + sync questFactions (убрали race)
- **2d-5a..c**: faction-model + content/factions/*.json + FileFactionSource +
  FactionRegistry в AppContext + faction name в player info
- **2e-1..2**: AppContext + createAppContext() + main() refactored (350 → 113 строк)

### GUI (ui-desktop, Compose Desktop)
- **2.5a**: пустое окно + jvmArgs для resource dirs
- **2.5b**: GalaxyMap на Canvas (точки, маршруты, подписи, pan)
- **2.5c**: SystemMap + навигация Screen.Galaxy ↔ Screen.System
- **2.5d-1**: PlayerHud + AppContext в Main + pan
- **2.5d-2**: игрок (жёлтый с обводкой) + NPC (по faction: red/teal/gray)
- **2.5d-fix**: credits из save (`-Doncraft.saves.dir=../saves`), оранжевая звезда
- **2.5e-1**: клик по планете → galaxyEngine.land → PlanetScreen → takeOff → Screen.System
- **2.5e-2**: клик на facility → FacilityScreen (заглушка)

### Backlog Фазы 2.5
- **2.5f**: диалоги в GUI (DialogueScreen через ctx.dialogueEngine)
- **2.5g**: квесты в GUI (QuestView через ctx.questEngine)
- Мелкие баги: `YOU` накладывается на jump label (сдвинуть ниже), star (0,0) в углу (можно центрировать по jump points)

### Backlog Фазы 2.9 — Миссии в GUI
- **Срочно**
  - [ ] **2.9b-fix3**: `log()` через `produceState` — фикс Active таба
- **Среднее**
  - [ ] **2.9c**: breadcrumb в HUD — Галактика > Sol > Earth > Earth Spaceport
  - [ ] **2.9d**: завершённые миссии в MissionScreen
  - [ ] **2.9e**: награды за миссии (credits/items/reputation) при complete
- **Контент**
  - [ ] **2.10a**: 5-10 новых квестов .qmm
  - [ ] **2.10b**: 10-15 диалогов в заведениях
- **Рефакторинг**
  - [ ] Рефакторинг QuestCli.kt (74 KB монолит) → handlers

### Backlog Фазы 2 (не 2.5)
- 2d-5d: data-driven reputation rules из JSON (content/reputation_rules/*.json)
- 2e (persuasion): mini-game как в Обливионе
- 2b-5: интеграция NpcPriorityScorer в SystemSession.tick()
- 2b-6: decay() снимает только 2 из 15 флагов
- Save-секция для InstanceRegistry (NPC stable только в одной сессии)
- Рефакторинг QuestCli.kt (74 KB монолит → handlers)

### Геймдизайн-решения (зафиксированы)
- Репутация процедурная из данных (content/factions/*.json), DLC-friendly
- FactionStanding.tier() — 5 уровней (ALLIED/FRIENDLY/NEUTRAL/UNFRIENDLY/HOSTILE)
- Per-NPC: цены, диалоги, доступ к услугам, готовность помочь бесплатно
- 4 механики: убеждение, угроза, подарок, долг
- Навыки: persuasion, intimidation, bartering, charisma
- Bartering — 2 эффекта: скидка при покупке + надбавка при продаже
- 20 важных NPC (постепенно) + 50–100 rule-based
- Death penalty: потеря груза, маяк в кооп, спасение за время
- New Game+ с новой сложностью, сохраняет что было
- Сюжет 6–8 часов, расширяемо до 40 через песочницу
- Торговля вспомогательная, динамические цены, фракции управляют магазинами (планета/система/сектор)
- Кооп: server-authoritative, один умер — потеря груза + маяк

## 15. Геймдизайн — зафиксированные решения (2026-09-19)

### Репутация

- **Фракции процедурные из данных**, не enum. Лежат в `content/factions/*.json`.
  DLC-friendly: добавить фракцию = добавить файл, ноль кода.
- **`FactionStanding.tier()`** — 5 уровней (ALLIED/FRIENDLY/NEUTRAL/UNFRIENDLY/HOSTILE).
  Достаточно. Менять при необходимости.
- **Что даёт tier:**
  - Цены в магазинах (per-NPC через NpcRelation + tier фракции).
  - Диалоги (открыт / уклончив).
  - Доступ к редким услугам.
  - Готовность помочь бесплатно.
- **4 механики:** убеждение (навык), угроза (краткосрочно +долгосрочно -),
  подарок (предмет), долг («помнишь, я тебя спас?»).
- **Навыки:** `persuasion`, `intimidation`, `bartering`, `charisma`.
- **Реализация:** мини-игра в стиле Обливиона (отложено — отдельная подсистема).
- **Bartering — два эффекта:** скидка при покупке + надбавка при продаже.

### NPC

- **20 важных NPC** — но создаются **постепенно**, не сразу все.
- **50–100 rule-based** — дешёвый AI для массовки.
- **Death penalty:** потеря груза. В кооп — маяк на месте смерти,
  спасение за время, иначе ТП на планету/базу.
- **Все умерли** → на планетах или станциях (респавн, не game-over).
- **Death penalty — крайний случай**, не основной механизм.

### New Game+

- Новая сложность.
- Сохраняется что было у игрока.
- Опционально.

### Темп и структура

- **Сюжетная игра 6–8 часов.**
- **Расширяемо до 40** через песочницу и реиграбельность.
- **Песочница** — потому что blueprints.

### Торговля

- **Вспомогательная**, не основа.
- Покупка: товар, оборудование, скиллы, чертежи.
- **Динамические цены.**
- **Фракции управляют магазинами** (планета / система / сектор).
- Пример: осада планеты → товара нет.

### Кооп (мультиплеер)

- Server-authoritative.
- Один умер → потеря груза, маяк, спасение за время.
- Все умерли → респавн на планетах/станциях (не game-over).
- Death penalty — крайний случай, не по умолчанию.

---

## Networking debt (переделать в Фазе 7)

Правило: **не вызывать движки из Compose напрямую. Только через `ctx`.**
Сейчас так и есть — не нарушай.

- [ ] `playerRefresh++` в Main.kt → `Flow<PlayerState>` из сервера
- [ ] `questTick++` в Main.kt → `Flow<QuestState>` из сервера
- [ ] `dialogueTick++` → `Flow<DialogueSession>`
- [ ] `sessionLoader: (String) -> FlightSession?` → `suspend (String) -> FlightSession?`
- [ ] `ctx.galaxyEngine.land(...)` → `ctx.sendCommand(LandCommand(...))`
- [ ] `AppContext` → интерфейс + `LocalAppContext` + `RemoteAppContext`
- [ ] Compose UI: `produceState` → `collectAsState()`

Оценка переделки: **1-2 дня**. Модели, движки, events — НЕ трогаются.

---

## Backlog UX (мелкие фиксы)

### GUI
- [ ] `YOU` накладывается на `alpha_centauri` label (сдвинуть под точку)
- [ ] Blackwater обрезается справа (padding 80px мало)
- [ ] Размер планет не зависит от `Planet.radius` (все 12f)
- [ ] Нет tick-кнопки для симуляции полёта в GUI (только в CLI)
- [ ] Нет команд thrust/turn/autopilot в GUI
- [ ] Нет визуализации `land` на SystemMap (показать что на планете)

### CLI
- [ ] Кириллические `с`, `а` в командах не распознаются
- [ ] `c 1` после COMPLETED → "индекс вне диапазона" (улучшить сообщение)
- [ ] Дубликаты имён NPC (`Swift Dart` ×3)

### Данные
- [ ] `ControllerType.AI_PIRATE` у всех NPC, включая трейдеров
- [ ] `SetFlag` в DialogueAction — TODO (нет storage)
- [ ] `FailMission`, `TriggerEvent`, `ModifyShipStat`, `AddSkill`, 
      `UnlockSystem` — TODO в PlayerDialogueActionApplier
- [ ] `effectiveOpinion` в NpcRelation не используется
- [ ] `NpcPriorityScorer` не вызывается в tick

---

## Backlog — крупные задачи

### Перед Фазой 3 (бой)
- [ ] **Save-секция для InstanceRegistry** — NPC persistent только в одной сессии
- [ ] **2b-5**: интеграция NpcPriorityScorer в SystemSession.tick()
- [ ] **QuestScreen завершение** — что происходит при Completed (награда игроку?)
- [ ] **Рефакторинг QuestCli.kt** (74 KB монолит) → handlers

### Фаза 3 — Бой
- [ ] :combat-system — rule-based AI
- [ ] :ai-pilot — поведение NPC
- [ ] Бой в GUI (отдельный экран или overlay)

### Фаза 4 — Квесты и контент
- [ ] 2.5h — звук (3 звука: thrust, laser, explosion)
- [ ] **Редактор квестов** (:quest-editor, Compose Desktop, 2-3 дня)
- [ ] 20+ квестов в .qm
- [ ] 30+ планет с описаниями
- [ ] 500+ диалогов
- [ ] Миссии (mission-engine)
- [ ] Диалоги в GUI с conditions (кто/что доступно)

### Фаза 5 — Director + LLM
- [ ] :memory-model + :memory-engine
- [ ] :npc-generator (ProceduralGenerator + LlmGenerator)
- [ ] :director-model + :director-engine
- [ ] Kotlin Script для квестов

### Фаза 6-7 — UI, сеть
- [ ] Меню (New Game, Load, Settings)
- [ ] Save/Load UI
- [ ] Настройки (язык, звук, графика)
- [ ] :network-lan
- [ ] :platform-steam

---

## Dialogue module — универсальность

Модуль `:dialogue-model` + `:dialogue-engine` спроектирован УНИВЕРСАЛЬНО.
Диалоги можно вызывать из ЛЮБОГО контекста:

- **NpcTrigger** — диалог с NPC (прямая встреча)
- **FacilityTrigger** — диалог в заведении (бармен, продавец)
- **ShipBlueprintTrigger** — диалог при встрече с кораблём (патруль, пират)
- **ShipInstanceTrigger** — диалог с конкретным кораблём
- **SystemTrigger** — диалог при входе в систему
- **EventTrigger** — диалог по событию (jump, land, item_added)
- **ShipInRange** — корабль определённого blueprint в радиусе
- **ScannerResult** — результат сканера
- **Condition** — произвольная формула
- **Manual** — ручной запуск (CLI/GUI)

DialogueSource (кто говорит): NPC, FACTION, SHIP_COMPUTER, NARRATOR,
DIRECTOR, SCANNER, SYSTEM, CUSTOM.

DialogueMode (как отображается): PAUSE, OVERLAY, QUEUE, BLOCKING.

DialogueScope (кто видит): ONLY_ME, PLAYERS_IN_ZONE, PLAYERS_IN_SYSTEM,
ALL_PLAYERS, PARTY.

**Это уже готово.** В GUI сейчас используется только Manual trigger —
но архитектура поддерживает все 10.

Будущие применения:
- При входе в систему Sol → SHIP_COMPUTER приветствие (SystemTrigger)
- При встрече с пиратским рейдером → диалог угрозы (ShipBlueprintTrigger)
- При получении предмета → комментарий капитана (EventTrigger)
- Результат сканирования → отчёт (ScannerResult)

---

## Фаза 2.9 — Миссии в GUI (2026-09-20)

### Готово
- **MissionScreen** в GUI: табы Available / Active / Completed
- **Кнопка `📋`** в HUD (скрыта на экране Missions)
- **`Screen.Missions(returnTo: Screen)`** — Back возвращает куда пришёл
- **`enterFacility` / `exitFacility`** синхронизируют galaxyEngine с GUI
- **3 новых миссии** в `content/missions/`:
  - `patrol_sol.json` — Earth Spaceport, repeatable, 800cr + fed +10
  - `bounty_pirate.json` — Earth Bar, 1500cr + traders +15
  - `delivery_run.json` — Earth Council, prereq fed≥50, 2500cr + laser_mk1 + fed +20
- **PlayerProgress** строится из PlayerState (inventory, reputation, missionLog)

### Открытые баги (2026-09-20)
- **Active таб MissionScreen** — не обновляется после Accept (2.9b-fix3).
- **CRLF** в messages_ru.properties — не критично, Properties.load работает.
- **YOU** накладывается на `alpha_centauri` — сдвинуть под точку.
- **Blackwater** обрезается справа в GalaxyMap — padding 80px мало.
- **Планеты** одинакового размера в SystemMap — не используют radius.

## Локализация (2.8) — ЗАКРЫТА

- **`.qm`** — базовый квест, один язык.
- **`.qmm`** — мультиязычный, `meta.localization[lang][key]`, `$key` в любых полях.
- **`QmmParser`** — рекурсивная локализация (все `$key` в любом узле).
- **`FileQuestIndexSource`** — читает `.qm` и `.qmm`, `resolveTitle(questNode, rawRoot, id, language)`.
- **`FileQuestSource.language`** — `var`, меняется при переключении.
- **Переключатель `[EN]/[RU]`** в HUD → i18n UI + `questSource.language` + рекомпозиция.
- **i18n UI** — `MessagesRegistry.forLocale(lang)`, ключи `ui.*` в properties.
- **Формат `.qmm`:**
  ```json
  {
    "format": "qmm",
    "formatVersion": 1,
    "meta": { "localization": { "en": {...}, "ru": {...} } },
    "quest": { "id": "lost_cargo", "title": "$quest_title", ... } }
  ```

Обновлять при значительных изменениях.
При новой сессии — скинуть первым сообщением.

- **Полёт в системе** ✅ (проверено)
    - thrust 0..1 (коэрсится), turn left|right 0..1, turn <degrees> 0..360, autopilot <id>|<x> <y>
    - tick <n> — сдвигает позицию, считает velocity/heading
    - Autopilot летит к цели, останавливается у неё
    - enter <system> сам загружает galaxy (lazy) — 'map' перед 'enter' не нужен
    - handleLand/handleTakeOff/handleVisit — видимые ошибки вместо тихих return