# OnCraft — Project Documentation

Это короткий стабильный обзор проекта. Подробности не дублируются здесь: у каждой подсистемы есть отдельный действующий документ.

## Назначение и стек

OnCraft — одиночная космическая RPG с текстовыми Activity-квестами, полётом, пошаговым боем, корабельными модулями и симуляцией NPC.

- Kotlin 2.1.20, JVM 17;
- Gradle Wrapper, Jackson, Kotlin Coroutines;
- Compose Desktop для основного desktop UI;
- LWJGL/OpenGL для отдельного визуального клиента;
- OpenAL через общий аудио-backend;
- JUnit 5 и Compose UI Test.

Актуальные версии библиотек находятся в `gradle/libs.versions.toml`, список модулей — в `settings.gradle.kts`.

## Архитектура в двух абзацах

`RootSlices.bootstrap(args)` последовательно создаёт Core → Content → Registry → Domain → Player → Session. Источники JSON превращаются в registries, движки получают registries, а runtime сессия владеет изменяемым состоянием. UI обращается к системной сессии через `FlightSession`.

Внешний LWJGL-клиент работает отдельным процессом. `:render-bridge` запускает тот же доменный `GameLoop`, принимает версионированные команды и публикует снапшоты по loopback JSON Lines/TCP. Это не multiplayer и не второй игровой движок.

## Карта подсистем

| Подсистема | Основные модули | Документ |
|---|---|---|
| Bootstrap | `:slices-*`, `:app` | [ARCHITECTURE.md](ARCHITECTURE.md) |
| Сессия | `:session-api`, `:slices-session` | [ARCHITECTURE.md](ARCHITECTURE.md) |
| Activity | `:activity-model`, `:activity-engine`, `:stat-*`, `:social-*`, `:minigame-model` | [docs/QUESTS.md](docs/QUESTS.md) |
| Галактика и полёт | `:galaxy-*`, `:space-model`, `:system-state`, `:flight-engine` | [docs/GALAXY.md](docs/GALAXY.md) |
| Корабль и бой | `:ship-model`, `:blueprint-*`, `:combat-*` | [docs/COMBAT-ROADMAP.md](docs/COMBAT-ROADMAP.md), [docs/INVENTORY-ROADMAP.md](docs/INVENTORY-ROADMAP.md) |
| Мир и репутация | `:world-*`, `:reputation-*`, `:faction-model` | [docs/LIVING-WORLD-ROADMAP.md](docs/LIVING-WORLD-ROADMAP.md) |
| Сохранения | `:save-model`, `:replay-model` | [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md) |
| Внешний рендер | `:render-api`, `:render-bridge`, `:render-lwjgl` | [docs/render-acceptance.md](docs/render-acceptance.md) |
| Аудио | `:audio-engine`, `:audio-openal` | [ARCHITECTURE.md](ARCHITECTURE.md#6-аудио) |
| Контент | `content/`, `:slices-content`, `:slices-registry`, `:content-validator` | [content/README.md](content/README.md) |

Полный перечень — [docs/MODULES.md](docs/MODULES.md).

## Запуск

```powershell
# Compose Desktop
.\gradlew.bat :ui-desktop:run

# Внешний рендер: два отдельных терминала
.\gradlew.bat :render-bridge:run
.\gradlew.bat :render-lwjgl:run

# Тесты
.\gradlew.bat test
```

`:app` только выполняет bootstrap и настройку save system; интерактивного CLI нет.

## Правила документации

- `README.md`, `ARCHITECTURE.md`, `AGENTS.md`, `AI_CONTEXT.md`, `PROJECT_DOCS.md`, `docs/MODULES.md`, `docs/SAVE_FORMAT.md`, `docs/QUESTS.md`, `docs/GALAXY.md` и `content/README.md` описывают текущее состояние и должны обновляться вместе с кодом.
- `docs/ROADMAP.md` содержит приоритеты; `docs/HISTORY.md` и `CHANGELOG.md` — историю.
- `docs/TD-*`, `docs/adr/`, `docs/superpowers/specs/`, `docs/superpowers/plans/` и датированные reports — исторические материалы. Их не нужно переписывать так, будто они описывают сегодняшний код.
- Счётчики тестов, строк и коммитов не являются стабильной документацией. Свежий статус получают прогоном, а не копированием старого числа.

Полный навигатор — [docs/INDEX.md](docs/INDEX.md).
