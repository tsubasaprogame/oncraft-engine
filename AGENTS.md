# AGENTS.md — руководство контрибьютора

## Структура проекта

OnCraft — модульный Kotlin/Gradle проект (40+ модулей). Каждый модуль зависит только от нижестоящих. Исходный код лежит в корне каждого модуля в `src/main/kotlin`, тесты — в `src/test/kotlin`. Контентные данные (квесты, blueprints, фракции, галактика) хранятся в `content/` как JSON.

Ключевые слои:
- **model** (напр. `:quest-model`, `:galaxy-model`) — data classes, без логики
- **engine** (напр. `:engine`, `:player-engine`) — чистая логика, без I/O
- **parser** (`:parser-qm`, `:parser-qmm`) — чтение контента из файлов
- **ui** (`:ui-cli`, `:ui-desktop`) — CLI (JLine), GUI (Compose Desktop)

## Команды сборки и тестирования

```powershell
# Полная сборка + установка CLI
.\gradlew.bat clean build :app:installDist --rerun-tasks

# Запуск CLI
.\app\build\install\app\bin\app.bat

# Все тесты
.\gradlew.bat test

# Тесты одного модуля
.\gradlew.bat :flight-engine:test --rerun-tasks
.\gradlew.bat :blueprint-engine:test --rerun-tasks

# Отладка квестов (внутри CLI)
start example.qm
choose 1
```

Тесты используют JUnit 5. Результаты: `passed`, `skipped`, `failed` в консоли.

## Стиль кода и именование

- **Kotlin 2.1.20**, JVM 17, отступы 4 пробела
- Имена пакетов: `org.oncraft.<модуль>` (напр. `org.oncraft.quest`)
- Data classes — `data class`, sealed interfaces для алгебраических типов
- **Result\<T\>** вместо исключений: `Success(value)` / `Failure(OnCraftError)`
- **Immutable state**: каждое изменение возвращает новый экземпляр
- Имена тестов — блочный стиль: `` `should ... when ...` ``
- Тесты атомарны: Arrange → Act → Assert, без побочных эффектов

## Зависимости между модулями

- `api(project(...))` — для библиотечных модулей (model использует другую model)
- `implementation(project(...))` — для прикладных (`:ui-cli`, `:app`)

Файл `settings.gradle.kts` содержит полный список `include(...)`.

## Правила коммитов и PR

По истории проекта — коммиты на русском, формат свободный с указанием TD-задачи где применимо (напр. `TD-15: tick + FPS, 10 тестов на accumulator`).

PR: связывай с задачей (TD-XX), описывай что сделано и что затронуто. Изменения в model-модулях требуют миграции save-формата при ломке обратной совместимости.

## Ключевые паттерны

- **EventBus** (`:event-model`, `:event-engine`): `InMemoryEventBus` с синхронными подписчиками, store auto-append. 18+ типов событий.
- **Save/load** (`:save-model`): секционный JSON, миграции v1→v4, атомарная запись (tmp → ATOMIC_MOVE).
- **Иммутабельный инвентарь**: `add()`, `remove()`, `reduce()` возвращают новый `вантарь`.
- **Data-driven**: корабли, NPC, квесты, диалоги, миссии — всё из JSON в `content/`.

## См. также

- `AI_CONTEXT.md` — полный контекст для AI-ассистента (самый актуальный)
- `ARCHITECTURE.md` — потоки данных и граф зависимостей
- `docs/` — QUESTS.md, GALAXY.md, CLI.md, SAVEыMAT.md
