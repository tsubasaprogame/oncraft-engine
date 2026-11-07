# Changelog

Все значимые изменения проекта. Формат по фазам, не по датам.

---

## [Unreleased] — 2026-11-02 — Render hardening и синхронизация документации

### Изменено
- Уточнена граница `FlightSession` и отдельных процессов `:render-bridge` / `:render-lwjgl`.
- Задокументированы версионированный render schema v1, очереди команд и коды отказов.
- Актуализированы GameSave v1 и отдельный replay-autosave v1 без выдуманных миграций.
- Руководства приведены к Activity-контенту и текущим 62 уникальным Gradle-модулям.
- Обновлены запуск Compose UI/LWJGL, карта документации, формат галактики и правила тестирования.

Ниже сохранена история по фазам. Старые счётчики, удалённые API и планы не описывают текущее состояние.

---

## [v14.0] — 2026-10-18 — Фаза 2 завершена

### Добавлено
- **`:stat-model` + `:stat-engine`** ✅ TD-117, TD-120 — d20 rolls, crits (19-20), fails (1-2), stat thresholds, energy/burnout resources
- **`:social-model` + `:social-engine`** ✅ TD-116, TD-119 — help (+15), lie (+5 self, risk caught), steal (-10..+15, risk), silent, witness — 3 бота (k0s, mur1, gr1m)
- **`:activity-engine` FinaleResolver** ✅ TD-121 — 7 endings (burned, own, together, crack, almost, item, dead) with strict priority
- **Burnout system** ✅ TD-125 — max 200, forced finale >100, sleep stability rolls (30 energy +25🔥 success / 60 energy 0🔥 fail)
- **Bot stats simulation** ✅ TD-125 — passive stat growth per day, `botStats` in ActiveActivity
- **Author/Customer/Compiler Lines** ✅ — 3 voices, fallback chain, authorLines/customerLines/compilerLines in Activity
- **corelib.json v14.0** ✅ — 31 steps, 5 days, 7 endings, 20 authorLines keys
- **Compose Desktop UI** ✅ — terminal KR2 style, 3-column layout, SocialWizardPanel, StatusPanel, TeamDebriefPanel
- **EXE distribution** ✅ — `./gradlew :ui-desktop:createDistributable`, content/ copied alongside .exe

### Удалено (TD-110)
- **`:quest-model`** — legacy quest system removed
- **`:parser-qm`** — .qm parser removed
- **`:parser-qmm`** — .qmm parser removed
- **`:mission-model`** — mission definitions removed
- **`:mission-engine`** — mission engine removed
- **`:ui-cli`** — CLI interface removed
- **Legacy content:** `content/missions/`, `quests/` (old .qm/.qmm)

### Изменено
- **Activity system** — extended with stat/social configs, botStats, burnout
- **TasksScreen** — rewritten inline, HUD access without station binding
- **PlayerState** — added MissionLog, botStats, burnout tracking
- **Module count** — 70 modules (+4: stat-model, stat-engine, social-model, social-engine)

### Известные проблемы
- TD-22-reputation-adapter-leak: unsubscribe needed
- TD-86b: pirates in Sol not catching TRADER
- TD-22-cargo-playtest: verify loot pickup in real combat

---

## [Исторический план] — Фаза 2 (Actions + World)

На тот момент планировалось:
- `:action-model`, `:action-engine`
- `:world-model` (LOD tiers)
- `:npc-priority` (relevance LOD)
- `:npc-relations` (personal reputation)
- `:reputation-engine`, `:persuasion-engine`
- Заглушка боя (формула + угроза)

---

## [Фаза 1] — 2026-09-19 — Blueprint + Пространство

### Добавлено
- **Спавн NPC** (`SystemSpawner`): детерминированный, по зонам, seed = `gameSeed.xor(systemId.hashCode())`.
- **Системная карта в CLI** (`SystemMapRenderer`): ASCII 50×20, Y-инверсия, bounding box.
- **`SystemSession.start(extraShips)`**: принимает дополнительные корабли.
- **Blueprint'ы** (11): ship + pilot + inventory + loot + faction + behavior.
- **Missions + Dialogues** (JSON).
- **`SystemSession`**: сессия полёта с `FlightSession` API.
- **`:flight-engine`**: thrust, turn, autopilot, tick.
- **`:grid-model`, `:system-state`, `:tick-model`**: пространство, состояние, время.

### Изменено
- **README.md**: 40+ модулей, 800+ тестов, Фаза 1 закрыта.
- **AI_CONTEXT.md**: пересоздан, добавлены Фаза 1, спавн, карта.

### Известные мелочи
- Дубликаты имён NPC (фиксированный customName в blueprint).
- `ControllerType.AI_PIRATE` у всех NPC, включая трейдеров.
- Aspect ratio карты 50×20 при range ~950×950 (сжатие по Y).

---

## [Фаза 0] — 2026-09-18 — Фундамент

### Добавлено
- Модульная архитектура (40+ модулей).
- **Ядро**: `:core` (Result, OnCraftError), `:i18n`.
- **Модели**: entity, template, item, inventory, character, ship, quest, formula, galaxy, player, mission, dialogue, blueprint.
- **Движки**: quest, galaxy, player, mission, dialogue, blueprint, event.
- **Парсеры**: `.qm`, `.qmm`.
- **Save/load**: секционный, миграции v1→v4, атомарная запись, fallback FAT32.
- **EventBus**: 18+ типов событий, авто-append в EventStore.
- **Multiplayer**: модель + engine (stub).
- **CLI**: JLine, UTF-8, цвета, i18n (EN + RU + 8 заглушек).
- **Галактика**: 6 систем, 14 маршрутов.
- **Квесты**: example.qm, gelios.qm.
- **800+ тестов** (все зелёные).

### Известные баги
- `goto` до `map` → «Galaxy not loaded».
- Кириллица в именах тестов (риск на Gradle 9).
- Gap в templateIds (fallback работает).

---

## [0.1.0] — до 2026-09-15

Начальный прототип: quest-model, formula, engine, parser-qm, ui-cli.