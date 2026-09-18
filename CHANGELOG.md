# Changelog

Все значимые изменения проекта. Формат по фазам, не по датам.

---

## [Unreleased] — Фаза 2 (Actions + World)

Планируется:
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