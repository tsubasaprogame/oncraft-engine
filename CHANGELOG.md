# Changelog

Все значимые изменения проекта. Формат по фазам, не по датам.

---

## [Unreleased] — 2026-12-10 — Лицензионный аудит, cargo-deny, property-тесты OCPK

### Лицензии и CI

- Добавлены корневые `LICENSE` (Apache-2.0) и `NOTICE` с атрибуциями сторонних компонентов.
- `deny.toml`: allow-list permissive-лицензий, scoped-исключение MPL-2.0 для symphonia, запрет GPL/LGPL/AGPL/SSPL через allow-list, advisories/bans/sources, только crates.io.
- `docs/THIRD-PARTY.md` — инвентарь прямых Rust/Gradle-зависимостей и заметных транзитивных лицензий; `docs/LICENSING.md` — политика добавления зависимостей.
- CI: job `license-audit` (pinned cargo-deny action, три Rust-workspace) и `gradle-license-audit` (`checkLicense` по `runtimeClasspath`).
- Gradle: плагин `com.github.jk1.dependency-license-report` 3.1.6 (Apache-2.0), allow-list в `config/allowed-licenses.json`; LGPL JLayer/jFLAC ограничены двумя артефактами и помечены как release blocker.
- Обновлены `serde_json` 1.0.154 → 1.0.157 (RUSTSEC-2026-0649/0650/0659) и `serde` 1.0.229 → 1.0.230 (yanked).

### QA

- `oncraft-asset`: dev-dependency `proptest`; property-тесты `arbitrary_bytes_never_panic`, `valid_pack_round_trips`, `truncation_never_panics`.
- Отдельный CI-шаг для `cargo test -p oncraft-asset --test properties`.

### Проверки

- `cargo deny check licenses advisories bans sources` — ok для `render-client-rs`, `render-schema/rust`, `render-schema/codegen`.
- `cargo test --workspace` (render-client-rs) — ok; `cargo fmt --all -- --check` и `cargo clippy -p oncraft-asset --all-targets` — ok.
- `./gradlew checkLicense --no-parallel` — BUILD SUCCESSFUL.

---

## [Unreleased] — 2026-12-07 — Детерминизм событий, валидаторы ссылок, экономика NPC

### Детерминизм (ROADMAP §4.8)

- Все 25 боевых вызовов `EventFactory.now()` в рабочем коде переведены на `EventFactory.at(tick)`; wall clock в событиях больше нет.
- `tick` прокинут через `ActivityEventFactory`, `PlayerEngineAPI`, `GalaxyEngineAPI`, `DialogueActionApplier`, `MarketSlices.buy/sell`, `InteractionBoundary.dispatch`, социальный чат и loot-путь.
- `EventFactory.now()` поднят до `DeprecationLevel.ERROR`: вернуть wall clock молча нельзя.
- Тесты: `EventFactoryDeterminismTest` (длина тика), `:event-model`, `:player-engine`, `:galaxy-engine`, `:activity-engine`, `:social-engine`, `:dialogue-engine`, `:render-bridge`, `:slices-session`, `:ui-desktop`, `:app` — зелёные.
- Долг: `SessionSlices.currentTick()` берёт максимум по кэшу систем, а не тик активной системы. Детерминированно, но является приближением.

### Валидаторы (ROADMAP §4.19)

- Новый `ActivityReferenceValidator`: `Step.imageId` по манифесту картинок, `Step.locationId` по системам, facility и станциям; `CHECK_LOCATION.locationId` — строго по `system:`/`facility:`.
- Подключён в `RegistrySlices.runValidators`.
- `ContentSnapshot.stationIds`: станции принимаются как сценические локации (`Step.locationId`), но не как runtime-условия.
- Долги: `ObjectiveSpec.target` не проверяется; `CHECK_LOCATION` вне `Step` (если появится) нужно добавить в валидатор.

### Экономика NPC (ROADMAP §4.2)

- Богатый NPC в ангаре покупает товар с рынка объекта: списывает кредиты, пишет `NpcState.cargo`, соблюдает свободное место, бюджет, склад и `MAX_UNITS_PER_PURCHASE = 3`.
- `NpcState.cargoCapacity` — снимок вместимости при посадке, поле аддитивное с дефолтом 0 (старые сейвы не ломаются, покупки ждут следующей посадки).
- Выбор детерминирован от `(instanceId, objectId, tick)` с отдельными солями; предложения и груз сортируются.
- `MarketSlices.marketSnapshot` даёт синхронное чтение `@Volatile`-карты для ангарного тика.
- Тесты: `:world-engine`, `:world-model`, `:slices-session` (447 + новый `NpcHangarPurchaseTest`).
- Долги: NPC не продаёт груз, покупка не уменьшает склад рынка и не публикует `TradeCompletedEvent`, цены статические, у старых сейвов `cargoCapacity = 0` до первой посадки.

### Проверки

- Целевой прогон 13 модулей и отдельно `:ui-desktop:test :app:test :render-api:test` — BUILD SUCCESSFUL.
- `git diff --check` — без ошибок (только предупреждения Git о CRLF).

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